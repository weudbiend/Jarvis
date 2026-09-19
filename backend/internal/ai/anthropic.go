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
		/*
		 * One breakpoint, at the end of the system turn.
		 *
		 * Tools render before the system prompt, so this one mark caches both:
		 * the tool definitions and the prompt, together six thousand tokens
		 * that do not change between steps, between requests, or between users.
		 * Every step after the first reads them back at a tenth of the input
		 * price, which on a command that takes three steps is most of the bill.
		 *
		 * It only works because nothing that changes is sent before this point.
		 * The screen, the clock and the tool results are all in the messages
		 * that follow — see the Assistant's decide method, where a second
		 * system block holding the current screen used to sit and quietly break
		 * the match on every step.
		 *
		 * There is no second breakpoint. The server keeps no conversation: each
		 * step arrives with a fresh screen and the previous step's results, so
		 * the tail is new every time and marking it would buy a cache entry
		 * nothing will ever read, at a quarter more than sending it plainly.
		 */
		breakpoint := anthropic.NewCacheControlEphemeralParam()
		/*
		 * Keep it for an hour, not five minutes.
		 *
		 * Five minutes is long enough for the three steps of one command and
		 * nothing else: a user who says something, does something else, and comes
		 * back ten minutes later pays to write the entry again every time. An hour
		 * costs twice the input rate to write instead of a quarter more, and a read
		 * pushes the expiry back an hour for nothing — so somebody using their
		 * phone through the day writes it once and reads it all day. At a hundred
		 * commands that is the difference between most of the bill and none of it.
		 */
		breakpoint.TTL = anthropic.CacheControlEphemeralTTLTTL1h
		system[len(system)-1].CacheControl = breakpoint
		params.System = system
	}
	if request.Temperature > 0 && acceptsSampling(request.Model) {
		params.Temperature = anthropic.Float(float64(request.Temperature))
	}
	/*
	 * How hard the model is asked to think before it answers.
	 *
	 * The models that reason do it by default now, and thinking is billed as
	 * output — on Opus that is the most expensive thing in the request. Medium
	 * is the setting that fits this work: a step here is "read this screen,
	 * write the next few taps", which wants judgement rather than a long
	 * deliberation. The tier that plans the whole request gets it too, because
	 * it is the same size of question asked once rather than ten times.
	 *
	 * Sent only to models that take it: on Haiku 4.5 and older models it is a
	 * 400, and a 400 here is the whole assistant reporting itself unavailable.
	 */
	if effort := effortFor(request.Model); effort != "" {
		params.OutputConfig = anthropic.OutputConfigParam{Effort: effort}
	}
	if tools := anthropicTools(request.Tools); len(tools) > 0 {
		params.Tools = tools
	}
	return params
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

// modelsWithEffort are the families that accept output_config.effort.
//
// Everything from the 4.6 generation onwards. Older models — Haiku 4.5 among
// them, which is still the right model for a greeting — reject the field
// outright, and a rejected field is not a degraded answer but a dead tier.
var modelsWithEffort = []string{
	"claude-opus-5", "claude-opus-4-6", "claude-opus-4-7", "claude-opus-4-8",
	"claude-sonnet-5", "claude-sonnet-4-6",
	"claude-fable-5", "claude-mythos-5",
}

// effortFor returns the effort level to send, or "" to send none.
func effortFor(model string) anthropic.OutputConfigEffort {
	for _, family := range modelsWithEffort {
		if strings.HasPrefix(model, family) {
			return anthropic.OutputConfigEffortMedium
		}
	}
	return ""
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
