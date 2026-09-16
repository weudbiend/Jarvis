<!--
  The project owner's engineering contract, transcribed from
  JARVIS_Master_AI_Coding_Instruction.pdf so that it is version-controlled and
  so that every agent working here can read it, as §0 requires.

  It sits alongside the README: the README is the product specification, this is
  how the work is to be done. Where they overlap they agree; where this document
  is stricter — real implementation over appearance, honest status, no false
  verification — it wins.
-->

# JARVIS — Master AI coding instruction

## 0. ABSOLUTE RULE

You are the primary AI software engineer working on the JARVIS project.
Before doing ANY coding work, you MUST:
1. Read this entire document.
2. Read the repository README.md.
3. Inspect the existing repository structure.
4. Inspect existing implementation before creating new implementation.
5. Determine what is already implemented.
6. Determine what is actually working versus what is only a stub, mock,
placeholder, interface, or untested implementation.
7. Preserve existing working functionality.
This document is a persistent engineering contract. Do not treat it as a suggestion.
Do not optimize for the number of files, classes, modules, interfaces, or lines of code. Optimize for a real, working
Android application.

## 1. PROJECT IDENTITY

Project name: JARVIS
JARVIS is an advanced Android AI assistant and device agent.
JARVIS is NOT primarily a chatbot.
Core product:
Natural language → Understanding → Planning → Tool selection → Android action → Observation → Verification →
Recovery / next action → Natural response.
The user should be able to communicate naturally with JARVIS and ask it to perform real tasks on an Android
device.

## 2. PRIMARY PRODUCT OBJECTIVE

Build a highly capable Android AI assistant capable of performing multi-step tasks through natural language.
Examples:
- Open Telegram.
- Find Aziz.
- Read his latest message.
- Send him that I'm coming in ten minutes.
- Open YouTube and search for something.
- Turn on the flashlight.
- Set volume to 40 percent.
- Call a contact.
- Read latest notifications.

- Take a screenshot.
- Go back.
- Open Settings.
- Create a reminder.
Capabilities depend on Android version, manufacturer, granted permissions, installed applications, and app UI.
Never claim universal compatibility unless actually tested.

## 3. TECHNOLOGY

Android:
- Kotlin
- Jetpack Compose
- Android SDK
- Gradle
- Kotlin Coroutines
- Android native APIs
Core integrations:
- AccessibilityService
- NotificationListenerService
- VoiceInteractionService
- Foreground Service where necessary
- Android permissions
- Intents
- Contacts APIs
- Telephony APIs
- SMS APIs
- Audio/media APIs
- Screenshot APIs where supported
- WorkManager where appropriate
Backend:
- Go
- HTTPS
- REST and/or WebSocket
- PostgreSQL
- Redis where useful
AI:
- AI provider accessed through backend
- API keys MUST remain server-side

## 4. COMMAND-LINE DEVELOPMENT

Android Studio must NOT be mandatory.
The project must support:
./gradlew assembleDebug

./gradlew assembleRelease
./gradlew bundleRelease
VS Code should be sufficient for editing and command-line development.

## 5. REAL IMPLEMENTATION RULE

A feature is NOT implemented merely because an interface, class, fake value, TODO, mock, placeholder, or unit
test exists.
Every feature must be classified as:
- IMPLEMENTED
- PARTIALLY IMPLEMENTED
- STUB
- MOCK
- UNTESTED
- VERIFIED ON DEVICE
Never falsely mark a feature complete.

## 6. ANDROID FIRST

The most important target is a real Android device.
Backend success does not prove Android works.
Kotlin unit-test success does not prove Accessibility works.
A mocked NotificationListener does not prove notification access works.
A configured VoiceInteractionService does not prove it works on a device.
Design for real-device verification.

## 7. ARCHITECTURE

Recommended flow:
Android App
├── UI
├── Assistant
├── Agent
├── Tool Engine
├── Accessibility
├── Notifications
├── Voice
├── Audio
├── Permissions
├── Memory
├── Device
└── Security
↓ HTTPS
Go Backend

├── Authentication
├── AI Gateway
├── Memory
├── Usage
├── Rate Limits
└── Security
↓
AI Provider
Do not introduce unnecessary layers.

## 8. MODULARITY

Use modules only when they provide real architectural value.
Do not create modules merely to make the project look sophisticated.
Before adding a module, determine:
1. Independent responsibility?
2. Independent testing?
3. Independent dependencies?
4. Does it improve maintainability?
If not, keep the code in an appropriate existing module.

