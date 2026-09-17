#!/usr/bin/env bash
#
# Give an installed JARVIS backend a public HTTPS address.
#
#   bash deploy/add-domain.sh myjarvis.duckdns.org DUCKDNS_TOKEN
#   bash deploy/add-domain.sh jarvis.example.com            # domain you already control
#
# It does every remaining step: points the DuckDNS record at this server, waits
# for DNS, adds an nginx site, gets a Let's Encrypt certificate through the
# certbot already on this machine, tells JARVIS its address and restarts it.
#
# Existing sites are not touched. If anything fails the new site file is removed
# and nginx is left exactly as it was.

set -euo pipefail

readonly INSTALL_DIR="${JARVIS_INSTALL_DIR:-/opt/jarvis}"
readonly ENV_FILE="$INSTALL_DIR/deploy/.env"
readonly COMPOSE_FILE="$INSTALL_DIR/deploy/docker-compose.prod.yml"
readonly SITE_FILE="/etc/nginx/sites-available/jarvis"
readonly SITE_LINK="/etc/nginx/sites-enabled/jarvis"

readonly BOLD=$'\033[1m' CYAN=$'\033[36m' GREEN=$'\033[32m' YELLOW=$'\033[33m' RED=$'\033[31m' RESET=$'\033[0m'
step() { printf '\n%s==> %s%s\n' "$CYAN$BOLD" "$*" "$RESET"; }
info() { printf '    %s\n' "$*"; }
ok()   { printf '%s    ✓ %s%s\n' "$GREEN" "$*" "$RESET"; }
warn() { printf '%s    ! %s%s\n' "$YELLOW" "$*" "$RESET"; }
die()  { printf '\n%s✗ %s%s\n\n' "$RED$BOLD" "$*" "$RESET" >&2; exit 1; }

DOMAIN="${1:-${JARVIS_DOMAIN:-}}"
DUCKDNS_TOKEN="${2:-${DUCKDNS_TOKEN:-}}"

[[ $EUID -eq 0 ]] || die "Run as root:  sudo bash $0 $*"
[[ -n "$DOMAIN" ]] || die "Usage: bash $0 <domain> [duckdns-token]"
[[ -f "$ENV_FILE" ]] || die "No installation at $INSTALL_DIR — run deploy/install.sh first."
command -v nginx >/dev/null || die "nginx is not installed on this server."

BIND_PORT="$(sed -n 's/^JARVIS_BIND_PORT=//p' "$ENV_FILE" | head -1)"
[[ -n "$BIND_PORT" ]] || die "JARVIS_BIND_PORT is missing from $ENV_FILE"

PUBLIC_IP="$(curl -fsS --max-time 10 https://api.ipify.org 2>/dev/null || hostname -I | awk '{print $1}')"

# Nothing can be done until the name exists, so say exactly what to create and
# where — the nameservers of the parent zone name the provider to log into.
explain_missing_dns() {
	local label="${DOMAIN%%.*}" zone="${DOMAIN#*.}"
	printf '\n'
	warn "$DOMAIN does not exist in DNS yet. Nothing is broken — it just has to be created."
	printf '\n    %sCreate this one record where %s is managed:%s\n\n' "$BOLD" "$zone" "$RESET"
	printf '        Type   %sA%s\n' "$BOLD" "$RESET"
	printf '        Name   %s%s%s        (some panels want the full %s)\n' "$BOLD" "$label" "$RESET" "$DOMAIN"
	printf '        Value  %s%s%s\n' "$BOLD" "$PUBLIC_IP" "$RESET"
	printf '        TTL    leave the default\n\n'
	info "Add it — change nothing else. Existing records for $zone keep working."

	local nameservers=""
	if command -v dig >/dev/null 2>&1; then
		nameservers="$(dig +short NS "$zone" 2>/dev/null | tr '\n' ' ')"
	elif command -v host >/dev/null 2>&1; then
		nameservers="$(host -t NS "$zone" 2>/dev/null | awk '/name server/ {print $NF}' | tr '\n' ' ')"
	fi
	if [[ -n "$nameservers" ]]; then
		printf '\n'
		info "$zone is served by: ${BOLD}${nameservers}${RESET}"
		info "That is the DNS provider whose panel holds the records."
	else
		printf '\n'
		info "To find out who manages the DNS:  apt-get install -y dnsutils && dig +short NS $zone"
	fi

	printf '\n    Then run this again:\n\n        bash deploy/add-domain.sh %s\n\n' "$DOMAIN"
	exit 1
}

# ------------------------------------------------------------------- DNS ----

if [[ -n "$DUCKDNS_TOKEN" ]]; then
	step "Pointing $DOMAIN at this server"
	subdomain="${DOMAIN%%.duckdns.org}"
	answer="$(curl -fsS --max-time 15 \
		"https://www.duckdns.org/update?domains=${subdomain}&token=${DUCKDNS_TOKEN}&ip=${PUBLIC_IP}" || true)"
	[[ "$answer" == "OK" ]] || die "DuckDNS answered \"${answer:-nothing}\". Check the subdomain and the token."
	ok "$DOMAIN → $PUBLIC_IP"
fi

