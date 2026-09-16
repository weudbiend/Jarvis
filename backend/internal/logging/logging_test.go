package logging

import (
	"strings"
	"testing"
)

func TestRedactRemovesCredentials(t *testing.T) {
	cases := []string{
		"Authorization: Bearer abc123def456ghi789",
		"key sk-abcdefghijklmnopqrstuvwxyz",
		"password=hunter2",
	}
	for _, input := range cases {
		if got := Redact(input); strings.Contains(got, "hunter2") ||
			strings.Contains(got, "abc123def456ghi789") ||
			strings.Contains(got, "sk-abcdefghijklmnopqrstuvwxyz") {
			t.Errorf("secret survived redaction: %q -> %q", input, got)
		}
	}
}