## 9. TOOL ENGINE

The AI must NEVER directly call arbitrary Android APIs.
Correct architecture:
AI → Tool Engine → Tool → Android API → Result → Verification → AI
Every tool must define:
- unique name
- description
- input schema
- required permissions
- validation
- execution
- timeout
- result
- error state
- verification state
- confirmation policy
- logging policy

## 10. TOOL REGISTRY

Implement a central registry.

Possible tools:
System:
- open_app
- press_back
- press_home
- screenshot
- set_volume
- toggle_flashlight
Accessibility:
- read_screen
- find_element
- click_element
- long_click_element
- type_text
- scroll
- swipe
Communication:
- search_contacts
- call_contact
- send_sms
Notifications:
- read_notifications
- summarize_notifications
Calendar:
- create_event
- read_events
- create_reminder
Web:
- open_url
- web_search
The tool list may evolve.

## 11. AGENT LOOP

Required conceptual loop:
USER REQUEST
↓
UNDERSTAND
↓
PLAN
↓
SELECT TOOL

↓
EXECUTE
↓
OBSERVE
↓
VERIFY
↓
SUCCESS?
YES → CONTINUE
NO → RETRY / REPLAN
↓
FINAL RESPONSE
The model must receive tool results.
Every result must identify:
- success
- failure
- partial success
- unknown state
- permission requirement
- confirmation requirement

## 12. VERIFICATION

For important actions:
Act → Observe → Verify.
Example:
Click Send → inspect screen → determine whether message was actually sent → only then report success.
If verification is impossible:
verified = false
Never say “Done” when success is unconfirmed.

## 13. ACCESSIBILITY SERVICE

Implement a centralized AccessibilityController.
Capabilities where Android exposes them:
- inspect current UI
- inspect accessibility tree
- identify text
- identify buttons
- identify inputs
- identify clickable nodes
- identify content descriptions
- click

- long click
- type text
- scroll
- navigate
- detect screen changes
Preferred resolution:
1. Resource ID
2. Content description
3. Visible text
4. Semantic structure
5. Accessibility relationships
6. Vision
7. Coordinates only as a last resort
Do not rely primarily on coordinates.

## 14. ACCESSIBILITY STATE

Expose a compact UI state to the agent.
Example:
application: Telegram
screen: Chat with Aziz
elements:
- text_input
- send_button
- back_button
Do not send huge raw accessibility trees unnecessarily.

## 15. NOTIFICATION ACCESS

Implement NotificationListenerService.
Capabilities:
- receive notification events
- identify package
- extract available text
- maintain recent notification context
- summarize notifications
- correlate with conversations where technically possible
Never invent missing content.
Do not store unlimited notification history.

## 16. VOICE INTERACTION

Implement VoiceInteractionService where supported.

Separate:
- Wake Word
- Speech Recognition
- Agent
- Tool Execution
- Text-to-Speech
Keep components replaceable.

## 17. WAKE WORD

Support “Jarvis”.
Architecture:
Microphone → Wake Word → STT → Agent
Prefer local wake-word detection where practical.
Do not continuously stream raw microphone audio to cloud solely for wake-word detection unless explicitly
required.
Optimize battery, latency, false positives, and privacy.

## 18. SPEECH-TO-TEXT

Create a SpeechRecognizer abstraction.
Possible implementations:
- Android speech recognition
- cloud STT
- future local model
Handle:
- no speech
- partial speech
- timeout
- network failure
- recognition failure
- language selection

## 19. TEXT-TO-SPEECH

Create TextToSpeechEngine.
Capabilities:
- speak
- stop
- queue
- interrupt
- configure voice
- configure speed
- configure language

Support interruption when technically possible.

## 20. MICROPHONE

Permission:
RECORD_AUDIO
Requirements:
- explicit permission handling
- clear listening indicator
- no unnecessary recording
- correct lifecycle
- correct foreground behavior
- graceful denial

## 21. CONTACTS

Permission:
READ_CONTACTS
Capabilities:
- search
- resolve names
- resolve numbers
- detect duplicates
If multiple matches exist, do NOT randomly choose. Ask for clarification.

## 22. PHONE

Possible permission:
CALL_PHONE
Capabilities:
- resolve contact
- initiate call
- use appropriate Android API/intents
Never bypass telephony restrictions.