step "Waiting for DNS"
for attempt in $(seq 1 30); do
	resolved="$(getent hosts "$DOMAIN" 2>/dev/null | awk '{print $1}' | head -1 || true)"
	if [[ "$resolved" == "$PUBLIC_IP" ]]; then
		ok "$DOMAIN resolves to this server"
		break
	fi
	if [[ $attempt -eq 30 ]]; then
		if [[ -n "$resolved" ]]; then
			warn "$DOMAIN points at $resolved, but this server is $PUBLIC_IP."
			die "Change that A record to $PUBLIC_IP, then run this again."
		fi
		explain_missing_dns
	fi
	sleep 4
done

# ----------------------------------------------------------------- nginx ----

step "Adding the nginx site"

# One typo — the parent domain instead of the subdomain — would put a second
# server block on a hostname that already serves a live site, and certbot could
# then reconfigure the wrong one. Refuse instead.
conflict="$(grep -rlE "^[[:space:]]*server_name[^;]*[[:space:]]${DOMAIN//./\.}([[:space:];]|$)" \
	/etc/nginx/sites-enabled /etc/nginx/conf.d 2>/dev/null \
	| grep -v "jarvis" || true)"
if [[ -n "$conflict" ]]; then
	printf '\n'
	warn "$DOMAIN is already served by:"
	printf '%s\n' "$conflict" | sed 's/^/        /'
	die "That hostname belongs to another project. Use a free subdomain instead, e.g. jarvis.$DOMAIN"
fi

if [[ -e "$SITE_FILE" ]]; then
	cp "$SITE_FILE" "$SITE_FILE.bak.$(date -u +%Y%m%d%H%M%S)"
	info "kept a backup of the previous jarvis site file"
fi

cat > "$SITE_FILE" <<CONF
# JARVIS backend. Added by deploy/add-domain.sh — other sites are untouched.
server {
    listen 80;
    listen [::]:80;
    server_name $DOMAIN;

    # Uploaded screenshots for the vision fallback are the largest request.
    client_max_body_size 12m;

    location / {
        proxy_pass         http://127.0.0.1:$BIND_PORT;
        proxy_http_version 1.1;
        proxy_set_header   Host              \$host;
        proxy_set_header   X-Real-IP         \$remote_addr;
        proxy_set_header   X-Forwarded-For   \$proxy_add_x_forwarded_for;
        proxy_set_header   X-Forwarded-Proto \$scheme;
        proxy_read_timeout 120s;
    }
}
CONF
ln -sfn "$SITE_FILE" "$SITE_LINK"

if ! nginx -t 2>/tmp/nginx-test.log; then
	rm -f "$SITE_LINK" "$SITE_FILE"
	cat /tmp/nginx-test.log >&2
	die "nginx rejected the new site. It has been removed; nothing changed."
fi
systemctl reload nginx
ok "nginx is serving $DOMAIN on port 80"

# ----------------------------------------------------------- certificate ----

step "Getting the certificate"
if ! command -v certbot >/dev/null 2>&1; then
	info "installing certbot"
	apt-get update -qq
	apt-get install -y -qq certbot python3-certbot-nginx >/dev/null
fi

email="$(sed -n 's/^JARVIS_ACME_EMAIL=//p' "$ENV_FILE" | head -1)"
certbot_args=(--nginx -d "$DOMAIN" --redirect --non-interactive --agree-tos)
if [[ -n "$email" ]]; then
	certbot_args+=(-m "$email")
fi

if certbot "${certbot_args[@]}"; then
	ok "HTTPS is live for $DOMAIN"
else
	warn "Automatic issuance failed. Running certbot interactively so it can ask:"
	certbot --nginx -d "$DOMAIN" --redirect || die "certbot could not issue a certificate."
fi

# -------------------------------------------------------------- the app -----

step "Telling JARVIS its address"
if grep -q '^JARVIS_SITE_ADDRESS=' "$ENV_FILE"; then
	sed -i "s|^JARVIS_SITE_ADDRESS=.*|JARVIS_SITE_ADDRESS=$DOMAIN|" "$ENV_FILE"
else
	echo "JARVIS_SITE_ADDRESS=$DOMAIN" >> "$ENV_FILE"
fi
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d >/dev/null
ok "restarted with JARVIS_SITE_ADDRESS=$DOMAIN"

step "Checking"
for attempt in $(seq 1 10); do
	if curl -fsS --max-time 8 "https://$DOMAIN/health" >/dev/null 2>&1; then
		ok "https://$DOMAIN/health answers"
		break
	fi
	[[ $attempt -eq 10 ]] && warn "https://$DOMAIN/health did not answer yet — try again in a minute."
	sleep 3
done

printf '\n%s%sDone.%s\n\n' "$GREEN" "$BOLD" "$RESET"
cat <<SUMMARY
    Admin panel    ${BOLD}https://$DOMAIN/admin${RESET}
    Download page  ${BOLD}https://$DOMAIN/${RESET}

    Build the APK against it:

        JARVIS_BACKEND_URL=https://$DOMAIN/ ./gradlew assembleRelease

    or set a GitHub repository variable JARVIS_BACKEND_URL to that value.

SUMMARY
