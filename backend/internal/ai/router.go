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

// TokenUsage is what one request actually consumed.
//
// Input is the whole prompt, cached parts included; CacheRead and CacheWrite
// are the parts of it that came from or went into the prompt cache. They are
// separate because they are charged separately, and treating them as ordinary
// input is not a rounding error: on a request whose prompt is nine tenths
// cached it overstates the bill roughly fourfold.
type TokenUsage struct {
	Input      int
	CacheRead  int
	CacheWrite int
	Output     int
}

const (
	// A cache hit costs a tenth of fresh input, and writing one costs a
	// quarter more than fresh input — the price of the next nine reads.
	cacheReadRate  = 0.10
	cacheWriteRate = 1.25
)

func EstimateCostUSD(model string, usage TokenUsage) float64 {
	price, ok := pricePerMillionTokens[model]
	if !ok {
		// Unknown model: report zero rather than a made-up number.
		return 0
	}
	// Whatever was not read from or written to the cache was charged in full.
	// Clamped at zero because a provider that reports the three inconsistently
	// should make the estimate wrong, not negative.
	fresh := usage.Input - usage.CacheRead - usage.CacheWrite
	if fresh < 0 {
		fresh = 0
	}
	return (float64(fresh)*price.Input +
		float64(usage.CacheRead)*price.Input*cacheReadRate +
		float64(usage.CacheWrite)*price.Input*cacheWriteRate +
		float64(usage.Output)*price.Output) / 1_000_000
}
