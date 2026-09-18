package ai

import (
	"context"
	"encoding/json"
	"strings"
	"testing"
)

// fakeStreamer answers with prose in three pieces, the way the provider does.
type fakeStreamer struct {
	pieces   []string
	streamed bool
	plain    bool
}

func (f *fakeStreamer) Chat(context.Context, ChatRequest) (ChatResponse, error) {
	f.plain = true
	return responseWith(strings.Join(f.pieces, "")), nil
}

func (f *fakeStreamer) ChatStream(_ context.Context, _ ChatRequest, onText func(string)) (ChatResponse, error) {
	f.streamed = true
	for _, piece := range f.pieces {
		onText(piece)
	}
	return responseWith(strings.Join(f.pieces, "")), nil
}

func responseWith(text string) ChatResponse {
	var response ChatResponse
	response.Choices = []struct {
		Message      Message `json:"message"`
		FinishReason string  `json:"finish_reason"`
	}{{Message: Message{Role: "assistant", Content: text}}}
	response.Usage.PromptTokens = 120
	response.Usage.CompletionTokens = 8
	return response
}

// plainProvider cannot stream, which must still work.
type plainProvider struct{ called bool }

func (p *plainProvider) Chat(context.Context, ChatRequest) (ChatResponse, error) {
	p.called = true
	return responseWith("Готово."), nil
}

func turn() TurnRequest {
	return TurnRequest{
		ConversationID: "c1",
		UserMessage:    "как погода",
		Language:       "ru",
		Tier:           TierFast,
		Tools:          json.RawMessage(`[]`),
	}
}

func TestDecideStreamDeliversTextAsItIsWritten(t *testing.T) {
	provider := &fakeStreamer{pieces: []string{"Открываю ", "Telegram", "."}}
	assistant := NewAssistant(provider, NewModelRouter("fast", "reasoning", "vision"))

	var received []string
	decision, err := assistant.DecideStream(context.Background(), turn(), func(delta string) {
		received = append(received, delta)
	})
	if err != nil {
		t.Fatalf("decide: %v", err)
	}

	if !provider.streamed || provider.plain {
		t.Error("the streaming path should have been used")
	}
	if len(received) != 3 {
		t.Fatalf("want three pieces, got %d: %v", len(received), received)
	}
	if strings.Join(received, "") != decision.Text {
		t.Errorf("the pieces do not add up to the final text: %q vs %q",
			strings.Join(received, ""), decision.Text)
	}
	if decision.InputTokens != 120 || decision.OutputTokens != 8 {
		t.Errorf("usage lost in streaming: %d/%d", decision.InputTokens, decision.OutputTokens)
	}
}

func TestDecideWithoutCallbackDoesNotStream(t *testing.T) {
	provider := &fakeStreamer{pieces: []string{"Готово."}}
	assistant := NewAssistant(provider, NewModelRouter("fast", "reasoning", "vision"))

	if _, err := assistant.Decide(context.Background(), turn()); err != nil {
		t.Fatalf("decide: %v", err)
	}
	if provider.streamed {
		t.Error("Decide must not open a stream")
	}
}

func TestAProviderThatCannotStreamStillAnswers(t *testing.T) {
	provider := &plainProvider{}
	assistant := NewAssistant(provider, NewModelRouter("fast", "reasoning", "vision"))

	var received []string
	decision, err := assistant.DecideStream(context.Background(), turn(), func(delta string) {
		received = append(received, delta)
	})
	if err != nil {
		t.Fatalf("decide: %v", err)
	}
	if !provider.called {
		t.Error("the ordinary path should have been used")
	}
	if decision.Text != "Готово." {
		t.Errorf("text = %q", decision.Text)
	}
	if len(received) != 0 {
		t.Errorf("a provider that cannot stream should emit nothing: %v", received)
	}
}
