// Package logging provides the server's structured logger.
//
// README §40 lists what must never be logged; Redact is the mechanical part of
// keeping that promise.
package logging

import (
	"log/slog"
	"os"
	"regexp"
	"strings"
)

func New(environment string) *slog.Logger {
	level := slog.LevelDebug
	if strings.EqualFold(environment, "production") {
		level = slog.LevelInfo
	}
	handler := slog.NewJSONHandler(os.Stdout, &slog.HandlerOptions{Level: level})
	return slog.New(handler)
}

var redactions = []*regexp.Regexp{
	regexp.MustCompile(`(?i)bearer\s+[A-Za-z0-9\-._~+/]+=*`),
	regexp.MustCompile(`sk-[A-Za-z0-9\-_]{16,}`),
	regexp.MustCompile(`eyJ[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]*`),
	regexp.MustCompile(`(?i)\b(password|secret|token|api[_-]?key)\b\s*[:=]\s*\S+`),
}

// Redact removes credentials from a string before it reaches a log line.
func Redact(input string) string {
	output := input
	for _, pattern := range redactions {
		output = pattern.ReplaceAllString(output, "[redacted]")
	}
	return output
}
