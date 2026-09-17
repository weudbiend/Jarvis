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
readonly WEBROOT="/var/www/jarvis-acme"
readonly ROLLBACK_FILE="/tmp/jarvis-nginx-rollback.conf"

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
conflict="$(grep -RlE "^[[:space:]]*server_name[^;]*[[:space:]]${DOMAIN//./\.}([[:space:];]|$)" \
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

# nginx picks the server block by listen address before it looks at the
# hostname: a block listening on 1.2.3.4:443 wins every connection to that
# address, even for a name it does not serve. If another project on this server
# pinned its listen address, a wildcard listen here would answer on loopback and
# lose every request from outside — the browser would get that project's
# certificate. So mirror whatever addresses are already pinned.
pinned_addresses() {
	local port="$1"
	nginx -T 2>/dev/null |
		sed -nE "s/^[[:space:]]*listen[[:space:]]+(\[[0-9a-fA-F:]+\]|[0-9]+(\.[0-9]+){3}):$port([[:space:];].*)?$/\1/p" |
		grep -vxE '0\.0\.0\.0|\[::\]|\[::0\]|127\.0\.0\.1|\[::1\]' |
		sort -u
}

# The extra listen lines for one port, ready to paste into a server block.
mirrored_listens() {
	local port="$1" suffix="${2:-}" addr
	while read -r addr; do
		[[ -n "$addr" ]] || continue
		printf '    listen %s:%s%s;\n' "$addr" "$port" "$suffix"
	done < <(pinned_addresses "$port")
}

# Phase 1: HTTP only, with the ACME challenge path. The certificate cannot exist
# before the name is served, so this has to come first.
write_http_site() {
	cat > "$SITE_FILE" <<CONF
# JARVIS backend. Added by deploy/add-domain.sh — other sites are untouched.
server {
    listen 80;
    listen [::]:80;
$(mirrored_listens 80)
    server_name $DOMAIN;

    location /.well-known/acme-challenge/ {
        root $WEBROOT;
    }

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
}

# Phase 2: once the certificate exists, serve HTTPS and send HTTP to it. The
# challenge path stays on port 80 so renewals keep working unattended.
write_https_site() {
	local extra=""
	[[ -f /etc/letsencrypt/options-ssl-nginx.conf ]] &&
		extra+="    include /etc/letsencrypt/options-ssl-nginx.conf;"$'\n'
	[[ -f /etc/letsencrypt/ssl-dhparams.pem ]] &&
		extra+="    ssl_dhparam /etc/letsencrypt/ssl-dhparams.pem;"$'\n'

	cat > "$SITE_FILE" <<CONF
# JARVIS backend. Added by deploy/add-domain.sh — other sites are untouched.
server {
    listen 80;
    listen [::]:80;
$(mirrored_listens 80)
    server_name $DOMAIN;

    location /.well-known/acme-challenge/ {
        root $WEBROOT;
    }

    location / {
        return 301 https://\$host\$request_uri;
    }
}

server {
    listen 443 ssl;
    listen [::]:443 ssl;
$(mirrored_listens 443 " ssl")
    server_name $DOMAIN;

    ssl_certificate     /etc/letsencrypt/live/$DOMAIN/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/$DOMAIN/privkey.pem;
$extra
    # A screenshot for the vision fallback is the largest request the app makes.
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
}

# Apply a config, and put the previous one back if nginx rejects it.
apply_site() {
	local description="$1"
	if ! nginx -t 2>/tmp/nginx-test.log; then
		cat /tmp/nginx-test.log >&2
		if [[ -f "$ROLLBACK_FILE" ]]; then
			cp "$ROLLBACK_FILE" "$SITE_FILE"
			nginx -t >/dev/null 2>&1 && systemctl reload nginx
			die "nginx rejected $description. The previous configuration is back in place."
		fi
		rm -f "$SITE_LINK" "$SITE_FILE"
		die "nginx rejected $description. It has been removed; nothing changed."
	fi
	systemctl reload nginx
}

mkdir -p "$WEBROOT/.well-known/acme-challenge"
write_http_site
ln -sfn "$SITE_FILE" "$SITE_LINK"
apply_site "the new site"
ok "nginx is serving $DOMAIN on port 80"

# ----------------------------------------------------------- certificate ----

step "Getting the certificate"
if ! command -v certbot >/dev/null 2>&1; then
	info "installing certbot"
	apt-get update -qq
	apt-get install -y -qq certbot >/dev/null
fi

# webroot rather than --nginx: it needs no plugin, works with a certbot
# installed from apt or from snap, and leaves the nginx configuration to us
# rather than letting a plugin rewrite a file on a server full of other sites.
email="$(sed -n 's/^JARVIS_ACME_EMAIL=//p' "$ENV_FILE" | head -1)"
certbot_args=(certonly --webroot -w "$WEBROOT" -d "$DOMAIN"
	--non-interactive --agree-tos --keep-until-expiring)
if [[ -n "$email" ]]; then
	certbot_args+=(-m "$email")
else
	certbot_args+=(--register-unsafely-without-email)
fi

if ! certbot "${certbot_args[@]}"; then
	warn "certbot could not issue a certificate for $DOMAIN."
	warn "The site still answers on http://$DOMAIN — nothing was broken."
	warn "Most common causes: port 80 unreachable from outside, or DNS not settled."
	die "Fix that and run this again."
fi
ok "certificate issued"

# Some servers do not serve 443 from server blocks at all: a stream server reads
# the hostname out of the handshake and forwards the connection to a local port
# per project. Writing "listen 443 ssl" there asks nginx to bind an address it
# already binds, which fails and takes every site on the machine down at the
# next restart. Hand over to the script that joins such a router instead.
# shellcheck disable=SC2016  # the dollar belongs to nginx
if grep -RqE '\$ssl_preread_server_name' /etc/nginx 2>/dev/null; then
	step "Port 443 belongs to a stream router on this server"
	info "Joining it rather than writing an HTTPS server block."
	exec bash "$(dirname "$0")/attach-to-sni-router.sh" "$DOMAIN"
fi

step "Switching the site to HTTPS"
cp "$SITE_FILE" "$ROLLBACK_FILE"
write_https_site
apply_site "the HTTPS configuration"
ok "https://$DOMAIN is live"

step "Telling JARVIS its address"
if grep -q '^JARVIS_SITE_ADDRESS=' "$ENV_FILE"; then
	sed -i "s|^JARVIS_SITE_ADDRESS=.*|JARVIS_SITE_ADDRESS=$DOMAIN|" "$ENV_FILE"
else
	echo "JARVIS_SITE_ADDRESS=$DOMAIN" >> "$ENV_FILE"
fi
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d >/dev/null
ok "restarted with JARVIS_SITE_ADDRESS=$DOMAIN"

step "Checking"

# Two different questions, and conflating them sends you hunting the wrong bug:
#
#   1. Does nginx serve this name over TLS and reach the backend? Forcing the
#      connection to 127.0.0.1 answers that without leaving the machine.
#   2. Is it reachable from the internet? A server often cannot connect to its
#      own public address (no NAT hairpin), so a failure here means little.
served=false
for attempt in $(seq 1 10); do
	if curl -fsS --max-time 8 --resolve "$DOMAIN:443:127.0.0.1" "https://$DOMAIN/health" >/dev/null 2>&1; then
		served=true
		break
	fi
	sleep 3
done

if $served; then
	ok "nginx serves https://$DOMAIN and reaches the backend"

	# The browser asks over the public address, so that is what to look at. A
	# certificate belonging to another site means another server block is
	# winning the connection; an empty answer usually just means this machine
	# cannot reach its own public address, which is normal on many hosts.
	subject="$(echo | timeout 10 openssl s_client -connect "$PUBLIC_IP:443" -servername "$DOMAIN" 2>/dev/null |
		openssl x509 -noout -subject 2>/dev/null | sed 's/^subject=//' || true)"
	if [[ -z "$subject" ]]; then
		info "This machine could not reach its own public address, which is normal"
		info "on many hosts. Open https://$DOMAIN/health from your phone to confirm."
	elif [[ "$subject" == *"$DOMAIN"* ]]; then
		ok "the internet gets the certificate for $DOMAIN"
	else
		warn "from outside, this server hands out a certificate for another site:"
		info "$subject"
		info "Another server block is winning port 443. Fix it with:"
		printf '\n        bash deploy/fix-https.sh %s\n' "$DOMAIN"
	fi
else
	warn "nginx is not serving $DOMAIN over TLS yet. Look at:"
	printf '        nginx -T 2>/dev/null | grep -A5 "server_name %s"\n' "$DOMAIN"
	printf '        curl -v --resolve %s:443:127.0.0.1 https://%s/health\n' "$DOMAIN" "$DOMAIN"
	printf '        docker compose -f %s --env-file %s logs --tail 30 jarvis-server\n\n' "$COMPOSE_FILE" "$ENV_FILE"
fi

printf '\n%s%sDone.%s\n\n' "$GREEN" "$BOLD" "$RESET"
cat <<SUMMARY
    Admin panel    ${BOLD}https://$DOMAIN/admin${RESET}
    Download page  ${BOLD}https://$DOMAIN/${RESET}

    Build the APK against it:

        JARVIS_BACKEND_URL=https://$DOMAIN/ ./gradlew assembleRelease

    or set a GitHub repository variable JARVIS_BACKEND_URL to that value.

SUMMARY
