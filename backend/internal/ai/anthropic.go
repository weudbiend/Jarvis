package ai

import (
	"context"
	"encoding/json"
	"fmt"
	"strings"

	"github.com/anthropics/anthropic-sdk-go"
	"github.com/anthropics/anthropic-sdk-go/option"
)

// Provider is everything the assistant needs from a model vendor. Both the
// OpenAI-compatible client and the Anthropic one satisfy it, so switching
// vendors is a decision made once at startup rather than a change to the agent
// loop.
type Provider interface {
	Chat(ctx context.Context, request ChatRequest) (ChatResponse, error)
}

// StreamingProvider is a Provider that can deliver an answer while it is still
// being written. The assistant uses it when it has one, so the device can start
// speaking the first sentence instead of waiting for the last.
type StreamingProvider interface {
	Provider
	ChatStream(ctx context.Context, request ChatRequest, onText func(string)) (ChatResponse, error)
}

// AnthropicClient speaks the Messages API through the official SDK and presents
// the same request and response shapes as the OpenAI-compatible client.
//
// The two APIs differ in three ways that matter here: the system prompt is its
// own field rather than a message, tool arguments arrive as a JSON object
// rather than a string, and the token counts are named differently. Everything
// else the assistant sends — tools, images, plain turns — maps across directly.
type AnthropicClient struct {
	client anthropic.Client
	hasKey bool
}

func NewAnthropicClient(apiKey, baseURL string) *AnthropicClient {
	options := []option.RequestOption{option.WithAPIKey(apiKey)}
	if baseURL != "" {
		options = append(options, option.WithBaseURL(baseURL))
	}
	return &AnthropicClient{client: anthropic.NewClient(options...), hasKey: apiKey != ""}
}

func (c *AnthropicClient) Chat(ctx context.Context, request ChatRequest) (ChatResponse, error) {
	if !c.hasKey {
		return ChatResponse{}, ErrProviderUnavailable
	}

	message, err := c.client.Messages.New(ctx, c.params(request))
	if err != nil {
		return ChatResponse{}, fmt.Errorf("%w: %v", ErrProviderUnavailable, err)
	}
	return anthropicResponse(message), nil
}

// ChatStream sends the same request and reports the prose as it arrives.
//
// The accumulated message is the same object a non-streaming call returns, so
// tool calls and the token counts come out identical — only the waiting is
// different.
func (c *AnthropicClient) ChatStream(
	ctx context.Context,
	request ChatRequest,
	onText func(string),
) (ChatResponse, error) {
	if !c.hasKey {
		return ChatResponse{}, ErrProviderUnavailable
	}

	stream := c.client.Messages.NewStreaming(ctx, c.params(request))
	accumulated := anthropic.Message{}
	for stream.Next() {
		event := stream.Current()
		if err := accumulated.Accumulate(event); err != nil {
			return ChatResponse{}, fmt.Errorf("%w: %v", ErrProviderUnavailable, err)
		}
		if event.Type == "content_block_delta" && onText != nil {
			if text := event.Delta.Text; text != "" {
				onText(text)
			}
		}
	}
	if err := stream.Err(); err != nil {
		return ChatResponse{}, fmt.Errorf("%w: %v", ErrProviderUnavailable, err)
	}
	return anthropicResponse(&accumulated), nil
}

func (c *AnthropicClient) params(request ChatRequest) anthropic.MessageNewParams {
	system, messages := splitSystem(request.Messages)
	params := anthropic.MessageNewParams{
		Model:     anthropic.Model(request.Model),
		MaxTokens: int64(request.MaxTokens),
		Messages:  messages,
	}
	if params.MaxTokens == 0 {
		params.MaxTokens = 1024
	}
	if len(system) > 0 {
		// Marking the last system block caches the system prompt and the tool
		// definitions together, since tools render before the system prompt.
		// Below a model's minimum prefix this silently does nothing — it is
		// 4096 tokens on Haiku 4.5 — so treat it as free insurance for when the
		// prompt grows rather than as a saving we already have.
		system[len(system)-1].CacheControl = anthropic.NewCacheControlEphemeralParam()
		params.System = system
	}
	/*
	 * A second breakpoint at the end of the conversation.
	 *
	 * One request is not one question. A request like "open Telegram and write
	 * to Мама" is ten or more steps, each its own call carrying everything that
	 * came before it plus a fresh screen — so the tenth step pays for the first
	 * nine all over again. Marking the end of the conversation means every step
	 * after the first reads that history back at a tenth of the price instead.
	 *
	 * The breakpoint goes on the last block of the last message because the
	 * cache matches on a prefix: the next step appends to exactly this point.
	 */
	cacheConversation(params.Messages)
	if request.Temperature > 0 && acceptsSampling(request.Model) {
		params.Temperature = anthropic.Float(float64(request.Temperature))
	}
	if tools := anthropicTools(request.Tools); len(tools) > 0 {
		params.Tools = tools
	}
	return params
}

