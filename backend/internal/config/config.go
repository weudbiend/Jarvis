// Package config loads server configuration from the environment.
//
// Secrets live in the environment (or a secret manager), never in the
// repository and never in the APK — see README §30.
package config

import (
	"errors"
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

type Config struct {
	Addr        string
	DatabaseURL string
	RedisURL    string
	JWTSecret   []byte
	TokenTTL    time.Duration

	// Which vendor serves assistant requests: "anthropic" or "openai".
	AIProvider       string
	OpenAIKey        string
	OpenAIBaseURL    string
	AnthropicKey     string
	AnthropicBaseURL string
	ModelFast        string
	ModelReasoning   string
	ModelVision      string
	SearchAPIKey     string
	SearchEndpoint   string
	RateLimitPerMin  int
	FreeDailyQuota   int
	Environment      string

	// First-run credentials for the operator panel. Used only while the admins
	// table is empty; afterwards the panel manages its own credentials.
	AdminUsername string
	AdminPassword string
	// False only for plain-HTTP local development.
	SecureCookies bool

	// Shown on the public download page (README §71).
	DownloadURL string
	AppVersion  string
}

// Load reads configuration and fails loudly when something required is missing,
// rather than starting a server that cannot serve.
func Load() (Config, error) {
	cfg := Config{
		Addr:             listenAddr(),
		DatabaseURL:      firstSet("JARVIS_DATABASE_URL", "DATABASE_URL"),
		RedisURL:         firstSet("JARVIS_REDIS_URL", "REDIS_URL"),
		TokenTTL:         envDuration("JARVIS_TOKEN_TTL", 720*time.Hour),
		OpenAIKey:        os.Getenv("JARVIS_OPENAI_API_KEY"),
		OpenAIBaseURL:    env("JARVIS_OPENAI_BASE_URL", "https://api.openai.com/v1"),
		AnthropicKey:     os.Getenv("JARVIS_ANTHROPIC_API_KEY"),
		AnthropicBaseURL: env("JARVIS_ANTHROPIC_BASE_URL", ""),
		SearchAPIKey:     os.Getenv("JARVIS_SEARCH_API_KEY"),
		SearchEndpoint:   env("JARVIS_SEARCH_ENDPOINT", ""),
		RateLimitPerMin:  envInt("JARVIS_RATE_LIMIT_PER_MIN", 60),
		FreeDailyQuota:   envInt("JARVIS_FREE_DAILY_QUOTA", 500),
		Environment:      env("JARVIS_ENV", "development"),
		AdminUsername:    os.Getenv("JARVIS_ADMIN_USERNAME"),
		AdminPassword:    os.Getenv("JARVIS_ADMIN_PASSWORD"),
		DownloadURL:      os.Getenv("JARVIS_DOWNLOAD_URL"),
		AppVersion:       os.Getenv("JARVIS_APP_VERSION"),
	}
	cfg.SecureCookies = cfg.IsProduction() || env("JARVIS_SECURE_COOKIES", "") == "true"
	cfg.AIProvider = resolveProvider(cfg)
	fast, reasoning, vision := defaultModels(cfg.AIProvider)
	cfg.ModelFast = env("JARVIS_MODEL_FAST", fast)
	cfg.ModelReasoning = env("JARVIS_MODEL_REASONING", reasoning)
	cfg.ModelVision = env("JARVIS_MODEL_VISION", vision)

	secret := os.Getenv("JARVIS_JWT_SECRET")
	if len(secret) < 32 {
		return Config{}, errors.New("JARVIS_JWT_SECRET must be set and at least 32 characters")
	}
	cfg.JWTSecret = []byte(secret)

	if cfg.DatabaseURL == "" {
		return Config{}, errors.New("JARVIS_DATABASE_URL (or DATABASE_URL) must be set")
	}
	// A missing provider key is not fatal: the server still serves accounts, the
	// operator panel and health checks, and the assistant endpoints answer 502
	// "provider unavailable" honestly. That makes a staged install possible —
	// stand the server up, add the key when you have it. main() logs a warning.
	return cfg, nil
}

func (c Config) IsProduction() bool { return strings.EqualFold(c.Environment, "production") }

// AIConfigured reports whether assistant requests can be served at all.
func (c Config) AIConfigured() bool {
	if c.AIProvider == ProviderAnthropic {
		return c.AnthropicKey != ""
	}
	return c.OpenAIKey != ""
}

const (
	ProviderAnthropic = "anthropic"
	ProviderOpenAI    = "openai"
)

// resolveProvider takes the setting when there is one, and otherwise picks the
// vendor whose key is present. Naming a provider with no key is left alone: the
// server starts, says so in the log, and answers 502 rather than quietly
// billing an account the operator did not mean to use.
func resolveProvider(cfg Config) string {
	switch strings.ToLower(env("JARVIS_AI_PROVIDER", "")) {
	case ProviderAnthropic:
		return ProviderAnthropic
	case ProviderOpenAI:
		return ProviderOpenAI
	}
	if cfg.AnthropicKey != "" {
		return ProviderAnthropic
	}
	return ProviderOpenAI
}

// defaultModels is the tiering each vendor gets when the deployment names no
// models: a small model for ordinary turns, a stronger one for multi-step plans
// and for screenshots.
func defaultModels(provider string) (fast, reasoning, vision string) {
	if provider == ProviderAnthropic {
		/*
		 * The strongest model does the thinking, because there is so little
		 * thinking left to pay for.
		 *
		 * A request used to be ten or fifteen calls, and the model that made
		 * them had to be cheap or the phone was unaffordable. It is two or
		 * three now, so the question changed: not "which model can we afford
		 * fifteen times", but "which model gets it right the first time". Opus
		 * 5 is two and a half times Sonnet per token and thinks before it
		 * answers, which is exactly what a plan written for a screen nobody has
		 * seen yet needs.
		 *
		 * Both are one environment variable away — JARVIS_MODEL_REASONING —
		 * and the honest arithmetic is in the deployment guide. Haiku stays on
		 * greetings, where there is nothing to work out.
		 */
		return "claude-haiku-4-5", "claude-opus-5", "claude-opus-5"
	}
	return "gpt-4o-mini", "gpt-4o", "gpt-4o"
}

// listenAddr honours PORT, which most hosted platforms set for you.
func listenAddr() string {
	if addr := os.Getenv("JARVIS_ADDR"); addr != "" {
		return addr
	}
	if port := os.Getenv("PORT"); port != "" {
		return ":" + port
	}
	return ":8080"
}

// firstSet returns the first non-empty variable, so our own name wins and the
// platform's name still works.
func firstSet(keys ...string) string {
	for _, key := range keys {
		if value := os.Getenv(key); value != "" {
			return value
		}
	}
	return ""
}

func env(key, fallback string) string {
	if value := os.Getenv(key); value != "" {
		return value
	}
	return fallback
}

func envInt(key string, fallback int) int {
	value := os.Getenv(key)
	if value == "" {
		return fallback
	}
	parsed, err := strconv.Atoi(value)
	if err != nil {
		return fallback
	}
	return parsed
}

func envDuration(key string, fallback time.Duration) time.Duration {
	value := os.Getenv(key)
	if value == "" {
		return fallback
	}
	parsed, err := time.ParseDuration(value)
	if err != nil {
		return fallback
	}
	return parsed
}

func (c Config) String() string {
	// Never print secrets (README §40).
	return fmt.Sprintf("addr=%s env=%s provider=%s models=[%s %s %s] redis=%t search=%t",
		c.Addr, c.Environment, c.AIProvider, c.ModelFast, c.ModelReasoning, c.ModelVision,
		c.RedisURL != "", c.SearchAPIKey != "")
}
