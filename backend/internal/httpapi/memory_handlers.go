package httpapi

import (
	"errors"
	"net/http"
	"regexp"
	"strings"
	"time"

	"github.com/weudbiend/jarvis/backend/internal/store"
)

type memoryResponse struct {
	ID        string `json:"id"`
	Kind      string `json:"kind"`
	Content   string `json:"content"`
	CreatedAt int64  `json:"created_at"`
	UpdatedAt int64  `json:"updated_at"`
}

type createMemoryRequest struct {
	Kind    string `json:"kind"`
	Content string `json:"content"`
}

var allowedMemoryKinds = map[string]bool{
	"IDENTITY": true, "PREFERENCE": true, "ROUTINE": true, "INSTRUCTION": true, "FACT": true,
}

// credentialPattern is the server-side half of the rule that JARVIS never
// stores secrets (README §26, §58). The client refuses too; neither side trusts
// the other to have done it.
//
// Go's \b is ASCII-only, so the Cyrillic terms are matched without it.
var credentialPattern = regexp.MustCompile(
	`(?i)\b(pin|cvv|cvc|otp|password|passcode|parol)\b` +
		`|(?i)(пароль|парол|код подтверждения)` +
		`|\b(?:\d[ -]?){13,19}\b`)

func (s *Server) handleListMemory(w http.ResponseWriter, r *http.Request) {
	entries, err := s.store.Memories(r.Context(), userID(r.Context()))
	if err != nil {
		s.logger.Error("list memory failed", "error", err.Error())
		writeError(w, http.StatusInternalServerError, "internal", "Could not read memory")
		return
	}
	response := make([]memoryResponse, 0, len(entries))
	for _, entry := range entries {
		response = append(response, toMemoryResponse(entry))
	}
	writeJSON(w, http.StatusOK, response)
}

func (s *Server) handleCreateMemory(w http.ResponseWriter, r *http.Request) {
	var request createMemoryRequest
	if !decodeJSON(w, r, &request) {
		return
	}
	kind := strings.ToUpper(strings.TrimSpace(request.Kind))
	if !allowedMemoryKinds[kind] {
		writeError(w, http.StatusBadRequest, "invalid_kind", "Unknown memory kind")
		return
	}
	content := strings.TrimSpace(request.Content)
	if content == "" || len(content) > 1000 {
		writeError(w, http.StatusBadRequest, "invalid_content", "Memory content must be 1-1000 characters")
		return
	}
	if credentialPattern.MatchString(content) {
		writeError(w, http.StatusBadRequest, "refused_content",
			"Credentials, PINs and one-time codes are never stored")
		return
	}

	entry, err := s.store.CreateMemory(r.Context(), userID(r.Context()), kind, content)
	if err != nil {
		s.logger.Error("create memory failed", "error", err.Error())
		writeError(w, http.StatusInternalServerError, "internal", "Could not save that")
		return
	}
	writeJSON(w, http.StatusOK, toMemoryResponse(entry))
}

func (s *Server) handleDeleteMemory(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	if id == "" {
		writeError(w, http.StatusBadRequest, "missing_id", "No memory id given")
		return
	}
	if err := s.store.DeleteMemory(r.Context(), userID(r.Context()), id); err != nil {
		if errors.Is(err, store.ErrNotFound) {
			writeError(w, http.StatusNotFound, "not_found", "No such memory")
			return
		}
		s.logger.Error("delete memory failed", "error", err.Error())
		writeError(w, http.StatusInternalServerError, "internal", "Could not delete that")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleUsage(w http.ResponseWriter, r *http.Request) {
	user := userID(r.Context())
	since := time.Now().UTC().AddDate(0, 0, -30)

	summary, err := s.store.UsageSince(r.Context(), user, since)
	if err != nil {
		s.logger.Error("usage query failed", "error", err.Error())
		writeError(w, http.StatusInternalServerError, "internal", "Could not read usage")
		return
	}
	today, err := s.store.RequestsToday(r.Context(), user)
	if err != nil {
		today = 0
	}

	remaining := s.cfg.FreeDailyQuota - today
	if remaining < 0 {
		remaining = 0
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"period_start":       summary.PeriodStart.UnixMilli(),
		"period_end":         summary.PeriodEnd.UnixMilli(),
		"request_count":      summary.RequestCount,
		"input_tokens":       summary.InputTokens,
		"output_tokens":      summary.OutputTokens,
		"estimated_cost_usd": summary.CostUSD,
		"quota_requests":     s.cfg.FreeDailyQuota,
		"quota_remaining":    remaining,
	})
}

func toMemoryResponse(entry store.Memory) memoryResponse {
	return memoryResponse{
		ID:        entry.ID,
		Kind:      entry.Kind,
		Content:   entry.Content,
		CreatedAt: entry.CreatedAt.UnixMilli(),
		UpdatedAt: entry.UpdatedAt.UnixMilli(),
	}
}
