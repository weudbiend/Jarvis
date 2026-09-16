# JARVIS backend

Go service that sits between the JARVIS APK and the AI provider
(see the project README, sections 4, 30–34).

It exists so that:

* the AI provider key never ships inside the APK;
* accounts, quotas, rate limits and usage accounting are server-side, where the
  client cannot influence them;
* model routing (cheap / reasoning / vision) is a server decision.

## Running locally

```bash
cp .env.example .env          # fill in JARVIS_JWT_SECRET and, optionally, the AI key
set -a && source .env && set +a
docker compose up postgres redis -d
make run
```

The schema is applied on boot (`internal/store/schema.sql`) and every statement
is idempotent.

## API

All endpoints are versioned under `/api/v1` (README §31).

| Method | Path | Auth | Purpose |
| --- | --- | --- | --- |
| GET | `/health` | – | Liveness plus a database ping |
| GET | `/api/v1/config` | – | Minimum supported client, feature flags |
| POST | `/api/v1/auth/register` | – | Create an account |
| POST | `/api/v1/auth/login` | – | Start a session |
| POST | `/api/v1/auth/logout` | token | Ends the client session |
| GET | `/api/v1/me` | token | Account status |
| DELETE | `/api/v1/account` | token | Delete the account and all its data |
| POST | `/api/v1/assistant/message` | token | One reasoning turn; returns a reply or tool calls |
| POST | `/api/v1/assistant/vision` | token | Describe a screenshot (README §18) |
| POST | `/api/v1/assistant/search` | token | Web search tool (README §25) |
| GET/POST | `/api/v1/memory` | token | Read or add long-term memory |
| DELETE | `/api/v1/memory/{id}` | token | Forget one entry |
| GET | `/api/v1/usage` | token | Tokens, cost estimate and remaining quota |

### The assistant turn

The device sends the tools it currently has (name, description, JSON schema),
a compact screen summary, memory and short conversation context. The server
picks the model for the requested tier, calls the provider, and answers with
one of:

```json
{"type": "respond",    "text": "Telegram is open."}
{"type": "tool_calls", "tool_calls": [{"id": "1", "name": "open_app", "arguments": {"app_name": "Telegram"}}]}
{"type": "ask_user",   "text": "Which Aziz — Karimov or Tursunov?"}
{"type": "failed",     "text": "I couldn't reach the calendar."}
```

The server never executes anything on the device: it only decides. Validation,
permissions, confirmation and execution all happen on the phone.

## What this service will not do

* Store PINs, OTPs, card numbers or banking credentials — `/api/v1/memory`
  refuses them outright (README §24, §26).
* Log request bodies. Only method, path, status and duration are logged
  (README §40).
* Trust client-reported usage. Tokens and cost are recorded from the provider's
  own response (README §33).

## Tests

```bash
make test
```
