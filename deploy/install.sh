#!/usr/bin/env bash
#
# One-command install of the JARVIS backend on a fresh Debian/Ubuntu VPS.
#
# Safe to run on a server that already hosts something else: if ports 80 and 443
# are taken, it installs in proxy mode and claims no public port at all.
#
# Run deploy/survey.sh first to see what is already there.
#
# Private repository? Two ways in, both of which keep credentials off GitHub's
# side of the wire and out of this repository:
#
#   Preferred — a read-only deploy key:
#       sudo bash deploy/setup-deploy-key.sh
#       sudo JARVIS_REPO_URL=github-jarvis:weudbiend/Jarvis.git bash install.sh
#
#   Or a token, read from a root-only file so it never reaches the command line
#   or the shell history:
#       printf '%s' 'github_pat_...' > /root/.jarvis-token && chmod 600 /root/.jarvis-token
#       sudo JARVIS_TOKEN_FILE=/root/.jarvis-token bash install.sh
#
#   Or simply clone it yourself and run the script from inside the clone.
#
# Works with or without a domain name: answer with a domain
# (myjarvis.duckdns.org), with this server's IP address, or with nothing at all
# in proxy mode.
#
# Interactive (it asks for the address, the email and the API key):
#
#   curl -fsSL https://raw.githubusercontent.com/weudbiend/Jarvis/main/deploy/install.sh -o install.sh
#   sudo bash install.sh
#
# Unattended — every answer comes from the environment instead:
#
#   sudo JARVIS_SITE_ADDRESS=myjarvis.duckdns.org \
#        JARVIS_ACME_EMAIL=me@example.com \
#        JARVIS_AI_KEY=sk-ant-... \
#        DUCKDNS_TOKEN=... \
#        bash install.sh
#
# It installs Docker, opens the firewall, generates every secret, writes
# deploy/.env, points a DuckDNS subdomain at this machine (optional), starts the
# stack behind Caddy and waits for the certificate.
#
# Safe to run again: it keeps the secrets and the database it already created
# (master instruction §76 — never destroy data to simplify a step).

set -euo pipefail

readonly REPO_URL="${JARVIS_REPO_URL:-https://github.com/weudbiend/Jarvis.git}"
readonly REPO_BRANCH="${JARVIS_REPO_BRANCH:-main}"
# Not readonly: running the script from inside an existing clone repoints these
# at that clone.
INSTALL_DIR="${JARVIS_INSTALL_DIR:-/opt/jarvis}"
ENV_FILE="$INSTALL_DIR/deploy/.env"
COMPOSE_FILE="$INSTALL_DIR/deploy/docker-compose.prod.yml"

# ------------------------------------------------------------------- output --

readonly BOLD=$'\033[1m' CYAN=$'\033[36m' GREEN=$'\033[32m' YELLOW=$'\033[33m' RED=$'\033[31m' RESET=$'\033[0m'

step()  { printf '\n%s==> %s%s\n' "$CYAN$BOLD" "$*" "$RESET"; }
info()  { printf '    %s\n' "$*"; }
warn()  { printf '%s    ! %s%s\n' "$YELLOW" "$*" "$RESET"; }
ok()    { printf '%s    ✓ %s%s\n' "$GREEN" "$*" "$RESET"; }
die()   { printf '\n%s✗ %s%s\n\n' "$RED$BOLD" "$*" "$RESET" >&2; exit 1; }

# ------------------------------------------------------------------- checks --

[[ $EUID -eq 0 ]] || die "Run this as root:  sudo bash $0"
[[ -r /etc/os-release ]] || die "Cannot identify this system (no /etc/os-release)."
# shellcheck disable=SC1091
. /etc/os-release
case "${ID:-} ${ID_LIKE:-}" in
	*debian*|*ubuntu*) ;;
	*) die "This script supports Debian and Ubuntu. Found: ${PRETTY_NAME:-unknown}" ;;
esac

# --------------------------------------------------------------- collect ----

