package httpapi

import (
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"strings"

	"github.com/weudbiend/jarvis/backend/internal/ai"
	"github.com/weudbiend/jarvis/backend/internal/store"
)

// tokenUsage carries the four counts the estimate needs, in one place so the
// three call sites cannot drift apart.
func tokenUsage(decision ai.Decision) ai.TokenUsage {
	return ai.TokenUsage{
		Input:      decision.InputTokens,
		CacheRead:  decision.CacheReadTokens,
		CacheWrite: decision.CacheWriteTokens,
		Output:     decision.OutputTokens,
	}
}

type assistantMessageRequest struct {
	ConversationID string `json:"conversation_id"`
	Message        string `json:"message"`
	// Other readings of the same utterance, best first (see ai.TurnRequest).
	TranscriptAlternatives []string        `json:"transcript_alternatives"`
	ToolResults            []ai.ToolResult `json:"tool_results"`
	Tools                  json.RawMessage `json:"tools"`
	ScreenContext          string          `json:"screen_context"`
	MemoryContext          string          `json:"memory_context"`
	ConversationContext    string          `json:"conversation_context"`
	DeviceContext          string          `json:"device_context"`
	Language               string          `json:"language"`
	Tier                   string          `json:"tier"`
	Step                   int             `json:"step"`
}

// turnRequest is the same turn in the shape the assistant reasons about.
// Both handlers build it identically; they differ only in how the answer is
// delivered, and having built it twice is how the two drifted apart before.
func (request assistantMessageRequest) turnRequest() ai.TurnRequest {
	return ai.TurnRequest{
		ConversationID:         request.ConversationID,
		UserMessage:            request.Message,
		TranscriptAlternatives: request.TranscriptAlternatives,
		ToolResults:            request.ToolResults,
		Tools:                  request.Tools,
		ScreenContext:          request.ScreenContext,
		MemoryContext:          request.MemoryContext,
		ConversationContext:    request.ConversationContext,
		DeviceContext:          request.DeviceContext,
		Language:               defaultLanguage(request.Language),
		Tier:                   ai.Tier(request.Tier),
		Step:                   request.Step,
	}
}

type assistantMessageResponse struct {
	Type      string            `json:"type"`
	Text      string            `json:"text,omitempty"`
	ToolCalls []ai.DecisionCall `json:"tool_calls,omitempty"`
	Usage     *usageResponse    `json:"usage,omitempty"`
}

type usageResponse struct {
	Model            string  `json:"model"`
	InputTokens      int     `json:"input_tokens"`
	OutputTokens     int     `json:"output_tokens"`
	EstimatedCostUSD float64 `json:"estimated_cost_usd"`
}

func (s *Server) handleAssistantMessage(w http.ResponseWriter, r *http.Request) {
	var request assistantMessageRequest
	if !decodeJSON(w, r, &request) {
		return
	}
	if request.Message == "" && len(request.ToolResults) == 0 {
		writeError(w, http.StatusBadRequest, "empty_turn", "Nothing to reason about")
		return
	}

	user := userID(r.Context())
	if !s.withinQuota(w, r, user) {
		return
	}

	decision, err := s.assistant.Decide(r.Context(), request.turnRequest())
	if err != nil {
		if errors.Is(err, ai.ErrProviderUnavailable) {
			s.logger.Warn("ai provider unavailable", "error", err.Error())
			writeError(w, http.StatusBadGateway, "provider_unavailable",
				"The assistant is temporarily unavailable")
			return
		}
		s.logger.Error("assistant turn failed", "error", err.Error())
		writeError(w, http.StatusInternalServerError, "internal", "The assistant could not answer")
		return
	}

	s.recordUsage(r, user, decision)

	writeJSON(w, http.StatusOK, assistantMessageResponse{
		Type:      decision.Type,
		Text:      decision.Text,
		ToolCalls: decision.ToolCalls,
		Usage: &usageResponse{
			Model:            decision.Model,
			InputTokens:      decision.InputTokens,
			OutputTokens:     decision.OutputTokens,
			EstimatedCostUSD: ai.EstimateCostUSD(decision.Model, tokenUsage(decision)),
		},
	})
}

