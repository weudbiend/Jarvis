#!/usr/bin/env bash
#
# One-command install of the JARVIS backend on a fresh Debian/Ubuntu VPS.
#
# Works with or without a domain name: answer the first question with a domain
# (myjarvis.duckdns.org) or with this server's IP address, and the script picks
# the right certificate strategy.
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
#        JARVIS_OPENAI_API_KEY=sk-... \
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
readonly INSTALL_DIR="${JARVIS_INSTALL_DIR:-/opt/jarvis}"
readonly ENV_FILE="$INSTALL_DIR/deploy/.env"
readonly COMPOSE_FILE="$INSTALL_DIR/deploy/docker-compose.prod.yml"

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

ask_secret() {
	local __name="$1" __prompt="$2" __value=""
	__value="${!__name:-}"
	[[ -n "$__value" ]] && return
	[[ -t 0 ]] || die "$__name must be set when running non-interactively."
	while [[ -z "$__value" ]]; do
		read -r -s -p "    $__prompt: " __value
		printf '\n'
	done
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

step "Configuration"
info "Give a domain name for a publicly trusted certificate,"
info "or this server's IP address to run without a domain at all."
ask JARVIS_SITE_ADDRESS "Domain or IP address" "$PUBLIC_IP"

# An address that is all digits and dots is an IP, and public CAs will not issue
# an ordinary certificate for one — so Caddy signs it with its own CA instead.
if [[ "$JARVIS_SITE_ADDRESS" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
	TLS_MODE="ip"
	CADDYFILE="Caddyfile.ip"
	ok "no domain: Caddy will issue the certificate from its own CA"
elif [[ "$JARVIS_SITE_ADDRESS" == *.* ]]; then
	TLS_MODE="domain"
	CADDYFILE="Caddyfile"
	ok "domain: Caddy will get a Let's Encrypt certificate"
else
	die "\"$JARVIS_SITE_ADDRESS\" is neither a domain nor an IP address."
fi

if [[ "$TLS_MODE" == "domain" ]]; then
	ask JARVIS_ACME_EMAIL "Email for Let'\''s Encrypt expiry warnings"
else
	JARVIS_ACME_EMAIL="${JARVIS_ACME_EMAIL:-}"
fi
ask_secret JARVIS_OPENAI_API_KEY "OpenAI API key (sk-...)"
if [[ "$TLS_MODE" == "domain" ]]; then
	ask DUCKDNS_TOKEN "DuckDNS token — press Enter to skip if the DNS is already set" "skip"
else
	DUCKDNS_TOKEN="skip"
fi

[[ "$JARVIS_OPENAI_API_KEY" == sk-* ]] || warn "That key does not start with sk- — continuing anyway."

# ------------------------------------------------------------ packages ------

step "Installing packages"
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq ca-certificates curl git ufw openssl >/dev/null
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
ufw allow OpenSSH >/dev/null 2>&1 || ufw allow 22/tcp >/dev/null
ufw allow 80/tcp  >/dev/null
ufw allow 443/tcp >/dev/null
if ! ufw status | grep -q "Status: active"; then
	# --force so it does not ask a question that would cut the SSH session.
	ufw --force enable >/dev/null
fi
ok "22, 80 and 443 are open"

# --------------------------------------------------------------- DNS --------

if [[ "$DUCKDNS_TOKEN" != "skip" && -n "$DUCKDNS_TOKEN" ]]; then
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
		warn "$JARVIS_SITE_ADDRESS does not resolve yet. Let'\''s Encrypt will fail until it does."
	elif [[ "$resolved" != "$PUBLIC_IP" ]]; then
		warn "$JARVIS_SITE_ADDRESS resolves to $resolved, not $PUBLIC_IP. Fix the DNS record first."
	else
		ok "$JARVIS_SITE_ADDRESS resolves to this machine"
	fi
elif [[ "$JARVIS_SITE_ADDRESS" != "$PUBLIC_IP" ]]; then
	warn "You gave $JARVIS_SITE_ADDRESS but this machine looks like $PUBLIC_IP."
	warn "The certificate is issued for the address you gave — make sure it is the right one."
fi

# -------------------------------------------------------------- sources -----

step "Getting the source"
if [[ -d "$INSTALL_DIR/.git" ]]; then
	git -C "$INSTALL_DIR" fetch --quiet origin "$REPO_BRANCH"
	git -C "$INSTALL_DIR" checkout --quiet "$REPO_BRANCH"
	git -C "$INSTALL_DIR" reset --hard --quiet "origin/$REPO_BRANCH"
	ok "updated $INSTALL_DIR"
else
	mkdir -p "$(dirname "$INSTALL_DIR")"
	git clone --quiet --branch "$REPO_BRANCH" "$REPO_URL" "$INSTALL_DIR"
	ok "cloned into $INSTALL_DIR"
fi

# ----------------------------------------------------------------- env ------

step "Secrets"

# Reuse anything a previous run generated: regenerating JARVIS_JWT_SECRET would
# sign every existing user out, and a new POSTGRES_PASSWORD would lock the server
# out of its own database.
read_existing() {
	local key="$1"
	[[ -f "$ENV_FILE" ]] || return 0
	sed -n "s/^${key}=//p" "$ENV_FILE" | head -1
}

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

POSTGRES_PASSWORD=$POSTGRES_PASSWORD
JARVIS_JWT_SECRET=$JARVIS_JWT_SECRET
JARVIS_OPENAI_API_KEY=$JARVIS_OPENAI_API_KEY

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
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d --build

step "Waiting for the certificate"
health_url="https://$JARVIS_SITE_ADDRESS/health"
# In IP mode the certificate comes from Caddy'\''s own CA, which this machine does
# not trust either — so the check allows it explicitly rather than pretending.
curl_opts=(-fsS --max-time 8)
[[ "$TLS_MODE" == "ip" ]] && curl_opts+=(-k)
for attempt in $(seq 1 30); do
	if curl "${curl_opts[@]}" "$health_url" >/dev/null 2>&1; then
		ok "HTTPS is live"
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
cat <<SUMMARY

    API base URL   ${BOLD}https://$JARVIS_SITE_ADDRESS/${RESET}
    Admin panel    ${BOLD}https://$JARVIS_SITE_ADDRESS/admin${RESET}
    Download page  ${BOLD}https://$JARVIS_SITE_ADDRESS/${RESET}

SUMMARY

if [[ "$TLS_MODE" == "ip" ]]; then
	cat <<IPMODE
    ${YELLOW}${BOLD}No domain: two extra steps, once.${RESET}

    The certificate is signed by this server'\''s own authority, so the phone has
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

cat <<NEXT
    Build the APK against this backend:

        JARVIS_BACKEND_URL=https://$JARVIS_SITE_ADDRESS/ ./gradlew assembleRelease

    or set a repository variable JARVIS_BACKEND_URL with that value and let
    GitHub Actions build it.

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
