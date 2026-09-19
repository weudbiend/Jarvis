package ai

import (
	"context"
	"encoding/json"
	"strings"
	"testing"
)

func TestModelRouting(t *testing.T) {
	router := NewModelRouter("fast-model", "reasoning-model", "vision-model")

	cases := map[Tier]string{
		TierFast:      "fast-model",
		TierReasoning: "reasoning-model",
		TierVision:    "vision-model",
		TierLocal:     "fast-model",
		Tier("junk"):  "fast-model",
	}
	for tier, want := range cases {
		if got := router.Model(tier); got != want {
			t.Errorf("tier %q: want %s, got %s", tier, want, got)
		}
	}
}

func TestEstimateCost(t *testing.T) {
	cost := EstimateCostUSD("gpt-4o-mini", TokenUsage{Input: 1_000_000, Output: 1_000_000})
	if cost < 0.74 || cost > 0.76 {
		t.Fatalf("unexpected cost estimate: %f", cost)
	}
	if EstimateCostUSD("some-unknown-model", TokenUsage{Input: 1000, Output: 1000}) != 0 {
		t.Fatal("an unknown model must report zero rather than a guess")
	}
}

func TestUnverifiedToolResultIsFlaggedToTheModel(t *testing.T) {
	rendered := renderToolResult(ToolResult{
		Tool:     "send_sms",
		OK:       true,
		Summary:  "Sent the message",
		Verified: false,
	})
	if !strings.Contains(rendered, "NOT verified") {
		t.Fatalf("the model must be told the effect is unconfirmed, got: %s", rendered)
	}
}

func TestDecodeTools(t *testing.T) {
	raw := json.RawMessage(`[
		{"name":"open_app","description":"Open an app","parameters":{"type":"object","properties":{}}}
	]`)
	tools, err := decodeTools(raw)
	if err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(tools) != 1 || tools[0].Function.Name != "open_app" || tools[0].Type != "function" {
		t.Fatalf("unexpected tools: %+v", tools)
	}
}

func TestSystemPromptStatesTheNonNegotiables(t *testing.T) {
	prompt := SystemPrompt("uz-UZ")
	// Each of these is a rule the product depends on and a past bug: acting
	// outside the tools, claiming an unverified effect, answering in the wrong
	// language, and taking a misheard word at face value.
	for _, requirement := range []string{
		"only through the tools",
		"NOT verified",
		"speech recogniser",
		"uz-UZ",
	} {
		if !strings.Contains(prompt, requirement) {
			t.Errorf("system prompt is missing %q", requirement)
		}
	}
}

// TestEstimateCostUSDPricesCacheSeparately pins the fix for a usage screen that
// read $2.59 for a month in which most of the input was cache hits. Counting a
// cache read as fresh input overstates it by a factor of ten on that part of
// the prompt, which for an agent — where every step resends the whole
// conversation — is most of the bill.
func TestEstimateCostUSDPricesCacheSeparately(t *testing.T) {
	// A million input tokens on Sonnet 5, nine tenths of them cache hits.
	cached := EstimateCostUSD("claude-sonnet-5", TokenUsage{
		Input:     1_000_000,
		CacheRead: 900_000,
	})
	fresh := EstimateCostUSD("claude-sonnet-5", TokenUsage{Input: 1_000_000})

	// $0.20 against $2.00.
	if cached >= fresh/5 {
		t.Fatalf("cache reads priced as fresh input: %v vs %v", cached, fresh)
	}
	if cached <= 0 {
		t.Fatalf("cache reads are cheap, not free: %v", cached)
	}
}

// TestEstimateCostUSDCountsCacheWritesAsDearer guards the other direction:
// writing a cache entry costs more than fresh input, and pretending otherwise
// would understate the first request of every conversation.
func TestEstimateCostUSDCountsCacheWritesAsDearer(t *testing.T) {
	written := EstimateCostUSD("claude-sonnet-5", TokenUsage{
		Input:      1_000_000,
		CacheWrite: 1_000_000,
	})
	fresh := EstimateCostUSD("claude-sonnet-5", TokenUsage{Input: 1_000_000})

	if written <= fresh {
		t.Fatalf("a cache write should cost more than fresh input: %v vs %v", written, fresh)
	}
}

// capturingProvider keeps the request it was given, so a test can look at the
// shape of what we send rather than only at what comes back.
type capturingProvider struct{ request ChatRequest }

func (c *capturingProvider) Chat(_ context.Context, request ChatRequest) (ChatResponse, error) {
	c.request = request
	return responseWith("Готово."), nil
}

