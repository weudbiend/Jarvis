# Feature status

Required by the master AI coding instruction, §52 and §81. The vocabulary is
that document's:

| Status | Meaning |
| --- | --- |
| **IMPLEMENTED · UNIT-TESTED** | Written and covered by automated tests that ran in this repository. |
| **IMPLEMENTED · UNTESTED** | Written, reviewed, not executed. No Android build or device run has happened. |
| **PARTIALLY IMPLEMENTED** | Part of the capability works; the rest is named here. |
| **STUB** | Signature or shape only. |
| **NOT IMPLEMENTED** | Deliberately absent, with a reason. |
| **VERIFIED ON DEVICE** | Run on real hardware and observed to work. |

> **Nothing in this repository is VERIFIED ON DEVICE, and nothing has been
> compiled for Android.** See "Environment blockers" below. Every Android row is
> UNTESTED for that reason, however carefully it was written.

## Android — agent and tools

| Feature | Status | Notes |
| --- | --- | --- |
| Tool Engine (registry, schema, validation, capability gate, timeout, audit log) | IMPLEMENTED · UNIT-TESTED | 16 tests across validator, executor and registry. |
| Confirmation policy and answer parsing | IMPLEMENTED · UNIT-TESTED | Silence and unrelated speech are never consent. |
| Agent loop (plan → act → observe → verify → recover) | IMPLEMENTED · UNIT-TESTED | 7 tests including confirmation, offline and step limit. |
| Overall execution time budget | IMPLEMENTED · UNIT-TESTED | 90 s per request; `BUDGET_EXHAUSTED` stop reason. |
| Agent trace (§57) | IMPLEMENTED · UNTESTED | Rendered on the Diagnostics screen; redacted at capture. |
| Model routing | IMPLEMENTED · UNIT-TESTED | 5 tests. Server has the final say. |
| Local fast path | IMPLEMENTED · UNIT-TESTED | Deterministic commands only; still goes through the Tool Engine. |
| Interruption ("stop") | IMPLEMENTED · UNIT-TESTED | Parsed locally in three languages; never reaches the model. |
| Barge-in while JARVIS is speaking | NOT IMPLEMENTED | Needs the microphone open during TTS. Today the user taps, or speaks after. |
| Screen tools (read, find, click, long-click, type, scroll, swipe, back/home/recents) | IMPLEMENTED · UNTESTED | Accessibility behaviour cannot be proven without a device. |
| Screenshot + vision fallback | IMPLEMENTED · UNTESTED | API 30+; older devices are told so. |
| App control (open, close, resolve by spoken name, open URL) | IMPLEMENTED · UNTESTED | `close_app` backgrounds the app and says Android forbids force-stopping. |
| Contacts, calls, SMS | IMPLEMENTED · UNTESTED | Ambiguous names ask instead of guessing. |
| Notifications (listener, recent context, read tool) | IMPLEMENTED · UNTESTED | In memory only, 50 entries, 6 hours. |
| Calendar, reminders, location | IMPLEMENTED · UNTESTED | Events and alarms open the system UI pre-filled. |
| Web search | IMPLEMENTED · UNTESTED | Requires a search provider configured on the backend. |
| Application adapters (Telegram, WhatsApp, …) | NOT IMPLEMENTED | §25 allows them when generic accessibility is insufficient; no placeholder classes were created (§86). |

## Android — voice and platform

| Feature | Status | Notes |
| --- | --- | --- |
| Wake word (local, two-stage) | IMPLEMENTED · UNTESTED | Energy gate + on-device recognition. A keyword-spotting model would cut false positives; the interface is ready for one. |
| Speech-to-text | IMPLEMENTED · UNTESTED | Android recogniser, offline preferred where the device supports it. |
| Text-to-speech, queue, interruption, audio focus | IMPLEMENTED · UNTESTED | Ducks other audio and hands focus back. |
| Cloud STT / TTS | NOT IMPLEMENTED | Interfaces exist (`SpeechRecognizer`, `TextToSpeechEngine`); only the Android implementations are wired. |
| VoiceInteractionService + assistant role | IMPLEMENTED · UNTESTED | Role detection reads the real system setting. |
| Wake-word foreground service | IMPLEMENTED · UNTESTED | Microphone type, visible notification, stops when the setting is off. |
| Permission Center | IMPLEMENTED · UNTESTED | Real runtime, special-access and role state; permanently-denied routes to Settings. |
| Compose UI (10 screens) | IMPLEMENTED · UNTESTED | No UI tests; no screenshots taken. |
| Localisation (Uzbek, Russian, English) | IMPLEMENTED · UNTESTED | Every user-facing string, including everything the assistant says without the model. |
| Memory (short-term, long-term, user controls) | IMPLEMENTED · UNIT-TESTED (policy) | Storage itself is UNTESTED: Room needs a device or Robolectric. |
| Memory cloud sync | IMPLEMENTED · UNTESTED | Opt-in, local-first, best-effort mirroring with retry on enable. |
| Encrypted session storage | IMPLEMENTED · UNTESTED | Falls back to memory-only and logs it if the keystore fails. |
| Log redaction | IMPLEMENTED · UNIT-TESTED | Tokens, keys, passwords, card numbers, OTPs in three languages. |
| Diagnostics export | IMPLEMENTED · UNTESTED | Plain text, no secrets, shared through the system sheet. |
| Device-specific workarounds (Samsung, Xiaomi, …) | NOT IMPLEMENTED | §43 requires isolating them; none are known yet because nothing has run on hardware. |