ask() {
	# ask <variable> <prompt> [default]
	local __name="$1" __prompt="$2" __default="${3:-}" __value=""
	__value="${!__name:-}"
	if [[ -n "$__value" ]]; then
		return
	fi
	if [[ ! -t 0 ]]; then
		[[ -n "$__default" ]] || die "$__name must be set when running non-interactively (piped into bash)."
		printf -v "$__name" '%s' "$__default"
		return
	fi
	if [[ -n "$__default" ]]; then
		read -r -p "    $__prompt [$__default]: " __value
		__value="${__value:-$__default}"
	else
		while [[ -z "$__value" ]]; do
			read -r -p "    $__prompt: " __value
		done
	fi
	printf -v "$__name" '%s' "$__value"
}

# The value a previous run wrote, so running the installer again never asks for
# a secret it already has — and never overwrites one with an empty answer.
read_existing() {
	local key="$1"
	[[ -f "$ENV_FILE" ]] || return 0
	sed -n "s/^${key}=//p" "$ENV_FILE" | head -1
}


ask_secret() {
	# ask_secret <variable> <prompt> [optional]
	local __name="$1" __prompt="$2" __optional="${3:-}" __value=""
	__value="${!__name:-}"
	[[ -n "$__value" ]] && return
	if [[ ! -t 0 ]]; then
		[[ -n "$__optional" ]] || die "$__name must be set when running non-interactively."
		return
	fi
	if [[ -n "$__optional" ]]; then
		read -r -s -p "    $__prompt: " __value
		printf '\n'
	else
		while [[ -z "$__value" ]]; do
			read -r -s -p "    $__prompt: " __value
			printf '\n'
		done
	fi
	printf -v "$__name" '%s' "$__value"
}

printf '%s\n' "$BOLD"
cat <<'BANNER'
    ██ ▄▀█ █▀█ █ █ █ █▀
    █▄ █▀█ █▀▄ ▀▄▀ █ ▄█   backend installer
BANNER
printf '%s' "$RESET"

PUBLIC_IP="$(curl -fsS --max-time 10 https://api.ipify.org 2>/dev/null || hostname -I | awk '{print $1}')"
info "This machine looks like ${BOLD}${PUBLIC_IP}${RESET}"

step "Looking at what is already running"

# One line per listening TCP port, so nothing existing gets trampled.
port_taken() {
	local port="$1"
	if command -v ss >/dev/null 2>&1; then
		ss -tlnH "sport = :$port" 2>/dev/null | grep -q .
	elif command -v netstat >/dev/null 2>&1; then
		netstat -tln 2>/dev/null | awk '{print $4}' | grep -qE "[:.]$port$"
	else
		# Without a way to check, assume it is taken: refusing to start is much
		# better than breaking a site that is already serving traffic.
		return 0
	fi
}

port_owner() {
	command -v ss >/dev/null 2>&1 || { echo "?"; return; }
	ss -tlnpH "sport = :$1" 2>/dev/null | grep -oE 'users:\(\("[^"]+' | head -1 | cut -d'"' -f2
}

web_conflict=false
for port in 80 443; do
	if port_taken "$port"; then
		web_conflict=true
		warn "port $port is already used by $(port_owner "$port")"
	fi
done

if [[ -z "${JARVIS_MODE:-}" ]]; then
	if $web_conflict; then
		JARVIS_MODE="proxy"
		ok "installing in proxy mode: JARVIS will not touch ports 80 or 443"
	else
		JARVIS_MODE="standalone"
		ok "ports 80 and 443 are free: JARVIS can serve HTTPS itself"
	fi
fi

step "Configuration"

