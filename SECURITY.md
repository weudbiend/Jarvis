# Security

Security is a first-class requirement for JARVIS (README §30, §49).

## Reporting a vulnerability

Please report security issues privately to the project owner rather than in a
public issue. Include a description, the affected component and, if possible, a
reproduction.

## What this project promises

**No AI provider keys in the APK.** The app talks only to the JARVIS backend
over HTTPS; the backend holds the provider key. `ApiClient` refuses a
non-HTTPS base URL outside local development.

**Secrets are never committed.** Keystores, `.env` files and
`keystore.properties` are git-ignored. CI reads signing material from GitHub
encrypted secrets and deletes the decoded keystore from the runner afterwards.

**Servers get deploy keys, not account tokens.** A classic `repo`-scoped personal
access token grants write access to every repository its owner has; a server that
only pulls code is given a read-only deploy key generated on that machine
instead, so the private half never travels and revoking it affects nothing else.
When a token is unavoidable it is fine-grained, read-only, limited to one
repository, and read from a root-only file — never from a command line, an
environment variable in shell history, or a message. **Any credential that has
been pasted into a chat, an issue or an email is compromised: revoke it and
issue a new one rather than assuming nobody noticed.**

**The session token is encrypted at rest** using `EncryptedSharedPreferences`
backed by the Android keystore. If the platform keystore is unavailable the app
degrades to a memory-only store and logs it — it never silently falls back to
plaintext.

**Credentials are never stored as memory.** Both the client (`MemoryPolicy`) and
the server (`/api/v1/memory`) refuse content that looks like a PIN, CVV, OTP,
password or card number (README §24, §26).

**Logs are redacted.** `Redactor` on the client and `logging.Redact` on the
server strip bearer tokens, JWTs, API keys, passwords, card numbers and one-time
codes. The server logs method, path, status and duration — never request bodies.

**The AI cannot reach Android directly.** Every action is a declared tool with a
schema, a permission requirement and a sensitivity level. The Tool Engine
validates arguments, checks capabilities and enforces confirmation before
anything executes (README §19, §20).

**Sensitive actions need an explicit yes.** Silence, ambiguity and unrelated
speech are all treated as "not confirmed" (README §23).

**The user can delete everything.** Memory, conversation history and the account
itself, with the server cascading the deletion (README §56).

## Out of scope for this release

Banking and payments are deliberately not implemented (README §24). When they
are, they will be a separate module under the rules in README §58.