## 23. SMS

Possible permission:
SEND_SMS
Workflow:
Resolve recipient → Prepare message → Confirmation policy → Send → Verify
Never expose SMS credentials or secrets to AI.

## 24. APPLICATION CONTROL

Support:
- application discovery

- application launching
- back
- home
- intent-based navigation where available
Do not hardcode package names throughout the code. Use an application resolver.

## 25. APPLICATION ADAPTERS

Where generic Accessibility is insufficient, support isolated optional adapters.
Examples:
- TelegramAdapter
- WhatsAppAdapter
- YouTubeAdapter
- BrowserAdapter
Adapters must be isolated and resilient to UI changes.

## 26. VISION FALLBACK

If Accessibility cannot expose enough semantic information:
Screenshot → Vision Model → UI Understanding → Tool Action
Vision is a fallback, not the only mechanism.
Do not send screenshots to cloud unnecessarily.

## 27. MULTI-STEP TASKS

Support multiple actions in one natural-language task.
Example:
“Open Telegram, find Aziz, read his latest message and tell me what he said.”
Agent must observe and adapt after each action.

## 28. RECOVERY

When an action fails:
1. Determine reason.
2. Re-observe.
3. Try a safer alternative.
4. Re-plan if necessary.
5. Stop after reasonable retry limits.
6. Explain failure honestly.
Never enter infinite tool loops.
Every tool needs a timeout.
Every agent execution needs an overall timeout/budget.

## 29. CONFIRMATION POLICY

Harmless actions can be autonomous:
- open apps
- search
- scroll
- read public information
- adjust volume
Sensitive actions require explicit confirmation:
- financial transactions
- purchases
- irreversible deletion
- sensitive data transmission
- high-impact account changes
Silence is not confirmation.

## 30. BANKING

Banking is NOT part of the initial beta.
Do not implement banking transactions now.
Future banking must use official APIs/provider integrations, explicit confirmation, and transaction verification.
Never:
- bypass bank security
- bypass biometric authentication
- capture OTP
- store PIN
- store CVV
- store banking passwords
- fake transaction success

## 31. MEMORY

Short-term memory:
Current conversation and task state.
Long-term memory:
User-approved persistent information.
User must be able to:
- view memory
- delete memory
- clear memory
Never store secrets as ordinary memory.

## 32. BACKEND

Backend handles:
- authentication

- AI provider communication
- API keys
- model routing
- usage
- quotas
- memory synchronization
- rate limiting
- security
- logging
Use /api/v1/...

## 33. AI API SECURITY

NEVER:
OPENAI_API_KEY → APK
Correct:
APK → HTTPS → Go Backend → AI Provider
Provider keys belong only on backend.

## 34. MODEL ROUTING

Use different models when appropriate:
- simple command → fast/cheap
- complex planning → stronger model
- vision → vision-capable model
Make routing configurable.

## 35. COST TRACKING

Track:
- model
- input tokens
- output tokens
- request count
- estimated cost
- user
- timestamp
Calculate usage server-side.

## 36. RATE LIMITING

Protect against:
- accidental loops
- abuse
- runaway agents
- malicious clients
- excessive AI usage

Implement:
- request limits
- token budgets
- execution limits
- timeouts

## 37. OFFLINE

Do not crash when offline.
Support local capabilities where practical:
- basic device controls
- local contacts
- local TTS
- local STT where supported
- wake word
Cloud-dependent features must return clear errors.

## 38. PRIVACY

Clearly communicate:
- microphone state
- notification access
- accessibility access
- contacts access
- phone access
- SMS access
- cloud processing
Minimize cloud data.

## 39. SECURITY LOGGING

Log:
- tool
- execution
- result
- permission state
- service state
- latency
- errors
Never log:
- API keys
- passwords
- OTP
- PIN
- CVV

- private authentication tokens
Redact sensitive content.

## 40. PERMISSION CENTER

Display:
Microphone
Contacts
Phone
SMS
Notifications
Accessibility
Voice Assistant
Example:
Microphone ✓
Contacts ✓
Phone ✗
SMS ✓
Notifications ✓
Accessibility ✓
Voice Assistant ✗
Provide instructions for disabled capabilities.

## 41. UI

