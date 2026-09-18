package ai

import "strings"

// Tier mirrors the client's routing hint (README §32). The server has the final
// say, because only the server knows which models it is configured with.
type Tier string

const (
	TierFast      Tier = "fast"
	TierReasoning Tier = "reasoning"
	TierVision    Tier = "vision"
	TierLocal     Tier = "local"
)

type ModelRouter struct {
	fast      string
	reasoning string
	vision    string
}

func NewModelRouter(fast, reasoning, vision string) *ModelRouter {
	return &ModelRouter{fast: fast, reasoning: reasoning, vision: vision}
}

// Model picks the model for a tier. A local hint means the client thought it
// could handle it alone and changed its mind, so it gets the fast model.
func (r *ModelRouter) Model(tier Tier) string {
	switch Tier(strings.ToLower(string(tier))) {
	case TierVision:
		return r.vision
	case TierReasoning:
		return r.reasoning
	case TierFast, TierLocal:
		return r.fast
	default:
		return r.fast
	}
}

func (r *ModelRouter) VisionModel() string { return r.vision }

// pricePerMillionTokens is used for cost estimates only (README §33); billing
// reconciliation is done against the provider's own invoices.
// List prices in US dollars per million tokens, as published on 2026-06-24. A
// model that is not here reports zero rather than a guess, so an unfamiliar
// model shows no cost at all instead of a wrong one.
var pricePerMillionTokens = map[string]struct{ Input, Output float64 }{
	"gpt-4o":           {Input: 2.50, Output: 10.00},
	"gpt-4o-mini":      {Input: 0.15, Output: 0.60},
	"claude-haiku-4-5": {Input: 1.00, Output: 5.00},
	"claude-sonnet-5":  {Input: 2.00, Output: 10.00},
	"claude-opus-5":    {Input: 5.00, Output: 25.00},
}

func EstimateCostUSD(model string, inputTokens, outputTokens int) float64 {
	price, ok := pricePerMillionTokens[model]
	if !ok {
		// Unknown model: report zero rather than a made-up number.
		return 0
	}
	return (float64(inputTokens)*price.Input + float64(outputTokens)*price.Output) / 1_000_000
}