## Backend

| Feature | Status | Notes |
| --- | --- | --- |
| Auth (register, login, bcrypt, JWT, expiry) | IMPLEMENTED · UNIT-TESTED | 5 tests including foreign-signature and expiry rejection. |
| Assistant turn endpoint | IMPLEMENTED · UNTESTED | Builds the provider request, maps the answer to a decision. No live provider call has been made from here. |
| Vision endpoint | IMPLEMENTED · UNTESTED | Validates the image before spending a call. |
| Web search endpoint | IMPLEMENTED · UNTESTED | Returns 503 when no provider is configured rather than inventing results. |
| Memory endpoints | IMPLEMENTED · UNIT-TESTED (refusal rules) | Credentials, PINs and OTPs are refused, Cyrillic included. |
| Usage and quotas | IMPLEMENTED · UNTESTED | Recorded from the provider's own token counts, never from the client. |
| Rate limiting | IMPLEMENTED · UNIT-TESTED | In-memory limiter tested; Redis path UNTESTED. |
| Versioned migrations | IMPLEMENTED · UNIT-TESTED | Ordering, well-formedness and a guard against destructive statements. |
| Model routing and cost estimates | IMPLEMENTED · UNIT-TESTED | Unknown models report zero rather than a guess. |
| WebSocket / streaming responses | NOT IMPLEMENTED | §65 says use it only where it earns its place; tool-calling turns are short and TTS starts at the end of the turn. Revisit for long answers. |
| Devices and session revocation tables | PARTIALLY IMPLEMENTED | Migration 0002 creates them; no endpoint writes to them yet. |
| Operator panel (login, overview, per-user spend, credential editing) | IMPLEMENTED · UNIT-TESTED | 11 tests: auth, CSRF, session forgery and expiry, credential change, chart. Never opened in a browser. |
| Public download page | IMPLEMENTED · UNTESTED | Served at `/`; the download URL comes from `JARVIS_DOWNLOAD_URL`. |
| Deployment with automatic HTTPS | IMPLEMENTED · UNTESTED | Caddy + compose for a VPS, `fly.toml` for Fly.io. Never deployed from here. |
| Server survey (`survey.sh`) | IMPLEMENTED · PARTIALLY TESTED | Run against this container: real ports, Docker, certificates, free-port suggestion. Never run on a server with nginx and Let's Encrypt. |
| Install alongside existing projects (proxy mode) | IMPLEMENTED · PARTIALLY TESTED | All three modes exercised with stubbed tools. No real reverse proxy has forwarded to it. |
| One-command VPS installer | IMPLEMENTED · PARTIALLY TESTED | Run twice against stubbed `docker`/`apt-get`/`ufw`/`curl`: clone, secrets, mode detection, idempotent re-run. Never run on a real VPS. |
| HTTPS without a domain (IP + own CA) | IMPLEMENTED · UNTESTED | `Caddyfile.ip` plus an APK built with `JARVIS_ALLOW_USER_CA=true`. No certificate has been issued or installed on a phone. |

## Excluded by instruction

| Feature | Status | Notes |
| --- | --- | --- |
| Banking, payments, OTP capture, card handling | NOT IMPLEMENTED | README §24 and master instruction §30, §90. Not to be built until explicitly authorised. |
| Smart home, PC control, desktop, wearables, local LLM | NOT IMPLEMENTED | README §57 future modules. |

## Environment blockers

**BLOCKED BY ENVIRONMENT** (master instruction §82).

*What could not be tested*

1. Any Android compilation: `./gradlew test`, `assembleDebug`, `assembleRelease`, `bundleRelease`.
2. Anything that needs hardware: accessibility, notification access, the
   assistant role, microphone, wake word, TTS, contacts, calls, SMS, calendar,
   location, Room storage, the Compose UI.
3. Live calls to an AI provider, and therefore the end-to-end agent loop.

*Why*

* No Android SDK is installed in this container, and `dl.google.com` — the
  Android Gradle Plugin and AndroidX repository — is blocked by the network
  policy. Maven Central is reachable, which is why the pure-Kotlin modules
  could be compiled and tested.
* No emulator and no physical device.
* No AI provider credentials, and none should be placed here.

*Exact commands to run where an SDK is available*

```bash
./gradlew test                 # expect: all unit tests pass, including the 49 already green here
./gradlew assembleDebug        # expect: app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # expect: signed APK, or a warning that it fell back to the debug key
./gradlew bundleRelease        # expect: app/build/outputs/bundle/release/app-release.aab
```

Then follow the device checklist in `docs/BUILD_APK.md` and update the rows above
to VERIFIED ON DEVICE only for what was actually observed.

The remaining work, ordered by what blocks what, is in `docs/WHATS_MISSING.md`.

*Expected first failures on a real build*

Unused imports and Compose preview warnings are likely. Anything beyond that —
a missing resource, an Android API used above `minSdk` 26 without a guard, a
KSP/Room mismatch — is a real defect to fix, not to suppress.
