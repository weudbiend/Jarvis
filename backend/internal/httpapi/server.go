package httpapi

import (
	"log/slog"
	"net/http"
	"time"

	"github.com/weudbiend/jarvis/backend/internal/ai"
	"github.com/weudbiend/jarvis/backend/internal/auth"
	"github.com/weudbiend/jarvis/backend/internal/config"
	"github.com/weudbiend/jarvis/backend/internal/ratelimit"
	"github.com/weudbiend/jarvis/backend/internal/store"
)

type Server struct {
	cfg       config.Config
	store     *store.Store
	tokens    *auth.TokenIssuer
	assistant *ai.Assistant
	searcher  *ai.Searcher
	limiter   ratelimit.Limiter
	logger    *slog.Logger
	// The operator panel, mounted under /admin. Optional: the API serves fine
	// without it.
	admin http.Handler
}

func NewServer(
	cfg config.Config,
	dataStore *store.Store,
	tokens *auth.TokenIssuer,
	assistant *ai.Assistant,
	searcher *ai.Searcher,
	limiter ratelimit.Limiter,
	logger *slog.Logger,
	admin http.Handler,
) *Server {
	return &Server{
		cfg:       cfg,
		store:     dataStore,
		tokens:    tokens,
		assistant: assistant,
		searcher:  searcher,
		limiter:   limiter,
		logger:    logger,
		admin:     admin,
	}
}

// Routes builds the versioned API surface listed in README §31.
func (s *Server) Routes() http.Handler {
	mux := http.NewServeMux()

	mux.HandleFunc("GET /health", s.handleHealth)
	mux.HandleFunc("GET /api/v1/config", s.handleConfig)

	mux.HandleFunc("POST /api/v1/auth/register", s.rateLimit(s.handleRegister))
	mux.HandleFunc("POST /api/v1/auth/login", s.rateLimit(s.handleLogin))
	mux.HandleFunc("POST /api/v1/auth/logout", s.authenticate(s.handleLogout))

	mux.HandleFunc("GET /api/v1/me", s.authenticate(s.handleMe))
	mux.HandleFunc("DELETE /api/v1/account", s.authenticate(s.handleDeleteAccount))

	mux.HandleFunc("POST /api/v1/assistant/message", s.authenticate(s.rateLimit(s.handleAssistantMessage)))
	mux.HandleFunc("POST /api/v1/assistant/message/stream", s.authenticate(s.rateLimit(s.handleAssistantStream)))
	mux.HandleFunc("POST /api/v1/assistant/vision", s.authenticate(s.rateLimit(s.handleVision)))
	mux.HandleFunc("POST /api/v1/assistant/search", s.authenticate(s.rateLimit(s.handleSearch)))

	mux.HandleFunc("GET /api/v1/memory", s.authenticate(s.handleListMemory))
	mux.HandleFunc("POST /api/v1/memory", s.authenticate(s.handleCreateMemory))
	mux.HandleFunc("DELETE /api/v1/memory/{id}", s.authenticate(s.handleDeleteMemory))

	mux.HandleFunc("GET /api/v1/usage", s.authenticate(s.handleUsage))

	// The public download page (README §71) and the operator panel.
	mux.HandleFunc("GET /{$}", s.handleLanding)
	if s.admin != nil {
		mux.Handle("/admin", s.admin)
		mux.Handle("/admin/", s.admin)
	}

	return s.withRecovery(s.withLogging(mux))
}

func (s *Server) HTTPServer() *http.Server {
	return &http.Server{
		Addr:              s.cfg.Addr,
		Handler:           s.Routes(),
		ReadHeaderTimeout: 10 * time.Second,
		ReadTimeout:       60 * time.Second,
		WriteTimeout:      90 * time.Second,
		IdleTimeout:       2 * time.Minute,
	}
}

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	if err := s.store.Ping(r.Context()); err != nil {
		writeError(w, http.StatusServiceUnavailable, "database_unavailable", "Database is unreachable")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "ok", "prompt": ai.PromptFingerprint()})
}

func (s *Server) handleConfig(w http.ResponseWriter, r *http.Request) {
	// What the APK is allowed to know before signing in.
	writeJSON(w, http.StatusOK, map[string]any{
		"min_supported_version_code": 1,
		// Which prompt this server is running, so the phone can show it beside
		// its own build number. "Did the server actually get updated?" is
		// otherwise unanswerable from the phone, and a deploy that never
		// happened is indistinguishable from a change that did not work.
		"prompt": ai.PromptFingerprint(),
		"features": map[string]bool{
			"vision":     s.cfg.OpenAIKey != "",
			"web_search": s.searcher.Configured(),
		},
	})
}
