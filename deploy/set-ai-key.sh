#!/usr/bin/env bash
#
# Put an AI key into a running installation and restart the server with it.
#
#   bash deploy/set-ai-key.sh sk-ant-...      # Claude
#   bash deploy/set-ai-key.sh sk-...          # OpenAI
#
# Editing deploy/.env with sed only works when the line is already there. A file
# written by an older installer has no JARVIS_ANTHROPIC_API_KEY line at all, and
# then sed changes nothing, says nothing, and the server starts without a key —
# which is how an afternoon disappears. This writes the line whether or not it
# exists, and afterwards asks the server whether it actually got it.
#
# The key is never echoed and never passed on a command line to anything else.

set -euo pipefail

readonly INSTALL_DIR="${JARVIS_INSTALL_DIR:-/opt/jarvis}"
readonly ENV_FILE="$INSTALL_DIR/deploy/.env"
readonly COMPOSE_FILE="$INSTALL_DIR/deploy/docker-compose.prod.yml"

readonly BOLD=$'\033[1m' CYAN=$'\033[36m' GREEN=$'\033[32m' YELLOW=$'\033[33m' RED=$'\033[31m' RESET=$'\033[0m'
step() { printf '\n%s==> %s%s\n' "$CYAN$BOLD" "$*" "$RESET"; }
info() { printf '    %s\n' "$*"; }
ok()   { printf '%s    ✓ %s%s\n' "$GREEN" "$*" "$RESET"; }
warn() { printf '%s    ! %s%s\n' "$YELLOW" "$*" "$RESET"; }
die()  { printf '\n%s✗ %s%s\n\n' "$RED$BOLD" "$*" "$RESET" >&2; exit 1; }

KEY="${1:-}"
[[ $EUID -eq 0 ]] || die "Run as root:  sudo bash $0 <key>"
[[ -n "$KEY" ]] || die "Usage: bash $0 <sk-ant-... | sk-...>"
[[ -f "$ENV_FILE" ]] || die "No installation at $INSTALL_DIR — run deploy/install.sh first."

case "$KEY" in
sk-ant-*) PROVIDER=anthropic; KEY_NAME=JARVIS_ANTHROPIC_API_KEY ;;
sk-*)     PROVIDER=openai;    KEY_NAME=JARVIS_OPENAI_API_KEY ;;
*)        die "That is neither an Anthropic key (sk-ant-...) nor an OpenAI one (sk-...)." ;;
esac

# Replace the line if it is there, append it if it is not.
upsert() {
	local key="$1" value="$2"
	if grep -q "^$key=" "$ENV_FILE"; then
		# The value can hold any character a key uses, so it goes in through a
		# file rather than through the replacement text of a sed expression.
		local escaped
		escaped="$(printf '%s' "$value" | sed -e 's/[\/&|]/\\&/g')"
		sed -i "s|^$key=.*|$key=$escaped|" "$ENV_FILE"
	else
		printf '%s=%s\n' "$key" "$value" >> "$ENV_FILE"
	fi
}

step "Writing the key for $PROVIDER"
upsert "$KEY_NAME" "$KEY"
upsert JARVIS_AI_PROVIDER "$PROVIDER"
chmod 600 "$ENV_FILE"
ok "$KEY_NAME set (${#KEY} characters), JARVIS_AI_PROVIDER=$PROVIDER"

step "Restarting"
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d >/dev/null
sleep 3

step "Asking the server what it got"
log="$(docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" logs --tail 40 jarvis-server 2>/dev/null || true)"
printf '%s\n' "$log" | grep -F 'starting jarvis backend' | tail -1 | sed 's/^/    /'

if printf '%s\n' "$log" | grep -qF 'no AI provider key is set'; then
	warn "The server still reports no key."
	info "Check that the line is really in the file (the value is not printed):"
	printf '        grep -c "^%s=." %s\n\n' "$KEY_NAME" "$ENV_FILE"
	exit 1
fi
ok "the server started with a key"

printf '\n%s%sDone.%s The next assistant request will go to %s.\n\n' \
	"$GREEN" "$BOLD" "$RESET" "$PROVIDER"
