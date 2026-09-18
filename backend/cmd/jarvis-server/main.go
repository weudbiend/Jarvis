// Command jarvis-server is the JARVIS backend (README §31).
//
// It owns the AI provider key, the user accounts, the usage accounting and the
// rate limits. The Android app holds none of these.
package main

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/weudbiend/jarvis/backend/internal/adminui"
	"github.com/weudbiend/jarvis/backend/internal/ai"
	"github.com/weudbiend/jarvis/backend/internal/auth"
	"github.com/weudbiend/jarvis/backend/internal/config"
	"github.com/weudbiend/jarvis/backend/internal/httpapi"
	"github.com/weudbiend/jarvis/backend/internal/logging"
	"github.com/weudbiend/jarvis/backend/internal/ratelimit"
	"github.com/weudbiend/jarvis/backend/internal/store"
)

func main() {
	if err := run(); err != nil {
		slog.Error("server stopped", slog.String("error", err.Error()))
		os.Exit(1)
	}
}

func run() error {
	cfg, err := config.Load()
	if err != nil {
		return err
	}

	logger := logging.New(cfg.Environment)
	logger.Info("starting jarvis backend", slog.String("config", cfg.String()))
	if !cfg.AIConfigured() {
		key := "JARVIS_OPENAI_API_KEY"
		if cfg.AIProvider == config.ProviderAnthropic {
			key = "JARVIS_ANTHROPIC_API_KEY"
		}
		logger.Warn("no AI provider key is set: accounts, the operator panel and health checks work, "+
			"but assistant requests will be refused with 502 until the key is configured",
			slog.String("provider", cfg.AIProvider), slog.String("expected_key", key))
	}

	ctx, cancel := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer cancel()

	startupCtx, startupCancel := context.WithTimeout(ctx, 30*time.Second)
	defer startupCancel()

	dataStore, err := store.Open(startupCtx, cfg.DatabaseURL)
	if err != nil {
		return err
	}
	defer dataStore.Close()

	if err := dataStore.Migrate(startupCtx); err != nil {
		return err
	}

	limiter, err := ratelimit.NewLimiter(cfg.RedisURL, cfg.RateLimitPerMin)
	if err != nil {
		return err
	}
	defer limiter.Close()

	adminPanel, err := adminui.New(dataStore, limiter, cfg.JWTSecret, cfg.SecureCookies, logger)
	if err != nil {
		return err
	}
	if err := adminui.EnsureAdmin(startupCtx, dataStore, cfg.AdminUsername, cfg.AdminPassword, logger); err != nil {
		return err
	}

	server := httpapi.NewServer(
		cfg,
		dataStore,
		auth.NewTokenIssuer(cfg.JWTSecret, cfg.TokenTTL),
		ai.NewAssistant(
			aiProvider(cfg),
			ai.NewModelRouter(cfg.ModelFast, cfg.ModelReasoning, cfg.ModelVision),
		),
		ai.NewSearcher(cfg.SearchEndpoint, cfg.SearchAPIKey),
		limiter,
		logger,
		adminPanel.Handler(),
	)

	httpServer := server.HTTPServer()

	go func() {
		<-ctx.Done()
		shutdownCtx, shutdownCancel := context.WithTimeout(context.Background(), 20*time.Second)
		defer shutdownCancel()
		// Let in-flight assistant turns finish rather than cutting them off.
		if err := httpServer.Shutdown(shutdownCtx); err != nil {
			logger.Warn("graceful shutdown failed", slog.String("error", err.Error()))
		}
	}()

	logger.Info("listening", slog.String("addr", cfg.Addr))
	if err := httpServer.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
		return err
	}
	logger.Info("stopped")
	return nil
}

// aiProvider builds the client for the configured vendor. Both speak the same
// interface, so nothing downstream knows which one it got.
func aiProvider(cfg config.Config) ai.Provider {
	if cfg.AIProvider == config.ProviderAnthropic {
		return ai.NewAnthropicClient(cfg.AnthropicKey, cfg.AnthropicBaseURL)
	}
	return ai.NewClient(cfg.OpenAIKey, cfg.OpenAIBaseURL)
}
