# Changelog

Semantic versioning, as required by README §41.

## 0.1.0-alpha — unreleased

First implementation of the project described in the README.

### Android

- Multi-module Gradle project (`:app`, `:domain`, `:data`, `:core:*`,
  `:feature:*`) that builds from the command line without Android Studio.
- Tool Engine: registry, JSON-schema contracts, argument validation, capability
  gating, confirmation policy, timeouts, redacted audit log.
- Agent loop with local-command fast path, tool execution, screen re-observation,
  failure recovery, step limit and honest failure reporting.
- `AccessibilityService` plus a single `AccessibilityController`: read screen,
  click, long-click, type, scroll, swipe, back/home/recents, screenshot.
- `NotificationListenerService` with an in-memory recent-notification store.
- `VoiceInteractionService`, assistant session, delegating recognition service
  and a microphone foreground service.
- Wake word (local, two-stage), Android speech recognition, Android TTS with
  interruption, queueing and voice selection.
- 24 tools: apps, screen, device, contacts, calls, SMS, notifications, calendar,
  reminders, location, web search, screenshot with vision fallback.
- Compose UI: assistant, conversation, permission center, voice settings, memory,
  connected capabilities, usage, account, privacy, diagnostics.
- Encrypted session storage, log redaction, diagnostics export.

### Backend

- Go service with versioned `/api/v1` API: auth, assistant turn, vision, search,
  memory, usage, config, health.
- PostgreSQL schema applied on boot; optional Redis rate limiting.
- Server-side model routing, usage accounting and daily quotas.
- Memory endpoint refuses credentials, PINs and one-time codes.

### Infrastructure

- GitHub Actions: debug APK on every push, signed release APK/AAB on tags,
  backend build/vet/format/test.
- Release signing material read from GitHub secrets; nothing sensitive in git.

### Known issues

- The Android app has not been compiled or run on a device in this environment
  (no Android SDK available); only the pure-Kotlin modules and the Go backend
  have been built and tested here. See `docs/BUILDING.md`.
- Wake-word detection uses an energy gate plus on-device recognition. It works,
  but a dedicated keyword-spotting model would reduce false positives and
  battery use.
- Cloud speech-to-text is defined by the `SpeechRecognizer` interface but only
  the Android implementation is wired.
- Vendor-specific background-execution behaviour (README §39) has not been
  tested across manufacturers.
