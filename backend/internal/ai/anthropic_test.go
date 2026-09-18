package ai

import (
	"encoding/json"
	"testing"

	"github.com/anthropics/anthropic-sdk-go"
)

func TestSplitSystemLiftsSystemTurns(t *testing.T) {
	system, turns := splitSystem([]Message{
		{Role: "system", Content: "you are jarvis"},
		{Role: "system", Content: "current screen: telegram"},
		{Role: "user", Content: "открой телеграм"},
		{Role: "assistant", Content: "opening"},
		{Role: "user", Content: ""},
	})

	if len(system) != 2 {
		t.Fatalf("want 2 system blocks, got %d", len(system))
	}
	if system[0].Text != "you are jarvis" {
		t.Errorf("first system block = %q", system[0].Text)
	}
	// The empty user turn is dropped: the Messages API rejects a message with
	// no content, and it carries nothing anyway.
	if len(turns) != 2 {
		t.Fatalf("want 2 conversation turns, got %d", len(turns))
	}
	if turns[0].Role != anthropic.MessageParamRoleUser {
		t.Errorf("first turn role = %v", turns[0].Role)
	}
	if turns[1].Role != anthropic.MessageParamRoleAssistant {
		t.Errorf("second turn role = %v", turns[1].Role)
	}
}

func TestAnthropicContentConvertsAScreenshot(t *testing.T) {
	blocks := anthropicContent(ImageContent("what is on screen?", "QUJD"))

	if len(blocks) != 2 {
		t.Fatalf("want a text block and an image block, got %d", len(blocks))
	}
	if blocks[0].OfText == nil || blocks[0].OfText.Text != "what is on screen?" {
		t.Errorf("first block is not the question: %+v", blocks[0])
	}
	image := blocks[1].OfImage
	if image == nil {
		t.Fatalf("second block is not an image: %+v", blocks[1])
	}
	if image.Source.OfBase64 == nil {
		t.Fatalf("image source is not base64: %+v", image.Source)
	}
	if got := image.Source.OfBase64.Data; got != "QUJD" {
		t.Errorf("image data = %q, want the payload without the data: prefix", got)
	}
	if got := string(image.Source.OfBase64.MediaType); got != "image/png" {
		t.Errorf("media type = %q", got)
	}
}

func TestAnthropicToolsCarrySchema(t *testing.T) {
	tools := anthropicTools([]Tool{
		{Function: ToolDefinition{
			Name:        "open_app",
			Description: "Open an application",
			Parameters:  json.RawMessage(`{"type":"object","properties":{"package":{"type":"string"}},"required":["package"]}`),
		}},
		{Function: ToolDefinition{
			Name:       "broken",
			Parameters: json.RawMessage(`{not json`),
		}},
	})

	if len(tools) != 1 {
		t.Fatalf("the unparsable tool should have been dropped, got %d tools", len(tools))
	}
	tool := tools[0].OfTool
	if tool == nil {
		t.Fatal("tool union holds no tool")
	}
	if tool.Name != "open_app" {
		t.Errorf("name = %q", tool.Name)
	}
	if len(tool.InputSchema.Required) != 1 || tool.InputSchema.Required[0] != "package" {
		t.Errorf("required = %v", tool.InputSchema.Required)
	}
	properties, ok := tool.InputSchema.Properties.(map[string]any)
	if !ok {
		t.Fatalf("properties did not survive as an object: %T", tool.InputSchema.Properties)
	}
	if _, ok := properties["package"]; !ok {
		t.Errorf("properties lost the package field: %v", properties)
	}
}

func TestAnthropicResponseTranslatesToolUseAndUsage(t *testing.T) {
	var message anthropic.Message
	payload := `{
		"id": "msg_1",
		"type": "message",
		"role": "assistant",
		"model": "claude-haiku-4-5",
		"stop_reason": "tool_use",
		"content": [
			{"type": "text", "text": "Открываю Telegram."},
			{"type": "tool_use", "id": "toolu_1", "name": "open_app",
			 "input": {"package": "org.telegram.messenger"}}
		],
		"usage": {
			"input_tokens": 900,
			"output_tokens": 40,
			"cache_read_input_tokens": 100,
			"cache_creation_input_tokens": 0
		}
	}`
	if err := json.Unmarshal([]byte(payload), &message); err != nil {
		t.Fatalf("decode message: %v", err)
	}

	response := anthropicResponse(&message)

	if len(response.Choices) != 1 {
		t.Fatalf("want one choice, got %d", len(response.Choices))
	}
	choice := response.Choices[0]
	if choice.FinishReason != "tool_use" {
		t.Errorf("finish reason = %q", choice.FinishReason)
	}
	if text := contentToString(choice.Message.Content); text != "Открываю Telegram." {
		t.Errorf("text = %q", text)
	}
	if len(choice.Message.ToolCalls) != 1 {
		t.Fatalf("want one tool call, got %d", len(choice.Message.ToolCalls))
	}
	call := choice.Message.ToolCalls[0]
	if call.ID != "toolu_1" || call.Function.Name != "open_app" {
		t.Errorf("call = %+v", call)
	}
	// The assistant re-encodes these arguments for the device, so they must be
	// valid JSON rather than the string form OpenAI sends.
	var arguments map[string]string
	if err := json.Unmarshal([]byte(call.Function.Arguments), &arguments); err != nil {
		t.Fatalf("arguments are not valid JSON: %v", err)
	}
	if arguments["package"] != "org.telegram.messenger" {
		t.Errorf("arguments = %v", arguments)
	}
	// Cached input is input: 900 + 100 read from the cache.
	if response.Usage.PromptTokens != 1000 {
		t.Errorf("prompt tokens = %d, want cached tokens counted in", response.Usage.PromptTokens)
	}
	if response.Usage.CompletionTokens != 40 {
		t.Errorf("completion tokens = %d", response.Usage.CompletionTokens)
	}
}

func TestAnthropicClientWithoutKeyIsUnavailable(t *testing.T) {
	client := NewAnthropicClient("", "")
	if _, err := client.Chat(t.Context(), ChatRequest{Model: "claude-haiku-4-5"}); err != ErrProviderUnavailable {
		t.Fatalf("err = %v, want ErrProviderUnavailable", err)
	}
}

// The reasoning and vision tiers run on models that removed the sampling
// parameters. Sending one is a 400, and the whole tier stops working — which is
// how every step after a tool call came back as "the model is unavailable"
// while a plain greeting, which runs on Haiku, answered normally.
func TestTemperatureOnlyGoesToModelsThatTakeIt(t *testing.T) {
	refuses := []string{
		"claude-sonnet-5", "claude-opus-5", "claude-opus-4-8", "claude-sonnet-4-6",
		"claude-fable-5-1", "claude-sonnet-5-20260514",
	}
	for _, model := range refuses {
		client := NewAnthropicClient("sk-ant-test", "")
		params := client.params(ChatRequest{Model: model, Temperature: 0.2})
		if params.Temperature.Valid() {
			t.Errorf("%s: temperature was sent to a model that rejects it", model)
		}
	}

	accepts := []string{"claude-haiku-4-5", "claude-haiku-4-5-20251001"}
	for _, model := range accepts {
		client := NewAnthropicClient("sk-ant-test", "")
		params := client.params(ChatRequest{Model: model, Temperature: 0.2})
		if !params.Temperature.Valid() {
			t.Errorf("%s: temperature was dropped from a model that takes it", model)
		}
	}
}
