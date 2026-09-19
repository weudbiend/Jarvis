package ai

import (
	"context"
	"encoding/json"
	"fmt"
	"strconv"
	"strings"
)

// TurnRequest is one reasoning step as the Android client describes it.
type TurnRequest struct {
	ConversationID string
	UserMessage    string
	// Other readings of the same utterance, best first. Empty for typed input.
	// The model picks among them; see SystemPrompt.
	TranscriptAlternatives []string
	ToolResults            []ToolResult
	Tools                  json.RawMessage
	ScreenContext          string
	MemoryContext          string
	ConversationContext    string
	// Local time, assistant language and whether the user spoke or typed.
	DeviceContext string
	Language      string
	Tier          Tier
	Step          int
}

type ToolResult struct {
	CallID   string            `json:"call_id"`
	Tool     string            `json:"tool"`
	OK       bool              `json:"ok"`
	Summary  string            `json:"summary"`
	Data     map[string]string `json:"data"`
	Verified bool              `json:"verified"`
}

// Decision is what the device should do next.
type Decision struct {
	Type         string         `json:"type"` // respond | tool_calls | ask_user | failed
	Text         string         `json:"text,omitempty"`
	ToolCalls    []DecisionCall `json:"tool_calls,omitempty"`
	Model        string         `json:"-"`
	InputTokens  int            `json:"-"`
	OutputTokens int            `json:"-"`
	// Of InputTokens, the parts served from and written to the prompt cache.
	CacheReadTokens  int `json:"-"`
	CacheWriteTokens int `json:"-"`
}

type DecisionCall struct {
	ID        string          `json:"id"`
	Name      string          `json:"name"`
	Arguments json.RawMessage `json:"arguments"`
}

type Assistant struct {
	client Provider
	router *ModelRouter
}

func NewAssistant(client Provider, router *ModelRouter) *Assistant {
	return &Assistant{client: client, router: router}
}

// Decide runs one turn and translates the provider's answer into a Decision.
func (a *Assistant) Decide(ctx context.Context, request TurnRequest) (Decision, error) {
	return a.decide(ctx, request, nil)
}

// DecideStream is Decide with the answer delivered as it is written.
//
// onText is called with each piece of prose the model produces, so the device
// can start speaking the first sentence while the rest is still being
// generated. Tool calls are not streamed: half an argument list is not
// something anything can act on, so they arrive complete in the Decision.
//
// A provider that cannot stream still works — the whole answer arrives as one
// piece at the end, which is exactly what Decide would have returned.
func (a *Assistant) DecideStream(
	ctx context.Context,
	request TurnRequest,
	onText func(string),
) (Decision, error) {
	return a.decide(ctx, request, onText)
}

func (a *Assistant) decide(ctx context.Context, request TurnRequest, onText func(string)) (Decision, error) {
	model := a.router.Model(request.Tier)

	/*
	 * The system prompt alone is the system turn, and everything about this
	 * moment goes after it.
	 *
	 * The screen, the time and the recent conversation used to be a second
	 * system block, which put them inside the part of the request that gets
	 * cached — and they change on every step, so the cache entry written for
	 * one step never matched the next. The prompt and the tool definitions are
	 * six thousand tokens that are byte-for-byte the same on every step of
	 * every request from every user; sending them ahead of anything that
	 * changes is what lets them be read back at a tenth of the price instead of
	 * paid for in full ten times a command.
	 */
	messages := []Message{{Role: "system", Content: SystemPrompt(request.Language)}}
	if context := buildContextBlock(request); context != "" {
		messages = append(messages, Message{Role: "user", Content: context})
	}
	if request.UserMessage != "" {
		messages = append(messages, Message{Role: "user", Content: renderUserMessage(request)})
	}
	for _, result := range request.ToolResults {
		messages = append(messages, Message{
			Role:    "user",
			Content: renderToolResult(result),
		})
	}

	tools, err := decodeTools(request.Tools)
	if err != nil {
		return Decision{}, err
	}

	chatRequest := ChatRequest{
		Model:       model,
		Messages:    messages,
		Tools:       tools,
		Temperature: 0.2,
		/*
		 * Room to think, then to answer.
		 *
		 * 600 was enough for a sentence and a tool call, and not enough for a
		 * turn that calls several tools with real arguments — those came back
		 * truncated, which reaches the device as a malformed argument list and
		 * then as a failure the user sees. 1200 was enough until the models
		 * started thinking before they answer: reasoning tokens count against
		 * this ceiling, so a request that plans six steps would hit it in the
		 * middle of working out the first one.
		 *
		 * Nobody is billed for room, only for what is written.
		 */
		MaxTokens: 8000,
	}

	var response ChatResponse
	if streamer, ok := a.client.(StreamingProvider); ok && onText != nil {
		response, err = streamer.ChatStream(ctx, chatRequest, onText)
	} else {
		response, err = a.client.Chat(ctx, chatRequest)
	}
	if err != nil {
		// Naming the model here is the difference between a log line that says
		// the provider was unavailable and one that says which model refused.
		// Only one tier failed the last time this happened, and the log did not
		// say which.
		return Decision{}, fmt.Errorf("model %s: %w", model, err)
	}

	choice := response.Choices[0]
	decision := Decision{
		Model:            model,
		InputTokens:      response.Usage.PromptTokens,
		OutputTokens:     response.Usage.CompletionTokens,
		CacheReadTokens:  response.Usage.CacheReadTokens,
		CacheWriteTokens: response.Usage.CacheWriteTokens,
	}

	if len(choice.Message.ToolCalls) > 0 {
		decision.Type = "tool_calls"
		/*
		 * Whatever the model wrote alongside the steps travels with them.
		 *
		 * "Готово, отправил маме", written in the same answer as the taps that
		 * send it, ends the turn on the device when every step works and the
		 * screen confirms the last one — so an ordinary request costs one call
		 * to the provider instead of two. The device drops it the moment
		 * anything fails, which is what keeps it from being a claim about
		 * something that did not happen.
		 */
		decision.Text = contentToString(choice.Message.Content)
		for _, call := range choice.Message.ToolCalls {
			arguments := json.RawMessage(call.Function.Arguments)
			if len(arguments) == 0 || !json.Valid(arguments) {
				// The device validates arguments anyway, but sending it
				// malformed JSON would only waste a round trip.
				arguments = json.RawMessage(`{}`)
			}
			decision.ToolCalls = append(decision.ToolCalls, DecisionCall{
				ID:        call.ID,
				Name:      call.Function.Name,
				Arguments: arguments,
			})
		}
		return decision, nil
	}

	text := contentToString(choice.Message.Content)
	if text == "" {
		decision.Type = "failed"
		decision.Text = "I couldn't work out what to do next."
		return decision, nil
	}
	if strings.HasSuffix(strings.TrimSpace(text), "?") {
		decision.Type = "ask_user"
	} else {
		decision.Type = "respond"
	}
	decision.Text = text
	return decision, nil
}

