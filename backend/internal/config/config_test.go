package config

import "testing"

// loadWith sets the two variables every configuration needs, then whatever the
// case under test cares about, and loads.
func loadWith(t *testing.T, pairs map[string]string) Config {
	t.Helper()
	t.Setenv("JARVIS_DATABASE_URL", "postgres://jarvis@localhost:5432/jarvis")
	t.Setenv("JARVIS_JWT_SECRET", "0123456789012345678901234567890123456789")
	for _, key := range []string{
		"JARVIS_AI_PROVIDER", "JARVIS_ANTHROPIC_API_KEY", "JARVIS_OPENAI_API_KEY",
		"JARVIS_MODEL_FAST", "JARVIS_MODEL_REASONING", "JARVIS_MODEL_VISION",
	} {
		t.Setenv(key, "")
	}
	for key, value := range pairs {
		t.Setenv(key, value)
	}
	cfg, err := Load()
	if err != nil {
		t.Fatalf("load: %v", err)
	}
	return cfg
}

func TestProviderFollowsTheKeyThatIsSet(t *testing.T) {
	cfg := loadWith(t, map[string]string{"JARVIS_ANTHROPIC_API_KEY": "sk-ant-test"})

	if cfg.AIProvider != ProviderAnthropic {
		t.Errorf("provider = %q, want anthropic", cfg.AIProvider)
	}
	if cfg.ModelFast != "claude-haiku-4-5" {
		t.Errorf("fast model = %q", cfg.ModelFast)
	}
	// The strongest model plans, because a request is two or three calls now
	// rather than fifteen — the question stopped being "which model can we
	// afford often" and became "which model gets it right first time".
	if cfg.ModelReasoning != "claude-opus-5" || cfg.ModelVision != "claude-opus-5" {
		t.Errorf("reasoning/vision = %q/%q", cfg.ModelReasoning, cfg.ModelVision)
	}
	if !cfg.AIConfigured() {
		t.Error("AIConfigured() = false with an Anthropic key set")
	}
}

func TestWithoutAnyKeyTheDefaultIsOpenAI(t *testing.T) {
	cfg := loadWith(t, nil)

	if cfg.AIProvider != ProviderOpenAI {
		t.Errorf("provider = %q, want openai", cfg.AIProvider)
	}
	if cfg.ModelFast != "gpt-4o-mini" {
		t.Errorf("fast model = %q", cfg.ModelFast)
	}
	if cfg.AIConfigured() {
		t.Error("AIConfigured() = true with no key at all")
	}
}

func TestAnExplicitProviderWinsOverThePresentKey(t *testing.T) {
	cfg := loadWith(t, map[string]string{
		"JARVIS_AI_PROVIDER":       "openai",
		"JARVIS_ANTHROPIC_API_KEY": "sk-ant-test",
		"JARVIS_OPENAI_API_KEY":    "sk-test",
	})

	if cfg.AIProvider != ProviderOpenAI {
		t.Errorf("provider = %q, want the one that was named", cfg.AIProvider)
	}
	if cfg.ModelFast != "gpt-4o-mini" {
		t.Errorf("fast model = %q, want the named provider's default", cfg.ModelFast)
	}
}

func TestNamingAProviderWithNoKeyIsNotSilentlyOverridden(t *testing.T) {
	// The operator asked for Anthropic and forgot the key. Falling back to the
	// other vendor would spend money on an account they did not choose, so the
	// server keeps the choice and reports itself unconfigured.
	cfg := loadWith(t, map[string]string{
		"JARVIS_AI_PROVIDER":    "anthropic",
		"JARVIS_OPENAI_API_KEY": "sk-test",
	})

	if cfg.AIProvider != ProviderAnthropic {
		t.Errorf("provider = %q", cfg.AIProvider)
	}
	if cfg.AIConfigured() {
		t.Error("AIConfigured() = true, but the chosen provider has no key")
	}
}

func TestNamedModelsOverrideTheDefaults(t *testing.T) {
	cfg := loadWith(t, map[string]string{
		"JARVIS_ANTHROPIC_API_KEY": "sk-ant-test",
		"JARVIS_MODEL_FAST":        "claude-sonnet-5",
	})

	if cfg.ModelFast != "claude-sonnet-5" {
		t.Errorf("fast model = %q", cfg.ModelFast)
	}
	if cfg.ModelReasoning != "claude-opus-5" {
		t.Errorf("reasoning model = %q, the untouched tier should keep its default", cfg.ModelReasoning)
	}
}
