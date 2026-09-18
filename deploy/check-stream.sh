#!/usr/bin/env bash
#
# Ask the streaming endpoint one question and print exactly what comes back.
#
#   bash deploy/check-stream.sh https://jarvis.example.com
#
# This is the endpoint the phone uses for every message, so when the app says
# "server error 500" this is the way to see the server's own words instead of
# the app's summary of them. It registers a throwaway account, sends "привет",
# prints the HTTP status and the raw event stream, and deletes the account.

set -euo pipefail

readonly BOLD=$'\033[1m' CYAN=$'\033[36m' GREEN=$'\033[32m' RED=$'\033[31m' RESET=$'\033[0m'
step() { printf '\n%s==> %s%s\n' "$CYAN$BOLD" "$*" "$RESET"; }
ok()   { printf '%s    ✓ %s%s\n' "$GREEN" "$*" "$RESET"; }
die()  { printf '\n%s✗ %s%s\n\n' "$RED$BOLD" "$*" "$RESET" >&2; exit 1; }

BASE="${1:-${JARVIS_BASE_URL:-}}"
[[ -n "$BASE" ]] || die "Usage: bash $0 https://your-jarvis-host"
BASE="${BASE%/}"

EMAIL="stream-$(date +%s)-$RANDOM@jarvis-smoke.test"
PASSWORD="Stream-$(head -c 12 /dev/urandom | base64 | tr -dc 'A-Za-z0-9')-1aA"
TOKEN=""

cleanup() {
	[[ -z "$TOKEN" ]] || curl -s -o /dev/null -X DELETE \
		-H "Authorization: Bearer $TOKEN" "$BASE/api/v1/account" || true
}
trap cleanup EXIT

step "Which code is running"
if [[ -d /opt/jarvis/.git ]]; then
	printf '    branch %s at %s\n' \
		"$(git -C /opt/jarvis rev-parse --abbrev-ref HEAD)" \
		"$(git -C /opt/jarvis log -1 --format='%h  %s')"
fi

step "Signing in"
answer="$(curl -fsS --max-time 20 -X POST "$BASE/api/v1/auth/register" \
	-H 'Content-Type: application/json' \
	-d "$(printf '{"email":"%s","password":"%s"}' "$EMAIL" "$PASSWORD")" || true)"
TOKEN="$(printf '%s' "$answer" | sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p')"
[[ -n "$TOKEN" ]] || die "Register failed: ${answer:-no answer}"
ok "throwaway account created"

step 'Sending "привет" to the endpoint the phone uses'
status="$(curl -s -o /tmp/jarvis-stream.out -w '%{http_code}' --max-time 90 \
	-X POST "$BASE/api/v1/assistant/message/stream" \
	-H 'Content-Type: application/json' \
	-H 'Accept: text/event-stream' \
	-H "Authorization: Bearer $TOKEN" \
	-d '{"conversation_id":"check","message":"привет","language":"ru","tier":"fast","step":1,"tools":[]}')"

printf '    HTTP %s\n\n' "$status"
sed 's/^/    /' /tmp/jarvis-stream.out
rm -f /tmp/jarvis-stream.out
printf '\n'

case "$status" in
200) ok "the endpoint answered; the events above are what the phone receives" ;;
500) die "Still 500. The server is running code without the streaming fix — check the branch printed above." ;;
502) die "The model is unreachable: the AI key is missing or refused. Set it with deploy/set-ai-key.sh." ;;
401) die "The token was refused — this check itself is wrong, not the server." ;;
*)   die "Unexpected status $status." ;;
esac
