#!/usr/bin/env bash
#
# Give this server read-only access to the private JARVIS repository.
#
#   sudo bash deploy/setup-deploy-key.sh
#
# It creates an SSH key that never leaves the machine and prints the public half
# for you to paste into GitHub as a *deploy key*.
#
# Why a deploy key rather than a personal access token:
#
#   - it grants read access to this one repository, not to your account;
#   - a classic `repo` token grants write access to *every* repository you own,
#     so a server that only needs to pull code should never hold one;
#   - the private half is generated here and is never typed, pasted or sent
#     anywhere, so it cannot end up in a chat log, a shell history or a backup;
#   - removing it is one click on GitHub, and it affects nothing else.

set -euo pipefail

readonly KEY_PATH="${JARVIS_DEPLOY_KEY:-/root/.ssh/jarvis_deploy}"
readonly REPO_SLUG="${JARVIS_REPO_SLUG:-weudbiend/Jarvis}"

readonly BOLD=$'\033[1m' CYAN=$'\033[36m' GREEN=$'\033[32m' YELLOW=$'\033[33m' RESET=$'\033[0m'
step() { printf '\n%s==> %s%s\n' "$CYAN$BOLD" "$*" "$RESET"; }
ok()   { printf '%s    ✓ %s%s\n' "$GREEN" "$*" "$RESET"; }
warn() { printf '%s    ! %s%s\n' "$YELLOW" "$*" "$RESET"; }

[[ $EUID -eq 0 ]] || { echo "Run as root: sudo bash $0" >&2; exit 1; }

command -v ssh-keygen >/dev/null 2>&1 || {
	step "Installing openssh-client"
	apt-get update -qq && apt-get install -y -qq openssh-client >/dev/null
}

step "Creating the key"
install -d -m 700 /root/.ssh
if [[ -f "$KEY_PATH" ]]; then
	ok "a key already exists at $KEY_PATH — reusing it"
else
	ssh-keygen -t ed25519 -N "" -C "jarvis-deploy-$(hostname)" -f "$KEY_PATH" >/dev/null
	chmod 600 "$KEY_PATH"
	ok "created $KEY_PATH (private half stays on this machine)"
fi

step "Add this to GitHub"
cat <<INSTRUCTIONS

    1. Open  ${BOLD}https://github.com/$REPO_SLUG/settings/keys/new${RESET}
    2. Title:        ${BOLD}$(hostname) (JARVIS server)${RESET}
    3. Key:          paste the line below, whole, in one piece
    4. Allow write:  ${BOLD}leave unchecked${RESET} — the server only needs to read

INSTRUCTIONS

printf '%s' "$BOLD"
cat "$KEY_PATH.pub"
printf '%s\n' "$RESET"

read -r -p "    Press Enter once the key is saved on GitHub... " _ < /dev/tty || true

step "Configuring SSH"
touch /root/.ssh/config
chmod 600 /root/.ssh/config
if ! grep -q "Host github-jarvis" /root/.ssh/config 2>/dev/null; then
	cat >> /root/.ssh/config <<CONFIG

# Added by JARVIS setup-deploy-key.sh — this alias uses the deploy key only, so
# it never interferes with any other GitHub access on this machine.
Host github-jarvis
    HostName github.com
    User git
    IdentityFile $KEY_PATH
    IdentitiesOnly yes
CONFIG
	ok "added the github-jarvis alias to /root/.ssh/config"
else
	ok "the github-jarvis alias is already configured"
fi

step "Testing"
ssh-keyscan -t ed25519 github.com >> /root/.ssh/known_hosts 2>/dev/null
sort -u -o /root/.ssh/known_hosts /root/.ssh/known_hosts

# GitHub always exits 1 for `ssh -T`, even on success — the greeting is the test.
response="$(ssh -T -o StrictHostKeyChecking=accept-new github-jarvis 2>&1 || true)"
if [[ "$response" == *"successfully authenticated"* ]]; then
	ok "GitHub accepted the key"
	printf '\n%s%sReady.%s Install with:\n\n    sudo JARVIS_REPO_URL=github-jarvis:%s.git bash install.sh\n\n' \
		"$GREEN" "$BOLD" "$RESET" "$REPO_SLUG"
else
	warn "GitHub did not accept the key yet."
	warn "Response: $response"
	warn "Check that the key was saved at https://github.com/$REPO_SLUG/settings/keys"
fi
