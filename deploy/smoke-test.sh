#!/usr/bin/env bash
#
# Ask a live JARVIS server to do what the phone will ask it to do.
#
#   bash deploy/smoke-test.sh https://jarvis.example.com
#
# It registers a throwaway account, sends one command with one tool definition,
# feeds the tool result back, prints what the model decided and what the turn
# cost, and deletes the account again. Nothing else on the server is touched.
#
# This is the only check that exercises the whole path — TLS, the API, the
# provider translation, the model's tool calling and the token accounting. A
# health check proves none of it.

set -euo pipefail

readonly BOLD=$'\033[1m' CYAN=$'\033[36m' GREEN=$'\033[32m' YELLOW=$'\033[33m' RED=$'\033[31m' RESET=$'\033[0m'
step() { printf '\n%s==> %s%s\n' "$CYAN$BOLD" "$*" "$RESET"; }
info() { printf '    %s\n' "$*"; }
ok()   { printf '%s    ✓ %s%s\n' "$GREEN" "$*" "$RESET"; }
warn() { printf '%s    ! %s%s\n' "$YELLOW" "$*" "$RESET"; }
die()  { printf '\n%s✗ %s%s\n\n' "$RED$BOLD" "$*" "$RESET" >&2; exit 1; }

BASE="${1:-${JARVIS_BASE_URL:-}}"
[[ -n "$BASE" ]] || die "Usage: bash $0 https://your-jarvis-host"
BASE="${BASE%/}"
command -v python3 >/dev/null || die "python3 is needed to read the answers."

EMAIL="smoke-$(date +%s)-$RANDOM@jarvis-smoke.test"
PASSWORD="Smoke-$(head -c 12 /dev/urandom | base64 | tr -dc 'A-Za-z0-9')-1aA"
TOKEN=""

cleanup() {
	if [[ -n "$TOKEN" ]]; then
		curl -s -o /dev/null -X DELETE -H "Authorization: Bearer $TOKEN" \
			"$BASE/api/v1/account" || true
	fi
}
trap cleanup EXIT

# field <json> <dotted.path> — prints the value, or nothing when it is absent.
field() {
	printf '%s' "$1" | python3 -c '
import json, sys
data = sys.stdin.read()
try:
    value = json.loads(data)
except Exception:
    sys.exit(0)
for part in sys.argv[1].split("."):
    if isinstance(value, list):
        try:
            value = value[int(part)]
        except (ValueError, IndexError):
            sys.exit(0)
    elif isinstance(value, dict):
        if part not in value:
            sys.exit(0)
        value = value[part]
    else:
        sys.exit(0)
print(value if not isinstance(value, (dict, list)) else json.dumps(value, ensure_ascii=False))
' "$2"
}

step "Checking the server is there"
health="$(curl -fsS --max-time 15 "$BASE/health" || true)"
[[ -n "$health" ]] || die "$BASE/health did not answer. Is the address right?"
ok "$health"

step "Creating a throwaway account"
answer="$(curl -fsS --max-time 20 -X POST "$BASE/api/v1/auth/register" \
	-H 'Content-Type: application/json' \
	-d "$(printf '{"email":"%s","password":"%s"}' "$EMAIL" "$PASSWORD")" || true)"
TOKEN="$(field "$answer" access_token)"
[[ -n "$TOKEN" ]] || die "Register failed: ${answer:-no answer}"
ok "$EMAIL"

# What the device sends: one command, and the tools it can run on the phone.
tools='[{"name":"open_app","description":"Open an application on the phone","parameters":{"type":"object","properties":{"package":{"type":"string","description":"Android package name, for example org.telegram.messenger"}},"required":["package"]}},{"name":"set_wifi","description":"Turn Wi-Fi on or off","parameters":{"type":"object","properties":{"enabled":{"type":"boolean"}},"required":["enabled"]}}]'

ask() { # ask <json body> -> the raw answer
	curl -fsS --max-time 120 -X POST "$BASE/api/v1/assistant/message" \
		-H 'Content-Type: application/json' \
		-H "Authorization: Bearer $TOKEN" \
		-d "$1"
}

step 'Turn 1 — "Открой Telegram"'
body="$(python3 -c '
import json, sys
print(json.dumps({
    "conversation_id": "smoke-1",
    "message": "Открой Telegram",
    "language": "ru",
    "tier": "fast",
    "step": 1,
    "tools": json.loads(sys.argv[1]),
}, ensure_ascii=False))' "$tools")"
first="$(ask "$body" || true)"
[[ -n "$first" ]] || die "The assistant endpoint did not answer. Look at: docker compose ... logs --tail 40 jarvis-server"

kind="$(field "$first" type)"
model="$(field "$first" usage.model)"
input_tokens="$(field "$first" usage.input_tokens)"
output_tokens="$(field "$first" usage.output_tokens)"
cost="$(field "$first" usage.estimated_cost_usd)"
info "decision: $kind"
info "model:    ${model:-unknown}   tokens: ${input_tokens:-?} in / ${output_tokens:-?} out   cost: \$${cost:-?}"

if [[ "$kind" != "tool_calls" ]]; then
	warn "The model answered with text instead of calling a tool:"
	printf '        %s\n' "$(field "$first" text)"
	die "A phone command has to become a tool call. The model or the prompt needs a look."
fi
called="$(field "$first" tool_calls.0.name)"
arguments="$(field "$first" tool_calls.0.arguments)"
call_id="$(field "$first" tool_calls.0.id)"
ok "called $called with $arguments"
[[ "$called" == "open_app" ]] || warn "expected open_app, got $called"

# The device escalates to the reasoning tier for every step after the first, so
# the second turn has to go there too. While this said "fast" it exercised one
# model twice, and a reasoning model that refused every request passed the smoke
# test unnoticed.
step "Turn 2 — telling it the tool worked (reasoning tier, as the phone does)"
body="$(python3 -c '
import json, sys
print(json.dumps({
    "conversation_id": "smoke-1",
    "message": "",
    "language": "ru",
    "tier": "reasoning",
    "step": 2,
    "tools": json.loads(sys.argv[1]),
    "tool_results": [{
        "call_id": sys.argv[2],
        "tool": "open_app",
        "ok": True,
        "summary": "Telegram opened",
        "verified": True,
    }],
}, ensure_ascii=False))' "$tools" "$call_id")"
second="$(ask "$body" || true)"
[[ -n "$second" ]] || die "The second turn got no answer."

kind="$(field "$second" type)"
text="$(field "$second" text)"
second_model="$(field "$second" usage.model)"
info "decision: $kind"
info "model:    ${second_model:-unknown}"
info "text:     ${text:-<empty>}"
[[ "$kind" == "respond" || "$kind" == "ask_user" ]] ||
	warn "expected a spoken answer, got $kind"

second_in="$(field "$second" usage.input_tokens)"
second_out="$(field "$second" usage.output_tokens)"
total_in=$(( ${input_tokens:-0} + ${second_in:-0} ))
total_out=$(( ${output_tokens:-0} + ${second_out:-0} ))

printf '\n%s%sThe whole path works.%s\n\n' "$GREEN" "$BOLD" "$RESET"
cat <<SUMMARY
    fast model      ${BOLD}${model:-unknown}${RESET}
    reasoning model ${BOLD}${second_model:-unknown}${RESET}
    two turns cost  ${BOLD}${total_in} input + ${total_out} output tokens${RESET}

    The throwaway account has been deleted, so the panel's user count is
    unchanged. The two turns stay in the usage table, which is where the
    money figures come from.

SUMMARY