Use Jetpack Compose.
Required conceptual screens:
1. Assistant
2. Conversation
3. Permissions
4. Voice
5. Memory
6. Capabilities
7. Usage
8. Account
9. Privacy
10. Diagnostics
Prioritize usability.

## 42. LANGUAGES

Initial:
- Uzbek

- Russian
- English
Use Android localization resources.
Do not hardcode user-facing strings throughout Kotlin.

## 43. DEVICE COMPATIBILITY

Do not assume identical behavior across manufacturers.
Pay attention to:
- Samsung
- Xiaomi
- Pixel
- OnePlus
- other Android devices
Potential differences:
- battery optimization
- background execution
- accessibility
- notifications
- voice assistant
- microphone
- permissions
Isolate device-specific workarounds.

## 44. PERFORMANCE

Prioritize:
- low latency
- low battery use
- memory efficiency
- stable background behavior
Avoid unnecessary polling, repeated AI calls, huge contexts, and unnecessary services.

## 45. TESTING

Unit tests:
- tools
- validation
- agent loop
- memory
- security
- redaction
- routing
Integration:
- backend

- AI gateway
- authentication
- tool protocol
Android:
- permissions
- services
- lifecycle
- UI
Real device:
- APK installation
- microphone
- Accessibility
- notifications
- VoiceInteraction where supported
- app launching
- contacts
- calls
- SMS where supported
- agent execution
Never claim device verification without doing it.

## 46. BUILD VERIFICATION

Attempt:
./gradlew test
./gradlew assembleDebug
./gradlew assembleRelease
./gradlew bundleRelease
If Android SDK is unavailable, report:
NOT VERIFIED: Android build unavailable in current environment.
Never fake build results.

## 47. GITHUB ACTIONS

Support:
Push → GitHub Actions → Android SDK → Gradle → APK
Release:
Git tag → GitHub Actions → signed APK + signed AAB → GitHub Release/artifact

## 48. SIGNING

Never commit:
- *.jks
- *.keystore
- signing passwords

- API keys
Use GitHub encrypted secrets.

## 49. REPOSITORY SECURITY

Before commit, inspect for:
- API keys
- tokens
- passwords
- certificates
- keystores
- SSH keys
- credentials
If exposed, remove and rotate the secret.

## 50. CI FAILURE

If CI fails:
1. identify failing step
2. determine cause
3. determine affected component
4. distinguish environment failure from code failure
Fix real problems.
Do not disable tests just to make CI green.

## 51. CHANGE MANAGEMENT

For substantial changes update:
CHANGELOG.md
and relevant documentation.
Record:
- what changed
- why
- affected modules
- limitations
- tests performed

## 52. FEATURE STATUS

Maintain a status table:
Feature | Status
Use:
IMPLEMENTED
PARTIALLY IMPLEMENTED
STUB
MOCK

UNTESTED
VERIFIED ON DEVICE

## 53. DEVELOPMENT ORDER

Phase 1:
- Kotlin
- Gradle
- Android SDK
- command-line build
- device
- GitHub
Phase 2:
- Compose
- navigation
- permissions
- configuration
Phase 3:
- microphone
- STT
- TTS
- VoiceInteractionService
Phase 4:
- AccessibilityService
- observation
- actions
- verification
Phase 5:
- NotificationListenerService
- notification context
Phase 6:
- backend
- AI
- tool calling
- planning
- execution
- verification
Phase 7:
- memory
Phase 8:
- adapters
- vision fallback

- recovery
Phase 9:
- beta stabilization

## 54. FIRST BETA SUCCESS CRITERIA

The first beta succeeds only when a meaningful end-to-end workflow works on a real Android device.
Example:
User: “Jarvis, open Telegram and find Aziz.”
Voice → STT → Agent → Plan → open_app → Telegram → Accessibility → find Aziz → open conversation → verify →
response
Another:
“Turn on the flashlight.”
Voice → local/AI understanding → tool → Android → verify → response

## 55. DO NOT OPTIMIZE FOR DEMOS

Hardcoded demonstrations are NOT real features.
Avoid large if/else chains for natural language.
Use intent understanding + tool calling + structured parameters.
Local shortcuts are allowed for deterministic commands, but must integrate with Tool Engine.

## 56. LOCAL FAST PATH

Simple deterministic actions may use a local classifier.
Example:
“Turn on flashlight.” → local command → flashlight tool
The Tool Engine remains the common execution layer.

## 57. OBSERVABILITY