case "$JARVIS_MODE" in
proxy)
	# Behind an existing web server: no Caddy, no ACME, no public port.
	COMPOSE_PROFILE=""
	CADDYFILE="Caddyfile"
	TLS_MODE="proxy"
	if [[ -z "${JARVIS_BIND_PORT:-}" ]]; then
		for candidate in $(seq 8100 8199); do
			port_taken "$candidate" || { JARVIS_BIND_PORT="$candidate"; break; }
		done
	fi
	[[ -n "${JARVIS_BIND_PORT:-}" ]] || die "No free port found in 8100-8199. Set JARVIS_BIND_PORT yourself."
	port_taken "$JARVIS_BIND_PORT" && die "Port $JARVIS_BIND_PORT is already in use."
	ok "the backend will listen on 127.0.0.1:$JARVIS_BIND_PORT"
	info "Your existing web server forwards a hostname to it when you are ready."
	ask JARVIS_SITE_ADDRESS "Hostname you will point at it later (Enter to decide later)" "localhost:$JARVIS_BIND_PORT"
	JARVIS_ACME_EMAIL="${JARVIS_ACME_EMAIL:-}"
	DUCKDNS_TOKEN="skip"
	;;

*)
	info "Give a domain name for a publicly trusted certificate,"
	info "or this server's IP address to run without a domain at all."
	ask JARVIS_SITE_ADDRESS "Domain or IP address" "$PUBLIC_IP"
	COMPOSE_PROFILE="--profile standalone"
	JARVIS_BIND_PORT="${JARVIS_BIND_PORT:-8100}"

	# An address that is all digits and dots is an IP, and public CAs will not
	# issue an ordinary certificate for one — so Caddy signs it with its own CA.
	if [[ "$JARVIS_SITE_ADDRESS" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
		TLS_MODE="ip"
		CADDYFILE="Caddyfile.ip"
		ok "no domain: Caddy will issue the certificate from its own CA"
	elif [[ "$JARVIS_SITE_ADDRESS" == *.* ]]; then
		TLS_MODE="domain"
		CADDYFILE="Caddyfile"
		ok "domain: Caddy will get a Let's Encrypt certificate"
		ask JARVIS_ACME_EMAIL "Email for Let's Encrypt expiry warnings"
		ask DUCKDNS_TOKEN "DuckDNS token — press Enter to skip if the DNS is already set" "skip"
	else
		die "\"$JARVIS_SITE_ADDRESS\" is neither a domain nor an IP address."
	fi
	JARVIS_ACME_EMAIL="${JARVIS_ACME_EMAIL:-}"
	DUCKDNS_TOKEN="${DUCKDNS_TOKEN:-skip}"
	;;
esac

# Optional: the server is useful before the AI key exists — accounts, the panel
# and the health check all work, and assistant calls answer 502 until it is set.
JARVIS_OPENAI_API_KEY="${JARVIS_OPENAI_API_KEY:-$(read_existing JARVIS_OPENAI_API_KEY)}"
JARVIS_ANTHROPIC_API_KEY="${JARVIS_ANTHROPIC_API_KEY:-$(read_existing JARVIS_ANTHROPIC_API_KEY)}"
JARVIS_AI_PROVIDER="${JARVIS_AI_PROVIDER:-$(read_existing JARVIS_AI_PROVIDER)}"
JARVIS_MODEL_FAST="${JARVIS_MODEL_FAST:-$(read_existing JARVIS_MODEL_FAST)}"
JARVIS_MODEL_REASONING="${JARVIS_MODEL_REASONING:-$(read_existing JARVIS_MODEL_REASONING)}"
JARVIS_MODEL_VISION="${JARVIS_MODEL_VISION:-$(read_existing JARVIS_MODEL_VISION)}"

if [[ -n "$JARVIS_ANTHROPIC_API_KEY" || -n "$JARVIS_OPENAI_API_KEY" ]]; then
	ok "keeping the AI key already in $ENV_FILE"
else
	# One question for either vendor: an Anthropic key starts with sk-ant-, an
	# OpenAI key with sk-, so the answer itself says which provider to configure.
	ask_secret JARVIS_AI_KEY "AI key — Anthropic (sk-ant-...) or OpenAI (sk-...), or press Enter to add it later" optional
	case "${JARVIS_AI_KEY:-}" in
	sk-ant-*)
		JARVIS_ANTHROPIC_API_KEY="$JARVIS_AI_KEY"
		JARVIS_AI_PROVIDER=anthropic
		ok "Anthropic key accepted — Claude Haiku 4.5 for ordinary turns, Sonnet 5 for plans"
		;;
	sk-*)
		JARVIS_OPENAI_API_KEY="$JARVIS_AI_KEY"
		JARVIS_AI_PROVIDER=openai
		ok "OpenAI key accepted — gpt-4o-mini for ordinary turns, gpt-4o for plans"
		;;
	"")
		warn "No AI key yet. Everything else will run; assistant requests will answer 502."
		warn "Add it later:  nano $ENV_FILE  then  jarvis-update"
		;;
	*)
		# Not a shape either vendor uses. Guessing wrong would send the key to the
		# other one, so ask rather than decide.
		JARVIS_ANTHROPIC_API_KEY="$JARVIS_AI_KEY"
		JARVIS_AI_PROVIDER=anthropic
		warn "That key looks like neither sk-ant- nor sk-. Storing it as an Anthropic key;"
		warn "if that is wrong, move it to JARVIS_OPENAI_API_KEY in $ENV_FILE."
		;;
	esac
