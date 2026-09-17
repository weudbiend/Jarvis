# What is still missing

An honest account of the distance between this repository and a JARVIS that
works on a real phone. Ordered by what blocks what.

## Tier 0 — nothing works until these are done

| # | Gap | Why it blocks everything | Effort |
| --- | --- | --- | --- |
| 1 | **The Android app has never been compiled.** | There was no Android SDK in the environment it was written in, and Google's Maven repository was unreachable. Unknown compile errors are certain; unknown *behaviour* is the real risk. | Push to GitHub, read the Actions log, fix. Hours, not days. |
| 2 | **Nothing has run on a phone.** | Accessibility, notification access, the assistant role and the wake word cannot be proven any other way. Every Android row in `FEATURE_STATUS.md` is written, not verified. | One device, one afternoon per subsystem. |
| 3 | **The backend has never called a real AI provider.** | The assistant turn, tool-calling, model routing and cost accounting are written against the OpenAI chat API but have never exchanged a single message with it. | An API key and one end-to-end run. |
| 4 | **The backend is not deployed.** | The APK refuses a non-HTTPS backend, so nothing works until a server exists. | `docs/DEPLOYMENT.md`, under an hour. |

Until 1–4 are done, everything below is speculation.

## Tier 1 — needed before other people touch it

| Gap | What is missing | Notes |
| --- | --- | --- |
| **Onboarding** | A first-run wizard that walks through microphone → accessibility → notifications → assistant role → sign-in. | The Permission Center exists, but a new user is dropped in front of it with no guidance. This is the difference between "installs and works" and "installs and gets deleted". |
| **Release keystore** | Not created. | One `keytool` command (`docs/BUILD_APK.md`). Losing it later means no upgrades, ever. |
| **Crash reporting** | None. | Diagnostics can be exported by hand, but nobody will. A crash reporter, or at least an endpoint the app can POST a redacted report to. |
| **Email** | No verification, no password reset. | Someone who forgets their password today is finished. |
| **Refresh tokens** | Access token only, 30-day expiry, no rotation. | Long-lived bearer tokens on a phone are a real risk. |
| **Backups** | No `pg_dump` schedule. | Accounts, memory and usage history live in one volume. |
| **Battery measurement** | Never measured. | The wake-word gate keeps the microphone open. If it costs 10%/hour, the product is dead and nobody has checked. |

## Tier 2 — what makes it feel like an assistant rather than a demo

| Gap | Why it matters |
| --- | --- |
| **Barge-in** | Interrupting mid-sentence needs the microphone open while TTS plays. Today "stop" works only between turns. |
| **Streaming** | The user waits for the whole answer before hearing anything. Streaming the first sentence into TTS would cut perceived latency in half. |
| **A real wake-word model** | The energy gate plus on-device recognition works, but false positives and battery cost are unknown. openWakeWord or Porcupine drops in behind `WakeWordDetector`. |
| **Application adapters** | Generic accessibility will break on Telegram's next redesign. §25 allows isolated adapters; none exist. |
| **Vendor workarounds** | Xiaomi and Samsung kill background services and restrict accessibility differently. None are handled because nothing has run on those devices. |
| **Latency budget** | No measurement of wake word → speech → model → tool → answer. If it is four seconds, people stop using it. |

## Tier 3 — business, not engineering

| Gap | Notes |
| --- | --- |
| **Subscriptions and payments** | The daily quota is the only spending control. No plans, no billing, no Click/Payme integration. |
| **A public website beyond the download page** | The backend serves `/` with install instructions. No release notes, no support page. |
| **Privacy policy and terms** | Required before real users, and required by every app store. Not written. |
| **Analytics** | The operator panel shows usage and cost. Nothing shows retention, which commands are used, or where the agent fails. |
| **Support channel** | No way for a beta tester to report anything. |

## Deliberately excluded

Banking, payments automation, OTP handling and card handling: excluded by
README §24 and master instruction §30 and §90 until explicitly authorised, with
official APIs.

Smart home, PC control, desktop JARVIS, wearables, local LLM: README §57 future
modules.

## The shortest path to a working beta

1. Deploy the backend (`docs/DEPLOYMENT.md`) — an hour.
2. Push and let Actions build the debug APK; fix what the compiler finds.
3. Install on one phone, grant the permissions, and try exactly one command:
   *"Jarvis, open Telegram."* That single flow exercises voice, the agent loop,
   the tool engine, accessibility and verification at once (master instruction §88).
4. Fix what that reveals. Repeat with *"find Aziz"*, then *"read his message"*.
5. Only then widen: notifications, SMS, the rest.

Steps 3–4 are where the real state of this project will become visible. Nothing
in the code review, the unit tests or these documents substitutes for that first
sentence spoken to a real phone.