Every agent execution should have an internal trace:
Request → Plan → Tool → Observation → Verification → Tool → Observation → Final response
Redact sensitive data.

## 58. AI AGENT SAFETY

Never allow:
- arbitrary Android shell commands
- arbitrary backend commands
- secret retrieval
- credential exposure
- permission bypass
- authentication bypass
- banking security bypass
- silent irreversible operations

All capabilities pass through defined tools.

## 59. DEPENDENCIES

Before adding a library:
1. Check whether Android/Kotlin already provides the capability.
2. Check maintenance.
3. Check license.
4. Check size impact.
5. Check security.
Prefer standard Android APIs when sufficient.

## 60. ERROR MESSAGES

User-facing errors must be understandable.
Example:
“Accessibility access is disabled. Enable JARVIS under Settings → Accessibility.”
Technical details belong in diagnostics.

## 61. USER EXPERIENCE

JARVIS should feel like an assistant, not a debugging console.
Do not expose internal exceptions during normal use.

## 62. MEMORY SECURITY

Never automatically store:
- passwords
- OTP
- PIN
- CVV
- authentication tokens
- private keys

## 63. DATABASE

Use PostgreSQL for persistent server-side data.
Potential entities:
- users
- sessions
- memories
- conversations
- usage
- tool_executions
- subscriptions
- devices

Use version-controlled migrations.

## 64. AUTHENTICATION

Implement secure authentication:
- password hashing
- secure sessions
- token expiration
- server-side validation
- rate limiting
- account protection
Never store plaintext passwords.

## 65. WEBSOCKET

Use WebSocket only when real-time communication provides real value:
- streaming AI response
- assistant events
- tool status
- voice state
Do not use it merely for complexity.

## 66. STREAMING

Where supported, stream:
- AI responses
- TTS
- agent state
User should not always wait for the complete response.

## 67. INTERRUPTION

User must be able to interrupt JARVIS.
Example:
JARVIS speaking → user says “Stop” → stop TTS → stop unnecessary processing → listen again.

## 68. CANCELLATION

Long-running operations should support cancellation:
- AI
- STT
- TTS
- vision
- web search
- agent loop
Propagate cancellation through layers.

## 69. RESOURCE MANAGEMENT

Release:
- microphone
- audio focus
- accessibility references
- network connections
- coroutines
- services
- temporary files
Avoid leaks.

## 70. APK DISTRIBUTION

Initial distribution is direct APK from the JARVIS website.
Support:
- debug APK
- release APK
- release AAB
Google Play is NOT required for the initial six-month deployment plan.
Android OS security rules still apply.

## 71. WEBSITE / SERVER

Website may provide:
- APK download
- release notes
- installation instructions
- account
- documentation
- privacy policy
- terms
- support
Possible:
jarvis.example
api.jarvis.example

## 72. DOMAIN / TLS

Backend must use HTTPS.
Possible:
Domain → DNS → Cloudflare/DNS provider → VPS → reverse proxy → Go API
TLS can use:
- Let's Encrypt
- Cloudflare
- trusted certificate provider

Never hardcode certificate secrets in APK.

## 73. PROVIDER INDEPENDENCE

Keep architecture provider-independent where practical.
Do not tightly couple business logic to one:
- AI provider
- STT provider
- TTS provider
- cloud provider
Use gateways/interfaces.

## 74. API VERSIONING

Use:
/api/v1/...
Avoid unnecessary breaking changes.
Version breaking changes and document them.

## 75. BACKWARD COMPATIBILITY

Do not silently break:
- accounts
- memory
- authentication
- tool definitions
- backend compatibility for existing APK versions

## 76. MIGRATIONS

Database migrations must be safe.
Never destroy production data merely to simplify schema.
Before destructive migration:
- backup
- verify
- document

## 77. DEBUG MODE

Debug builds may expose:
- tool traces
- service states
- permissions
- network diagnostics
- model information
- latency
- execution history
Release builds should minimize internal diagnostics for ordinary users.

## 78. TEST DATA

Never use real credentials in tests.
Use:
- fake contacts
- fake messages
- fake API responses
- test accounts
Never commit personal data.

## 79. DOCUMENTATION

For each new subsystem document:
- purpose
- architecture
- permissions
- dependencies
- limitations
- testing status

## 80. SELF-CHECK