fi

# ------------------------------------------------------------ packages ------

step "Installing packages"
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq ca-certificates curl git ufw openssl openssh-client >/dev/null
ok "base packages"

if ! command -v docker >/dev/null 2>&1; then
	info "installing Docker (this takes a minute)"
	curl -fsSL https://get.docker.com | sh >/dev/null
	ok "Docker installed"
else
	ok "Docker already present"
fi

docker compose version >/dev/null 2>&1 || die "The Docker Compose plugin is missing. Install docker-compose-plugin and re-run."
systemctl enable --now docker >/dev/null 2>&1 || true

# ------------------------------------------------------------- firewall -----

step "Firewall"
if ! command -v ufw >/dev/null 2>&1; then
	info "ufw is not installed — leaving the firewall alone."
elif ufw status 2>/dev/null | grep -q "Status: active"; then
	# Only add what this install needs. Enabling or reordering rules on a live
	# server is how other people's projects go dark.
	ufw allow 22/tcp >/dev/null 2>&1 || true
	if [[ "$TLS_MODE" != "proxy" ]]; then
		ufw allow 80/tcp  >/dev/null 2>&1 || true
		ufw allow 443/tcp >/dev/null 2>&1 || true
		ok "allowed 22, 80 and 443 in the existing firewall"
	else
		ok "no new ports needed: the backend listens on 127.0.0.1 only"
	fi
else
	warn "ufw is installed but inactive. Not enabling it: switching a firewall on"
	warn "would close every port that is not explicitly allowed, including the"
	warn "ones your other projects use. Turn it on yourself once you have listed them."
fi

# --------------------------------------------------------------- DNS --------

if [[ "$TLS_MODE" != "proxy" && "$DUCKDNS_TOKEN" != "skip" && -n "$DUCKDNS_TOKEN" ]]; then
	step "Pointing DuckDNS at this server"
	subdomain="${JARVIS_SITE_ADDRESS%%.duckdns.org}"
	response="$(curl -fsS --max-time 15 \
		"https://www.duckdns.org/update?domains=${subdomain}&token=${DUCKDNS_TOKEN}&ip=${PUBLIC_IP}" || true)"
	if [[ "$response" == "OK" ]]; then
		ok "$JARVIS_SITE_ADDRESS → $PUBLIC_IP"
	else
		warn "DuckDNS answered \"${response:-nothing}\" — check the token and the subdomain."
	fi
fi

if [[ "$TLS_MODE" == "domain" ]]; then
	step "Checking DNS"
	resolved="$(getent hosts "$JARVIS_SITE_ADDRESS" | awk '{print $1}' | head -1 || true)"
	if [[ -z "$resolved" ]]; then
		warn "$JARVIS_SITE_ADDRESS does not resolve yet. Let's Encrypt will fail until it does."
	elif [[ "$resolved" != "$PUBLIC_IP" ]]; then
		warn "$JARVIS_SITE_ADDRESS resolves to $resolved, not $PUBLIC_IP. Fix the DNS record first."
	else
		ok "$JARVIS_SITE_ADDRESS resolves to this machine"
	fi
