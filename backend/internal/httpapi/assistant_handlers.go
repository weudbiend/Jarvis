package httpapi

import (
	"encoding/base64"
	"encoding/json"
	"errors"
	"net/http"
	"strings"

	"github.com/weudbiend/jarvis/backend/internal/ai"
	"github.com/weudbiend/jarvis/backend/internal/store"
)

type assistantMessageRequest struct {
	ConversationID      string          `json:"conversation_id"`
	Message             string          `json:"message"`
	ToolResults         []ai.ToolResult `json:"tool_results"`
	Tools               json.RawMessage `json:"tools"`
	ScreenContext       string          `json:"screen_context"`
	MemoryContext       string          `json:"memory_context"`
	ConversationContext string          `json:"conversation_context"`
	Language            string          `json:"language"`
	Tier                string          `json:"tier"`
	Step                int             `json:"step"`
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

	decision, err := s.assistant.Decide(r.Context(), ai.TurnRequest{
		ConversationID:      request.ConversationID,
		UserMessage:         request.Message,
		ToolResults:         request.ToolResults,
		Tools:               request.Tools,
		ScreenContext:       request.ScreenContext,
		MemoryContext:       request.MemoryContext,
		ConversationContext: request.ConversationContext,
		Language:            defaultLanguage(request.Language),
		Tier:                ai.Tier(request.Tier),
		Step:                request.Step,
	})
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
			EstimatedCostUSD: ai.EstimateCostUSD(decision.Model, decision.InputTokens, decision.OutputTokens),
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
		CostUSD:      ai.EstimateCostUSD(decision.Model, decision.InputTokens, decision.OutputTokens),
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