// cacheConversation marks the end of the message list as a cache breakpoint.
//
// Silent when there is nothing to mark, and silent below a model's minimum
// cacheable prefix — which is the right behaviour either way: a prefix too
// short to cache is also too short to be worth caching.
func cacheConversation(messages []anthropic.MessageParam) {
	if len(messages) == 0 {
		return
	}
	blocks := messages[len(messages)-1].Content
	if len(blocks) == 0 {
		return
	}
	last := &blocks[len(blocks)-1]
	switch {
	case last.OfText != nil:
		last.OfText.CacheControl = anthropic.NewCacheControlEphemeralParam()
	case last.OfImage != nil:
		last.OfImage.CacheControl = anthropic.NewCacheControlEphemeralParam()
	case last.OfToolResult != nil:
		last.OfToolResult.CacheControl = anthropic.NewCacheControlEphemeralParam()
	}
}

// modelsWithoutSampling are the model families that removed temperature, top_p
// and top_k.
//
// Claude 4.6 dropped them and every model since has stayed that way. Sending
// temperature to one of these is not ignored — it is a 400, which the assistant
// reports as "the model is unavailable". That is what made every step after a
// tool call fail while a plain greeting worked: greetings go to Haiku 4.5,
// which still takes temperature, and the step after a tool call goes to the
// reasoning model, which does not.
//
// Prefixes rather than exact ids, because an id may carry a date or point
// suffix (claude-sonnet-5-20260514, claude-fable-5-1).
var modelsWithoutSampling = []string{
	"claude-opus-5", "claude-opus-4-6", "claude-opus-4-7", "claude-opus-4-8",
	"claude-sonnet-5", "claude-sonnet-4-6",
	"claude-fable-5", "claude-mythos-5",
}

// acceptsSampling reports whether this model still takes a temperature.
//
// Unknown models are assumed to accept it: an operator who names their own
// model is likelier to be on an older one than on an unreleased family, and a
// temperature that is quietly dropped is a worse surprise than one that errors
// loudly the first time it is tried.
func acceptsSampling(model string) bool {
	for _, family := range modelsWithoutSampling {
		if strings.HasPrefix(model, family) {
			return false
		}
	}
	return true
}

// splitSystem lifts the system turns out of the message list, because the
// Messages API takes them as a separate field.
func splitSystem(messages []Message) ([]anthropic.TextBlockParam, []anthropic.MessageParam) {
	var system []anthropic.TextBlockParam
	var turns []anthropic.MessageParam
	for _, message := range messages {
		switch message.Role {
		case "system":
			if text := contentToString(message.Content); text != "" {
				system = append(system, anthropic.TextBlockParam{Text: text})
			}
		case "assistant":
			if blocks := anthropicContent(message.Content); len(blocks) > 0 {
				turns = append(turns, anthropic.NewAssistantMessage(blocks...))
			}
		default:
			if blocks := anthropicContent(message.Content); len(blocks) > 0 {
				turns = append(turns, anthropic.NewUserMessage(blocks...))
			}
		}
	}
	return system, turns
}

// anthropicContent converts one message body. Plain text is the common case;
// the screenshot path sends the multimodal blocks that ImageContent builds.
func anthropicContent(content any) []anthropic.ContentBlockParamUnion {
	switch value := content.(type) {
	case string:
		if strings.TrimSpace(value) == "" {
			return nil
		}
		return []anthropic.ContentBlockParamUnion{anthropic.NewTextBlock(value)}
	case []map[string]any:
		parts := make([]any, 0, len(value))
		for _, block := range value {
			parts = append(parts, block)
		}
		return anthropicBlocks(parts)
	case []any:
		return anthropicBlocks(value)
	default:
		return nil
	}
}

