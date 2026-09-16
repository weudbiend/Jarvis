# JARVIS architecture

This document describes what exists in the repository today and where each part
of the README's specification lives. The README remains the product
specification and architectural contract; this is the map.

## Shape of the system

```
Voice / text
    ↓
VoiceSessionController        :core:voice      wake word → STT → agent → TTS
    ↓
AgentLoop                     :core:ai         plan → act → observe → verify
    ↓                ↘
ToolExecutor          AssistantGateway → JARVIS backend → AI provider
    ↓                                     (Go, holds the provider key)
Tool implementations          :core:accessibility, :core:device, :core:notifications, :data
    ↓
Android APIs
```

## Modules

| Module | Kind | Responsibility |
| --- | --- | --- |
| `:app` | Android app | Composition root, manifest, navigation, DI graph |
| `:domain` | Kotlin JVM | Models and contracts: tools, UI snapshot, memory, permissions, settings |
| `:core:common` | Kotlin JVM | Logger, redaction, dispatchers, text matching |
| `:core:tools` | Kotlin JVM | Tool Engine: registry, validation, capability gate, confirmation, audit log |
| `:core:ai` | Kotlin JVM | Agent loop, model routing, local command interpreter, context building |
| `:core:memory` | Kotlin JVM | Short-term context and what may be remembered |
| `:core:accessibility` | Android lib | `AccessibilityService`, `AccessibilityController`, screen tools |
| `:core:notifications` | Android lib | `NotificationListenerService`, recent-notification store, tool |
| `:core:voice` | Android lib | `VoiceInteractionService`, session state machine, foreground service |
| `:core:audio` | Android lib | STT, TTS and wake-word implementations |
| `:core:device` | Android lib | Apps, telephony, SMS, contacts, media, calendar, location tools |
| `:core:permissions` | Android lib | Real permission state for runtime, special access and the assistant role |
| `:core:security` | Android lib | Encrypted token storage, logcat sink, diagnostics export |
| `:core:ui` | Android lib | Theme and shared Compose components |
| `:data` | Android lib | Backend client, Room storage, settings, repositories |
| `:feature:*` | Android libs | Assistant, permissions, memory and settings screens |
| `backend/` | Go service | Accounts, AI access, usage, quotas, rate limits, web search |

`:core:device` is not named in README §45; that section describes a structure
which "may evolve as the project grows". It exists so that system APIs
(PackageManager, telephony, contacts, calendar) stay out of `:app` and out of
the feature modules.

The four pure-Kotlin modules (`:domain`, `:core:common`, `:core:tools`,
`:core:ai`, `:core:memory`) carry the reasoning and safety logic and are
unit-tested on the JVM without an emulator.

## The path of one command

"Jarvis, send Aziz that I'm coming."

1. `EnergyGatedWakeWordDetector` hears the wake word locally — no audio leaves
   the device for detection (§9).
2. `AndroidSpeechRecognizer` transcribes the command (§10).
3. `LocalCommandInterpreter` looks for a local shortcut. "Send Aziz…" is not one,
   so the turn goes to the model (§34).
4. `AgentLoop` sends the available tools, a compact screen summary and short
   memory to the backend (§17, §26, §31).
5. The model answers with `send_sms(contact="Aziz", message="I'm coming")`.
6. `ToolExecutor` checks the SMS and contacts capabilities, validates the
   arguments, and — because SMS is `ELEVATED` — returns `NeedsConfirmation`
   instead of executing (§19, §20, §23).
7. JARVIS speaks the confirmation prompt and reopens the microphone.
8. Only an explicit "yes" runs the tool; anything unclear asks again (§23).
9. `SendSmsTool` resolves the contact — asking if two people match (§13) — and
   hands the message to the radio, reporting `verified=false` because delivery
   is not something the app can confirm (§54).
10. The model is told exactly that, and phrases the reply accordingly (§29).

## Deliberate decisions

**Manual dependency injection.** `AppContainer` wires the graph by hand. With
this many OS-instantiated services, one readable file beats generated code and
one less build-time dependency (§46 rules 3 and 8).

**Tool results carry a `verified` flag.** A tool that cannot observe its own
effect says so, and that flag reaches the model in the prompt. This is the
mechanism behind "never fabricate success" (§29, §54).

**The catalogue sent to the model is filtered.** Only tools whose capabilities
are granted — and, when offline, only those that work offline — are advertised
(§35, §38).

**Wake-word detection is two-stage.** A cheap energy gate on raw audio, then one
short on-device recognition pass. It is replaceable: implement `WakeWordDetector`
and change one line in `AppContainer` (§9).

**Nothing is backed up.** Session token, memory and history are excluded from
Android backup and device transfer (§30, §55).

## Not implemented, on purpose

* Banking and payments — explicitly out of scope for the beta (§24).
* Application adapters (`TelegramAdapter` and friends) — the generic
  accessibility path works today; adapters are the §52 follow-up.
* Cloud STT — the interface exists (`SpeechRecognizer`), the Android
  implementation is the only one wired (§10).
* Everything in §57 (smart home, PC control, local LLM, …).