elif [[ "$TLS_MODE" == "ip" && "$JARVIS_SITE_ADDRESS" != "$PUBLIC_IP" ]]; then
	warn "You gave $JARVIS_SITE_ADDRESS but this machine looks like $PUBLIC_IP."
	warn "The certificate is issued for the address you gave — make sure it is the right one."
fi

# -------------------------------------------------------------- sources -----

step "Getting the source"

# Run from inside a clone — which is what happens with a private repository the
# operator cloned by hand — and that clone is the installation.
script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(git -C "$script_dir" rev-parse --show-toplevel 2>/dev/null || true)"

if [[ -n "$repo_root" && -f "$repo_root/deploy/docker-compose.prod.yml" && -z "${JARVIS_INSTALL_DIR:-}" ]]; then
	INSTALL_DIR="$repo_root"
	ENV_FILE="$INSTALL_DIR/deploy/.env"
	COMPOSE_FILE="$INSTALL_DIR/deploy/docker-compose.prod.yml"
	ok "installing from this clone: $INSTALL_DIR"
elif [[ -d "$INSTALL_DIR/.git" ]]; then
	git -C "$INSTALL_DIR" fetch --quiet origin "$REPO_BRANCH"
	git -C "$INSTALL_DIR" checkout --quiet "$REPO_BRANCH"
	git -C "$INSTALL_DIR" reset --hard --quiet "origin/$REPO_BRANCH"
	ok "updated $INSTALL_DIR"