func anthropicBlocks(parts []any) []anthropic.ContentBlockParamUnion {
	var blocks []anthropic.ContentBlockParamUnion
	for _, part := range parts {
		block, ok := part.(map[string]any)
		if !ok {
			continue
		}
		switch block["type"] {
		case "text":
			if text, ok := block["text"].(string); ok && text != "" {
				blocks = append(blocks, anthropic.NewTextBlock(text))
			}
		case "image_url":
			mediaType, data := decodeDataURL(block)
			if data != "" {
				blocks = append(blocks, anthropic.NewImageBlockBase64(mediaType, data))
			}
		}
	}
	return blocks
}

// decodeDataURL pulls the media type and the payload out of the data: URL that
// the OpenAI shape carries an image in.
func decodeDataURL(block map[string]any) (mediaType, data string) {
	wrapper, ok := block["image_url"].(map[string]string)
	url := ""
	if ok {
		url = wrapper["url"]
	} else if generic, ok := block["image_url"].(map[string]any); ok {
		url, _ = generic["url"].(string)
	}
	if !strings.HasPrefix(url, "data:") {
		return "", ""
	}
	header, payload, found := strings.Cut(strings.TrimPrefix(url, "data:"), ",")
	if !found {
		return "", ""
	}
	mediaType = strings.TrimSuffix(header, ";base64")
	if mediaType == "" {
		mediaType = "image/png"
	}
	return mediaType, payload
}

func anthropicTools(tools []Tool) []anthropic.ToolUnionParam {
	converted := make([]anthropic.ToolUnionParam, 0, len(tools))
	for _, tool := range tools {
		var schema struct {
			Properties any      `json:"properties"`
			Required   []string `json:"required"`
		}
		// A tool whose schema will not parse is dropped rather than sent
		// half-formed: the model would call it with arguments nobody can
		// validate.
		if len(tool.Function.Parameters) > 0 {
			if err := json.Unmarshal(tool.Function.Parameters, &schema); err != nil {
				continue
			}
		}
		definition := anthropic.ToolParam{
			Name:        tool.Function.Name,
			Description: anthropic.String(tool.Function.Description),
			InputSchema: anthropic.ToolInputSchemaParam{
				Properties: schema.Properties,
				Required:   schema.Required,
			},
		}
		converted = append(converted, anthropic.ToolUnionParam{OfTool: &definition})
	}
	return converted
}

func anthropicResponse(message *anthropic.Message) ChatResponse {
	var text strings.Builder
	var calls []ToolCall
	for _, block := range message.Content {
		switch variant := block.AsAny().(type) {
		case anthropic.TextBlock:
			text.WriteString(variant.Text)
		case anthropic.ToolUseBlock:
			arguments := string(variant.Input)
			if arguments == "" {
				arguments = "{}"
			}
			calls = append(calls, ToolCall{
				ID:       variant.ID,
				Type:     "function",
				Function: FunctionCall{Name: variant.Name, Arguments: arguments},
			})
		}
	}

	var response ChatResponse
	response.Choices = []struct {
		Message      Message `json:"message"`
		FinishReason string  `json:"finish_reason"`
	}{{
		Message: Message{
			Role:      "assistant",
			Content:   text.String(),
			ToolCalls: calls,
		},
		FinishReason: string(message.StopReason),
	}}
	// Cached tokens are counted separately by the API but are still input the
	// user was billed for, so the panel sees the true total — and the split is
	// carried alongside it, because the three kinds are charged at three
	// different rates and adding them up at the input rate overstates the bill.
	response.Usage.PromptTokens = int(message.Usage.InputTokens +
		message.Usage.CacheReadInputTokens + message.Usage.CacheCreationInputTokens)
	response.Usage.CacheReadTokens = int(message.Usage.CacheReadInputTokens)
	response.Usage.CacheWriteTokens = int(message.Usage.CacheCreationInputTokens)
	response.Usage.CompletionTokens = int(message.Usage.OutputTokens)
	return response
}