// handleAssistantStream answers the same turn as handleAssistantMessage, but
// sends the prose as the model writes it.
//
// Three event types go over the wire:
//
//	event: text   {"delta":"..."}   a piece of the answer, as it is written
//	event: done   {the full reply}  tool calls, the final text and the usage
//	event: error  {code, message}   something failed after streaming began
//
// The device speaks each sentence as it arrives, so the wait before JARVIS
// starts talking is the time to the first few words rather than to the last.
// Errors that happen before the first byte still use ordinary status codes —
// only a failure mid-stream has to be reported as an event, because by then the
// response has already said 200.
func (s *Server) handleAssistantStream(w http.ResponseWriter, r *http.Request) {
	var request assistantMessageRequest
	if !decodeJSON(w, r, &request) {
		return
	}
	if request.Message == "" && len(request.ToolResults) == 0 {
		writeError(w, http.StatusBadRequest, "empty_turn", "Nothing to reason about")
		return
	}

	user := userID(r.Context())
	if !s.withinQuota(w, r, user) {
		return
	}

	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	// nginx buffers proxied responses by default, which would hold every chunk
	// until the end and undo the point of this endpoint.
	w.Header().Set("X-Accel-Buffering", "no")
	w.WriteHeader(http.StatusOK)

	// Flushing is what turns a response into a stream, and it goes through the
	// response controller rather than a type assertion on w: middleware wraps
	// the writer, so asking w itself answers for the wrapper. Asking the wrong
	// object here once cost every turn a 500.
	//
	// If nothing in the chain can flush, the turn is still answered — the whole
	// stream simply arrives at the end, which the device parses the same way. A
	// late answer is worth more than a refused one, so this never fails the
	// request; it says so once in the log instead.
	controller := http.NewResponseController(w)
	streaming := true
	flush := func() {
		if !streaming {
			return
		}
		if err := controller.Flush(); err != nil {
			streaming = false
			s.logger.Warn("answer cannot be streamed, it will arrive in one piece",
				"error", err.Error())
		}
	}
	flush()

	send := func(event string, payload any) {
		body, err := json.Marshal(payload)
		if err != nil {
			s.logger.Error("encode stream event", "error", err.Error())
			return
		}
		fmt.Fprintf(w, "event: %s\ndata: %s\n\n", event, body)
		flush()
	}

	decision, err := s.assistant.DecideStream(r.Context(), request.turnRequest(), func(delta string) {
		send("text", map[string]string{"delta": delta})
	})
	if err != nil {
		if errors.Is(err, ai.ErrProviderUnavailable) {
			s.logger.Warn("ai provider unavailable", "error", err.Error())
			send("error", map[string]string{
				"code":    "provider_unavailable",
				"message": "The assistant is temporarily unavailable",
			})
			return
		}
		s.logger.Error("assistant turn failed", "error", err.Error())
		send("error", map[string]string{"code": "internal", "message": "The assistant could not answer"})
		return
	}

	s.recordUsage(r, user, decision)

	send("done", assistantMessageResponse{
		Type:      decision.Type,
		Text:      decision.Text,
		ToolCalls: decision.ToolCalls,
		Usage: &usageResponse{
			Model:            decision.Model,
			InputTokens:      decision.InputTokens,
			OutputTokens:     decision.OutputTokens,
			EstimatedCostUSD: ai.EstimateCostUSD(decision.Model, tokenUsage(decision)),
		},
	})
}

type visionRequest struct {
	Question    string `json:"question"`
	ImageBase64 string `json:"image_base64"`
	Language    string `json:"language"`
}

func (s *Server) handleVision(w http.ResponseWriter, r *http.Request) {
	var request visionRequest
	if !decodeJSON(w, r, &request) {
		return
	}
	if request.ImageBase64 == "" {
		writeError(w, http.StatusBadRequest, "missing_image", "No image was sent")
		return
	}
	// Validate before spending a vision call on it.
	if _, err := base64.StdEncoding.DecodeString(request.ImageBase64); err != nil {
		writeError(w, http.StatusBadRequest, "invalid_image", "The image could not be decoded")
		return
	}

	user := userID(r.Context())
	if !s.withinQuota(w, r, user) {
		return
	}

	decision, err := s.assistant.Describe(
		r.Context(), request.Question, request.ImageBase64, defaultLanguage(request.Language))
	if err != nil {
		s.logger.Warn("vision request failed", "error", err.Error())
		writeError(w, http.StatusBadGateway, "provider_unavailable", "Visual analysis is unavailable")
		return
	}

	s.recordUsage(r, user, decision)
	writeJSON(w, http.StatusOK, map[string]string{"description": decision.Text})
}

type searchRequest struct {
	Query    string `json:"query"`
	Language string `json:"language"`
	Limit    int    `json:"limit"`
}

func (s *Server) handleSearch(w http.ResponseWriter, r *http.Request) {
	var request searchRequest
	if !decodeJSON(w, r, &request) {
		return
	}
	if strings.TrimSpace(request.Query) == "" {
		writeError(w, http.StatusBadRequest, "empty_query", "The search query is empty")
		return
	}
	if !s.searcher.Configured() {
		writeError(w, http.StatusServiceUnavailable, "search_unconfigured",
			"Web search is not enabled on this server")
		return
	}

	results, err := s.searcher.Search(r.Context(), request.Query, request.Language, request.Limit)
	if err != nil {
		s.logger.Warn("search failed", "error", err.Error())
		writeError(w, http.StatusBadGateway, "search_failed", "The search provider did not answer")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"results": results})
}

// withinQuota enforces the daily allowance server-side, where the client
// cannot influence it (README §33).
func (s *Server) withinQuota(w http.ResponseWriter, r *http.Request, user string) bool {
	if s.cfg.FreeDailyQuota <= 0 {
		return true
	}
	used, err := s.store.RequestsToday(r.Context(), user)
	if err != nil {
		// Counting failed: allow the request rather than blocking the assistant.
		s.logger.Warn("quota check failed", "error", err.Error())
		return true
	}
	if used >= s.cfg.FreeDailyQuota {
		writeError(w, http.StatusTooManyRequests, "quota_exceeded",
			"You have used today's request allowance")
		return false
	}
	return true
}

func (s *Server) recordUsage(r *http.Request, user string, decision ai.Decision) {
	if decision.Model == "" {
		return
	}
	err := s.store.RecordUsage(r.Context(), store.UsageRecord{
		UserID:       user,
		Model:        decision.Model,
		InputTokens:  decision.InputTokens,
		OutputTokens: decision.OutputTokens,
		CostUSD:      ai.EstimateCostUSD(decision.Model, tokenUsage(decision)),
	})
	if err != nil {
		s.logger.Error("could not record usage", "error", err.Error())
	}
}

func defaultLanguage(language string) string {
	if strings.TrimSpace(language) == "" {
		return "en-US"
	}
	return language
}