// Describe answers a question about a screenshot (README §18).
func (a *Assistant) Describe(ctx context.Context, question, base64PNG, language string) (Decision, error) {
	model := a.router.VisionModel()
	response, err := a.client.Chat(ctx, ChatRequest{
		Model: model,
		Messages: []Message{
			{Role: "system", Content: SystemPrompt(language)},
			{Role: "user", Content: ImageContent(question, base64PNG)},
		},
		Temperature: 0.1,
		MaxTokens:   400,
	})
	if err != nil {
		return Decision{}, fmt.Errorf("model %s: %w", model, err)
	}
	return Decision{
		Type:             "respond",
		Text:             contentToString(response.Choices[0].Message.Content),
		Model:            model,
		InputTokens:      response.Usage.PromptTokens,
		OutputTokens:     response.Usage.CompletionTokens,
		CacheReadTokens:  response.Usage.CacheReadTokens,
		CacheWriteTokens: response.Usage.CacheWriteTokens,
	}, nil
}

// renderUserMessage presents the utterance with the readings the recogniser
// ranked below it.
//
// They are attached to the user turn rather than to the system context on
// purpose: they are part of what was said, and a model reading them next to the
// top reading treats them as candidates rather than as background.
func renderUserMessage(request TurnRequest) string {
	if len(request.TranscriptAlternatives) == 0 {
		return request.UserMessage
	}
	var builder strings.Builder
	builder.WriteString(request.UserMessage)
	builder.WriteString("\n\n(also heard, ranked lower by the recogniser: ")
	for i, alternative := range request.TranscriptAlternatives {
		if i > 0 {
			builder.WriteString("; ")
		}
		builder.WriteString(strconv.Quote(alternative))
	}
	builder.WriteString(")")
	return builder.String()
}

func buildContextBlock(request TurnRequest) string {
	var builder strings.Builder
	if request.DeviceContext != "" {
		builder.WriteString("Right now:\n")
		builder.WriteString(request.DeviceContext)
		builder.WriteString("\n\n")
	}
	if request.MemoryContext != "" {
		builder.WriteString("What you know about this user:\n")
		builder.WriteString(request.MemoryContext)
		builder.WriteString("\n\n")
	}
	if request.ConversationContext != "" {
		builder.WriteString("Recent conversation:\n")
		builder.WriteString(request.ConversationContext)
		builder.WriteString("\n\n")
	}
	if request.ScreenContext != "" {
		builder.WriteString("Current screen:\n")
		builder.WriteString(request.ScreenContext)
		builder.WriteString("\n")
	}
	return strings.TrimSpace(builder.String())
}

func renderToolResult(result ToolResult) string {
	var builder strings.Builder
	status := "ok"
	if !result.OK {
		status = "failed"
	}
	fmt.Fprintf(&builder, "Tool %s %s: %s", result.Tool, status, result.Summary)
	if result.OK && !result.Verified {
		builder.WriteString(" (effect NOT verified — do not claim it worked)")
	}
	for key, value := range result.Data {
		fmt.Fprintf(&builder, "\n%s: %s", key, value)
	}
	return builder.String()
}

func decodeTools(raw json.RawMessage) ([]Tool, error) {
	if len(raw) == 0 {
		return nil, nil
	}
	var specs []struct {
		Name        string          `json:"name"`
		Description string          `json:"description"`
		Parameters  json.RawMessage `json:"parameters"`
	}
	if err := json.Unmarshal(raw, &specs); err != nil {
		return nil, fmt.Errorf("decode tools: %w", err)
	}
	tools := make([]Tool, 0, len(specs))
	for _, spec := range specs {
		tools = append(tools, Tool{
			Type: "function",
			Function: ToolDefinition{
				Name:        spec.Name,
				Description: spec.Description,
				Parameters:  spec.Parameters,
			},
		})
	}
	return tools, nil
}

func contentToString(content any) string {
	switch value := content.(type) {
	case string:
		return strings.TrimSpace(value)
	case []any:
		var builder strings.Builder
		for _, part := range value {
			if block, ok := part.(map[string]any); ok {
				if text, ok := block["text"].(string); ok {
					builder.WriteString(text)
				}
			}
		}
		return strings.TrimSpace(builder.String())
	default:
		return ""
	}
}
