# JARVIS architecture

This document describes what exists in the repository today and where each part
of the specification lives. The `README` is the product specification and
`docs/MASTER_INSTRUCTION.md` is the engineering contract; this is the map, and
`docs/FEATURE_STATUS.md` is the honest account of what has actually been run.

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
| `:core:ai` | Kotlin JVM | Agent loop, model routing, local command interpreter, interruption, context building, execution trace |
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

## What one command costs

A request like "open Telegram, find Мама and write to her" is eight or nine
actions on the phone. It used to be eight or nine calls to the provider too —
the loop asked for one step, ran it, and asked again — and each of those calls
carried the whole system prompt and every tool definition afresh. That is where
ten cents a command came from, and most of it bought nothing: tapping search and
typing a name are not decisions, they are the plan the model already had.

Two things changed that, and they are worth keeping in mind together:

- **One answer, several steps.** The model may return a batch of tool calls;
  `AgentLoop` runs them in order and stops at the first failure, reporting the
  rest as not attempted. The steps that *are* decisions — which row of the search
  results is the user's own chat — still end the batch, because that is judgement
  and judgement needs the screen. `AgentLoop.MAX_BATCH` bounds how far ahead
  anybody is allowed to plan.
- **A cache prefix that actually matches.** The tool definitions and the system
  prompt are six thousand identical tokens on every step; everything that changes
  — the screen, the clock, the tool results — is sent after them, so they are read
  back at a tenth of the input price. The screen used to be a second system block,
  inside the prefix, which broke the match on every single step.

Inside a batch only a launch and the last step wait for the screen to settle. The
step that follows is the better witness anyway: typing into a search field only
succeeds if the tap opened it, and if it did not, the step fails and the whole
screen comes back.

## Protocols, and what selling them would take

A protocol is a name and a list of steps, stored on the phone. It is made by
saying "запомни это как…" after something worked, or built step by step in the
editor, which draws its fields from the tool registry — every action declares
its own arguments, so a capability added tomorrow is editable the same day
without anybody writing a form for it. Running one costs nothing: no model, no
network, no tokens.

A protocol is a guess about the screen, written before the screen was there to
look at, and the guess is often wrong by one step: the command that tried to type
into Telegram's search field was written by somebody who did not know the field
does not exist until the magnifier is tapped. So a step that fails on the screen
— nothing to tap, the wrong screen in front, an argument that meant nothing here
— does not end the command. What the protocol managed, the failure that stopped
it and the screen as it is now go to the model, which finishes the job from
there: one request, on a command that would otherwise have failed. A step that
fails on the *phone* — no permission, the service stopped, the app not installed
— stops and says which, because no amount of thinking installs an app.

Sharing is a copy. `ProtocolCodec` writes a short JSON document, the phone's own
share sheet sends it anywhere, and the author keeps theirs — nothing is moved,
nothing is revoked. What arrives is read, written out step by step, and saved
only when the person says so; ids are minted on the receiving side and a
document naming a tool this phone lacks is refused whole.

Selling them is a different system, and worth writing down before anybody
starts it:

- **A catalogue on the server** — protocols as rows with an author, a price, a
  description and a version, not files passed hand to hand. Selling something
  that is a copyable text file needs the copy to live somewhere the seller
  controls.
- **Payments**, which means picking a rail (Payme/Click locally, Stripe abroad),
  holding money for authors, and paying them out. This is the part with legal
  and tax weight, not the part with code weight.
- **Identity for authors**, so a buyer knows whose steps will run on their
  phone, and so a bad actor can be removed.
- **Moderation**, because an imported protocol can send messages and spend
  money. The step-by-step review before import is the floor, not the ceiling.
- **The operator's own account pays nothing.** A flag on the account, applied in
  the catalogue, not a special build.

None of that is in the app today. The parts that would otherwise need redoing
later — the author travelling with a shared protocol, the review before import,
ids minted on receipt — are.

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

**The agent speaks in message ids, not sentences.** `AgentOutcome.reply` is an
`AssistantMessage`: either text the model produced in the user's language, or a
`LocalMessageId` that the Android layer renders from Uzbek, Russian or English
resources. That is what keeps an Uzbek conversation from ending in an English
error (master instruction §42).

**Every run leaves a trace.** `AgentTrace` records request, plan, tool,
observation, verification and response with redaction applied at capture, and
the Diagnostics screen shows the last twenty runs (master instruction §57).

**Process start stays empty, and that is enforced by more than good manners.**
The system starts this process to bind the accessibility service and gives it a
limited time to answer; a process that is busy opening databases loses the race
and the phone reports the service as not working correctly with its switch still
on. `JarvisApplication.onCreate` therefore builds nothing, and a dependency that
ships a content provider is a dependency that runs before it — WorkManager was
declared, used by no line of code, and starting its database at every cold
start. It is gone.

**Why the process died is written down before it dies.** `CrashLog` installs an
uncaught-exception handler at the very start of `onCreate` and the accessibility
service records when it connects and when it is taken away. A crash leaves a
stack trace; the phone killing the app leaves a connect with nothing after it.
Those two look identical on the settings page and want opposite fixes, and the
diagnostics report now tells them apart instead of anybody guessing.

**One request has a time budget.** 90 seconds, after which the loop stops and
says so, alongside the step limit and the per-tool timeout (master instruction
§28).

## Not implemented, on purpose

* Banking and payments — explicitly out of scope for the beta (§24).
* Application adapters (`TelegramAdapter` and friends) — the generic
  accessibility path works today; adapters are the §52 follow-up.
* Cloud STT — the interface exists (`SpeechRecognizer`), the Android
  implementation is the only one wired (§10).
* Everything in §57 (smart home, PC control, local LLM, …).
