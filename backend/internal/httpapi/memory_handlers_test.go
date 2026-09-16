package httpapi

import "testing"

func TestCredentialPatternRefusesSecrets(t *testing.T) {
	refused := []string{
		"my pin is 4821",
		"password: hunter2",
		"card 4111 1111 1111 1111",
		"пароль от банка",
	}
	for _, content := range refused {
		if !credentialPattern.MatchString(content) {
			t.Errorf("should have been refused: %q", content)
		}
	}

	allowed := []string{
		"prefers Uzbek at home",
		"calls his brother Aziz every Friday",
		"wants short answers",
	}
	for _, content := range allowed {
		if credentialPattern.MatchString(content) {
			t.Errorf("should have been stored: %q", content)
		}
	}
}

func TestOnlyKnownMemoryKindsAreAccepted(t *testing.T) {
	if allowedMemoryKinds["SOMETHING_ELSE"] {
		t.Fatal("unknown kinds must be rejected")
	}
	for _, kind := range []string{"IDENTITY", "PREFERENCE", "ROUTINE", "INSTRUCTION", "FACT"} {
		if !allowedMemoryKinds[kind] {
			t.Errorf("kind %s should be accepted", kind)
		}
	}
}
