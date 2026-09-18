package ai

import (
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
	cost := EstimateCostUSD("gpt-4o-mini", 1_000_000, 1_000_000)
	if cost < 0.74 || cost > 0.76 {
		t.Fatalf("unexpected cost estimate: %f", cost)
	}
	if EstimateCostUSD("some-unknown-model", 1000, 1000) != 0 {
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