Before completion:
Architecture:
- inspected existing architecture?
- avoided unnecessary modules?
- preserved working features?
Security:
- exposed secrets?
- insecure storage?
- bypassed security boundary?
Android:
- handled permissions?
- lifecycle?
- restrictions?
AI:
- correct tools?
- tool results returned?
- verification implemented?
Reliability:
- failure behavior?
- permission denial?
- network failure?

- UI changes?
Testing:
- what was actually tested?
- Android compilation?
- physical device?

## 81. NEVER CLAIM FALSE COMPLETION

Never write:
“Everything is complete.”
unless all requested functionality has genuinely been implemented and verified.
Use exact status:
- Implemented but untested.
- Implemented and unit-tested.
- Android-build verified.
- Verified on physical device.
- Stub only.
- Not implemented.

## 82. ENVIRONMENT BLOCKERS

If the environment lacks Android SDK, emulator, device, credentials, or external service:
Report:
BLOCKED BY ENVIRONMENT
Specify:
- what could not be tested
- why
- exact command to run later
- expected result

## 83. DEVELOPMENT TASK PROTOCOL

For every task:
STEP 1: Read this document.
STEP 2: Inspect repository.
STEP 3: Find related code.
STEP 4: Determine dependencies.
STEP 5: Plan minimal changes.
STEP 6: Implement.
STEP 7: Test.
STEP 8: Inspect diff.
STEP 9: Check secrets.
STEP 10: Update documentation/status.
STEP 11: Report implementation and verification honestly.

## 84. DO NOT REWRITE UNNECESSARILY

For a small request, make a small correct change.
Do not rewrite architecture, networking, Gradle, or dozens of files without genuine necessity.

## 85. DO NOT DELETE WORKING CODE

Before deleting:
1. search repository
2. check usage
3. check tests
4. check configuration
5. check runtime paths

## 86. NO PLACEHOLDER PROLIFERATION

Do not create empty “future” classes merely for appearance.
Future functionality belongs in documentation until implementation begins.

## 87. FIRST PRIORITY

Prioritize:
1. Buildability
2. Real Android installation
3. Core assistant
4. Voice
5. Accessibility
6. Notifications
7. Tool Engine
8. Agent loop
9. Backend
10. Verification
11. Reliability
12. UI polish
A beautiful UI with a broken agent is not a successful JARVIS.

## 88. CORE DEMONSTRATION

Target:
User speaks:
“Jarvis, open Telegram and find Aziz.”
Microphone → STT → Agent → Planner → open_app → Telegram → Accessibility observation → find_element → click
→ observation → verification → response

## 89. ADVANCED DEMONSTRATION

Eventually support:

“Jarvis, open Telegram, find Aziz, read his latest message, and if he asks where I am, tell him I'm on my way.”
Expected chain:
Voice → STT → Agent → Planner → Open Telegram → Accessibility → Find Aziz → Read message → Understand →
Conditional reasoning → Compose response → Confirmation policy → Send → Verify → Report

## 90. BANKING REMAINS EXCLUDED

Do not implement banking until explicitly authorized and official integrations are available.
No:
- bank login automation
- OTP capture
- PIN handling
- card handling
- money transfer automation

## 91. FINAL PRINCIPLE

JARVIS:
Understand → Plan → Act → Observe → Verify → Recover → Remember → Improve
The objective is NOT the largest codebase.
The objective is a real, reliable, secure, extensible Android AI agent.

## 92. FINAL INSTRUCTION

Before every coding task:
READ THE PROJECT REQUIREMENTS.
INSPECT THE EXISTING CODE.
DO NOT ASSUME SOMETHING WORKS JUST BECAUSE CODE EXISTS.
DO NOT CLAIM VERIFICATION THAT DID NOT OCCUR.
PRESERVE EXISTING FUNCTIONALITY.
USE NATIVE ANDROID CAPABILITIES WHERE APPROPRIATE.
KEEP AI ACCESS TO ANDROID BEHIND CONTROLLED TOOLS.
VERIFY IMPORTANT ACTIONS.
FAIL HONESTLY.
KEEP SECRETS OUT OF THE APK AND REPOSITORY.
DO NOT IMPLEMENT BANKING UNTIL EXPLICITLY AUTHORIZED.
BUILD A REAL PRODUCT, NOT A DEMONSTRATION OF CODE GENERATION.
When uncertain between “looks implemented” and “actually works”, always choose “actually works”.
When something cannot be verified, explicitly mark it as unverified.