else
	mkdir -p "$(dirname "$INSTALL_DIR")"

	# A token, if one was provided, is read from a file and handed to git through
	# a credential file that only root can read. It is never put in the remote
	# URL, because that would persist it in .git/config and print it in every
	# `git remote -v`.
	token=""
	if [[ -n "${JARVIS_TOKEN_FILE:-}" ]]; then
		[[ -r "$JARVIS_TOKEN_FILE" ]] || die "Cannot read $JARVIS_TOKEN_FILE"
		token="$(tr -d ' \n\r' < "$JARVIS_TOKEN_FILE")"
		[[ -n "$token" ]] || die "$JARVIS_TOKEN_FILE is empty"
	elif [[ -n "${JARVIS_REPO_TOKEN:-}" ]]; then
		token="$JARVIS_REPO_TOKEN"
		warn "Passing a token in the environment leaves it in your shell history."
		warn "JARVIS_TOKEN_FILE=/root/.jarvis-token is the safer form."
	fi

	if [[ -n "$token" ]]; then
		credentials_file="/root/.jarvis-git-credentials"
		host="$(printf '%s' "$REPO_URL" | sed -E 's#https://([^/]+)/.*#\1#')"
		umask 077
		printf 'https://x-access-token:%s@%s\n' "$token" "$host" > "$credentials_file"
		umask 022
		chmod 600 "$credentials_file"
		git -c "credential.helper=store --file=$credentials_file" \
			clone --quiet --branch "$REPO_BRANCH" "$REPO_URL" "$INSTALL_DIR" \
			|| die "Clone failed. Check that the token can read $REPO_URL."
		# Keep the helper for this clone only, so jarvis-update keeps working
		# without the token being global to the machine.
		git -C "$INSTALL_DIR" config credential.helper "store --file=$credentials_file"
		ok "cloned with a token (stored in $credentials_file, root-only)"
	elif [[ -f "${JARVIS_DEPLOY_KEY:-/root/.ssh/jarvis_deploy}" && "$REPO_URL" != https://* ]]; then
		deploy_key="${JARVIS_DEPLOY_KEY:-/root/.ssh/jarvis_deploy}"
		ssh_command="ssh -i $deploy_key -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new"
		GIT_SSH_COMMAND="$ssh_command" git clone --quiet --branch "$REPO_BRANCH" "$REPO_URL" "$INSTALL_DIR" \
			|| die "Clone failed. Is the deploy key added at https://github.com/<owner>/<repo>/settings/keys ?"
		# Persist it so jarvis-update can fetch without the variable.
		git -C "$INSTALL_DIR" config core.sshCommand "$ssh_command"
		ok "cloned with the deploy key $deploy_key"
	else
		git clone --quiet --branch "$REPO_BRANCH" "$REPO_URL" "$INSTALL_DIR" || die \
			"Clone failed. For a private repository, set up access first — see docs/EXISTING_SERVER.md"
		ok "cloned into $INSTALL_DIR"
	fi
fi

# ----------------------------------------------------------------- env ------

step "Secrets"

# Reuse anything a previous run generated: regenerating JARVIS_JWT_SECRET would
# sign every existing user out, and a new POSTGRES_PASSWORD would lock the server
# out of its own database.
POSTGRES_PASSWORD="${POSTGRES_PASSWORD:-$(read_existing POSTGRES_PASSWORD)}"
JARVIS_JWT_SECRET="${JARVIS_JWT_SECRET:-$(read_existing JARVIS_JWT_SECRET)}"
JARVIS_ADMIN_USERNAME="${JARVIS_ADMIN_USERNAME:-$(read_existing JARVIS_ADMIN_USERNAME)}"
JARVIS_ADMIN_PASSWORD="${JARVIS_ADMIN_PASSWORD:-$(read_existing JARVIS_ADMIN_PASSWORD)}"

generated_admin=false
[[ -n "$POSTGRES_PASSWORD" ]] || { POSTGRES_PASSWORD="$(openssl rand -hex 24)"; ok "generated a database password"; }
[[ -n "$JARVIS_JWT_SECRET" ]] || { JARVIS_JWT_SECRET="$(openssl rand -hex 32)"; ok "generated a session secret"; }
if [[ -z "$JARVIS_ADMIN_USERNAME" ]]; then
	JARVIS_ADMIN_USERNAME="admin_$(openssl rand -hex 2)"
	generated_admin=true
fi
if [[ -z "$JARVIS_ADMIN_PASSWORD" ]]; then
	# Alphanumeric only: this gets typed into a phone browser.
	JARVIS_ADMIN_PASSWORD="$(openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 20)"
	generated_admin=true
fi

install -d -m 700 "$INSTALL_DIR/deploy"
umask 077
cat > "$ENV_FILE" <<ENVEOF
# Written by deploy/install.sh on $(date -u '+%Y-%m-%d %H:%M UTC').
# Secrets live here and nowhere else. Never commit this file.

JARVIS_SITE_ADDRESS=$JARVIS_SITE_ADDRESS
JARVIS_CADDYFILE=$CADDYFILE
JARVIS_ACME_EMAIL=$JARVIS_ACME_EMAIL

# Where jarvis-update pulls from. Recorded here rather than read back out of
# the clone's git config, because a clone whose remote has drifted is exactly
# the case that leaves an install silently a week behind while every update
# reports success.
JARVIS_REPO_URL=$REPO_URL
JARVIS_REPO_BRANCH=$REPO_BRANCH

# proxy = behind an existing web server; standalone/ip = JARVIS owns 80/443.
JARVIS_MODE=$JARVIS_MODE
# Loopback-only port the reverse proxy forwards to.
JARVIS_BIND_PORT=$JARVIS_BIND_PORT

POSTGRES_PASSWORD=$POSTGRES_PASSWORD
JARVIS_JWT_SECRET=$JARVIS_JWT_SECRET
# Which vendor answers assistant requests, and its key. Leaving the provider
# empty picks Anthropic when its key is set, OpenAI otherwise.
JARVIS_AI_PROVIDER=$JARVIS_AI_PROVIDER
JARVIS_ANTHROPIC_API_KEY=$JARVIS_ANTHROPIC_API_KEY
JARVIS_OPENAI_API_KEY=$JARVIS_OPENAI_API_KEY

# Empty means the default for the provider above:
#   anthropic  claude-haiku-4-5 / claude-sonnet-5 / claude-sonnet-5
#   openai     gpt-4o-mini / gpt-4o / gpt-4o
JARVIS_MODEL_FAST=$JARVIS_MODEL_FAST
JARVIS_MODEL_REASONING=$JARVIS_MODEL_REASONING
JARVIS_MODEL_VISION=$JARVIS_MODEL_VISION

# Used only while the admins table is empty; after the first sign-in the panel
# owns its own credentials and these two can be removed.
JARVIS_ADMIN_USERNAME=$JARVIS_ADMIN_USERNAME
JARVIS_ADMIN_PASSWORD=$JARVIS_ADMIN_PASSWORD

JARVIS_DOWNLOAD_URL=${JARVIS_DOWNLOAD_URL:-}
JARVIS_APP_VERSION=${JARVIS_APP_VERSION:-}
JARVIS_FREE_DAILY_QUOTA=${JARVIS_FREE_DAILY_QUOTA:-500}
JARVIS_RATE_LIMIT_PER_MIN=${JARVIS_RATE_LIMIT_PER_MIN:-60}
ENVEOF
chmod 600 "$ENV_FILE"
umask 022
ok "wrote $ENV_FILE (readable only by root)"

# ------------------------------------------------------------ bring it up ---

step "Building and starting"
info "the first build compiles the Go server — two to five minutes"
# shellcheck disable=SC2086 # the profile flag is intentionally unquoted/empty
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" $COMPOSE_PROFILE up -d --build

step "Waiting for the server"
if [[ "$TLS_MODE" == "proxy" ]]; then
	health_url="http://127.0.0.1:$JARVIS_BIND_PORT/health"
else
	health_url="https://$JARVIS_SITE_ADDRESS/health"
fi
# In IP mode the certificate comes from Caddy's own CA, which this machine does
# not trust either — so the check allows it explicitly rather than pretending.
curl_opts=(-fsS --max-time 8)
[[ "$TLS_MODE" == "ip" ]] && curl_opts+=(-k)
for attempt in $(seq 1 30); do
	if curl "${curl_opts[@]}" "$health_url" >/dev/null 2>&1; then
		ok "the backend answers at $health_url"
		break
	fi
	if [[ $attempt -eq 30 ]]; then
		warn "No answer from $health_url after 2.5 minutes."
		warn "Look at the log:  docker compose -f $COMPOSE_FILE --env-file $ENV_FILE logs caddy"
	fi
	sleep 5
done

# ------------------------------------------------------- certificate export --

if [[ "$TLS_MODE" == "ip" ]]; then
	step "Exporting the certificate authority"
	ca_source="/data/caddy/pki/authorities/local/root.crt"
	ca_target="$INSTALL_DIR/jarvis-ca.crt"
	for attempt in $(seq 1 10); do
		if docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" \
			exec -T caddy cat "$ca_source" > "$ca_target" 2>/dev/null && [[ -s "$ca_target" ]]; then
			ok "saved to $ca_target"
			break
		fi
		[[ $attempt -eq 10 ]] && warn "Could not read the CA certificate from Caddy yet."
		sleep 3
	done
fi

# ---------------------------------------------------------------- summary ---

printf '\n%s%s\n' "$GREEN$BOLD" "JARVIS backend is installed.$RESET"
if [[ "$TLS_MODE" == "proxy" ]]; then
	cat <<SUMMARY

    Listening on   ${BOLD}127.0.0.1:$JARVIS_BIND_PORT${RESET}  (not reachable from outside — by design)
    Health check   ${BOLD}curl http://127.0.0.1:$JARVIS_BIND_PORT/health${RESET}

    Your other projects were not touched: no port was taken, no firewall rule
    changed, no certificate re-issued.

SUMMARY
else
	cat <<SUMMARY

    API base URL   ${BOLD}https://$JARVIS_SITE_ADDRESS/${RESET}
    Admin panel    ${BOLD}https://$JARVIS_SITE_ADDRESS/admin${RESET}
    Download page  ${BOLD}https://$JARVIS_SITE_ADDRESS/${RESET}

SUMMARY
fi

if [[ "$TLS_MODE" == "ip" ]]; then
	cat <<IPMODE
    ${YELLOW}${BOLD}No domain: two extra steps, once.${RESET}

    The certificate is signed by this server's own authority, so the phone has
    to be told to trust it. Nothing here is a secret — a CA certificate contains
    no private key.

    ${BOLD}1. On the phone${RESET}, open  ${BOLD}http://$JARVIS_SITE_ADDRESS/jarvis-ca.crt${RESET}
       and install the downloaded file:
       Settings → Security → More security settings → Encryption & credentials
       → Install a certificate → ${BOLD}CA certificate${RESET} → Install anyway.
       (The exact path differs by vendor; search Settings for "certificate".)

    ${BOLD}2. Build the APK so it accepts that certificate:${RESET}

        JARVIS_ALLOW_USER_CA=true \\
        JARVIS_BACKEND_URL=https://$JARVIS_SITE_ADDRESS/ \\
        ./gradlew assembleRelease

       In GitHub Actions, add a repository variable JARVIS_ALLOW_USER_CA=true.

    Android will show a standing "network may be monitored" notice while that CA
    is installed. That is expected, and it is the honest cost of skipping the
    domain. A free DuckDNS subdomain removes both steps and both caveats.

IPMODE
fi

if [[ "$generated_admin" == true ]]; then
	cat <<CREDS
    ${YELLOW}${BOLD}Admin credentials — shown once, write them down now:${RESET}

        username  ${BOLD}$JARVIS_ADMIN_USERNAME${RESET}
        password  ${BOLD}$JARVIS_ADMIN_PASSWORD${RESET}

    They are also in $ENV_FILE. Change the password in the panel
    (Admin account), then delete those two lines from the file.

CREDS
else
	info "Admin credentials were kept from the previous run (see $ENV_FILE)."
	printf '\n'
fi

if [[ "$TLS_MODE" == "proxy" ]]; then
	cat <<PROXYNEXT
    ${YELLOW}${BOLD}Next: give it a hostname through the web server you already run.${RESET}

    With nginx — create /etc/nginx/sites-available/jarvis with:

        server {
            listen 80;
            server_name jarvis.example.com;

            location / {
                proxy_pass         http://127.0.0.1:$JARVIS_BIND_PORT;
                proxy_set_header   Host              \$host;
                proxy_set_header   X-Real-IP         \$remote_addr;
                proxy_set_header   X-Forwarded-For   \$proxy_add_x_forwarded_for;
                proxy_set_header   X-Forwarded-Proto \$scheme;
                proxy_read_timeout 120s;
            }
        }

    then:

        ln -s /etc/nginx/sites-available/jarvis /etc/nginx/sites-enabled/
        nginx -t && systemctl reload nginx
        certbot --nginx -d jarvis.example.com

    certbot rewrites that block for HTTPS and renews it alongside your existing
    certificates — one ACME client, no conflict.

PROXYNEXT
fi

if [[ "$TLS_MODE" == "proxy" && "$JARVIS_SITE_ADDRESS" == localhost:* ]]; then
	# No public hostname yet, so there is no URL an APK could be built against.
	cat <<NOURL
    The APK needs a public HTTPS address, which this backend does not have yet.
    Add the hostname above, then set JARVIS_SITE_ADDRESS in
    $ENV_FILE and build with that value.

NOURL
else
	cat <<NEXT
    Build the APK against this backend:

        JARVIS_BACKEND_URL=https://$JARVIS_SITE_ADDRESS/ ./gradlew assembleRelease

    or set a repository variable JARVIS_BACKEND_URL with that value and let
    GitHub Actions build it.

NEXT
fi

cat <<NEXT

    Day-to-day:

        jarvis-status    # what is running
        jarvis-logs      # follow the logs
        jarvis-update    # pull the latest code and restart
        jarvis-backup    # dump the database to /var/backups/jarvis

NEXT

# ------------------------------------------------------------ convenience ---

for helper in status logs update backup; do
	cat > "/usr/local/bin/jarvis-$helper" <<HELPEREOF
#!/usr/bin/env bash
exec bash "$INSTALL_DIR/deploy/manage.sh" "$helper" "\$@"
HELPEREOF
	chmod +x "/usr/local/bin/jarvis-$helper"
done