// TestNothingThatChangesIsSentBeforeTheCachedPrefix pins the arrangement that
// makes prompt caching work at all.
//
// The system prompt and the tool definitions are the bulk of every request and
// are identical on every step. They can only be read back from the cache if
// nothing that changes step to step is sent ahead of them — and the current
// screen, which changes constantly, used to be a second system block sitting
// inside exactly that prefix. A command then paid full price for six thousand
// tokens on every one of its steps.
func TestNothingThatChangesIsSentBeforeTheCachedPrefix(t *testing.T) {
	provider := &capturingProvider{}
	assistant := NewAssistant(provider, NewModelRouter("fast", "reasoning", "vision"))

	request := turn()
	request.ScreenContext = "Telegram — Чаты\ne1 Жамшид Алиев"
	request.DeviceContext = "local time: Friday 19 September 2026, 14:03"
	if _, err := assistant.Decide(t.Context(), request); err != nil {
		t.Fatalf("decide: %v", err)
	}

	var systemBlocks int
	for _, message := range provider.request.Messages {
		if message.Role != "system" {
			continue
		}
		systemBlocks++
		if strings.Contains(contentToString(message.Content), "Жамшид Алиев") {
			t.Error("the current screen is inside the cached prefix, which breaks the cache every step")
		}
	}
	if systemBlocks != 1 {
		t.Errorf("want one system turn holding only the prompt, got %d", systemBlocks)
	}

	var sawScreen bool
	for _, message := range provider.request.Messages {
		if message.Role == "user" && strings.Contains(contentToString(message.Content), "Жамшид Алиев") {
			sawScreen = true
		}
	}
	if !sawScreen {
		t.Error("the screen was dropped instead of being moved after the prompt")
	}
}

// TestOnlyTheUnchangingPrefixIsMarkedForCaching guards the other half: one
// breakpoint, on the system turn. A second one at the end of the messages costs
// a quarter more for the tokens it writes and is never read back, because the
// server keeps no conversation — each step arrives with a new screen.
func TestOnlyTheUnchangingPrefixIsMarkedForCaching(t *testing.T) {
	client := NewAnthropicClient("sk-ant-test", "")
	params := client.params(ChatRequest{
		Model: "claude-haiku-4-5",
		Messages: []Message{
			{Role: "system", Content: "you are jarvis"},
			{Role: "user", Content: "current screen: telegram"},
			{Role: "user", Content: "Tool open_app ok: opened"},
		},
	})

	system, err := json.Marshal(params.System)
	if err != nil {
		t.Fatalf("marshal system: %v", err)
	}
	if count := strings.Count(string(system), "cache_control"); count != 1 {
		t.Errorf("want one breakpoint on the system turn, got %d: %s", count, system)
	}
	// An hour, not the five-minute default: five minutes covers the steps of one
	// command and nothing else, so a user who comes back ten minutes later pays
	// to write the whole prompt again. A read pushes the hour back for free.
	if !strings.Contains(string(system), `"ttl":"1h"`) {
		t.Errorf("the prefix should be kept for an hour: %s", system)
	}

	messages, err := json.Marshal(params.Messages)
	if err != nil {
		t.Fatalf("marshal messages: %v", err)
	}
	if strings.Contains(string(messages), "cache_control") {
		t.Errorf("the conversation is marked for caching but nothing will read it back: %s", messages)
	}
}

// TestEffortOnlyGoesToModelsThatTakeIt pins the other half of the model-tier
// split: the reasoning models think before they answer and take an effort
// level, and Haiku 4.5 — still the right model for a greeting — returns a 400
// for the same field. A 400 here is not a worse answer, it is the whole tier
// reporting itself unavailable, which is how a working assistant became "the
// model is unavailable" once before.
func TestEffortOnlyGoesToModelsThatTakeIt(t *testing.T) {
	client := NewAnthropicClient("sk-ant-test", "")

	for _, model := range []string{"claude-opus-5", "claude-sonnet-5", "claude-opus-4-8"} {
		params := client.params(ChatRequest{Model: model})
		if params.OutputConfig.Effort == "" {
			t.Errorf("%s: no effort was sent to a model that takes one", model)
		}
	}

	for _, model := range []string{"claude-haiku-4-5", "gpt-4o-mini"} {
		params := client.params(ChatRequest{Model: model})
		if params.OutputConfig.Effort != "" {
			t.Errorf("%s: effort was sent to a model that rejects it", model)
		}
	}
}

// TestSystemPromptTellsTheModelToBatchSteps pins the instruction that turned a
// command from ten calls to the provider into three. Without it the model asks
// for one step at a time and pays for the whole prompt again on each.
func TestSystemPromptTellsTheModelToBatchSteps(t *testing.T) {
	prompt := SystemPrompt("ru-RU")
	for _, requirement := range []string{
		"more than one tool call in a single answer",
		"in the order you wrote them",
		"steps that are a real choice",
		"Put anything sensitive last",
		"same reply as the steps",
		"thrown away",
	} {
		if !strings.Contains(prompt, requirement) {
			t.Errorf("system prompt is missing %q", requirement)
		}
	}
}
