#!/usr/bin/env bash
#
# Put JARVIS behind an nginx stream router that already owns port 443.
#
#   bash deploy/attach-to-sni-router.sh jarvis.example.com
#
# Some servers do not serve 443 from ordinary server blocks at all. Instead a
# stream server reads the hostname out of the TLS handshake (ssl_preread) and
# forwards the raw connection to a local port per project, wrapped in PROXY
# protocol:
#
#     map $ssl_preread_server_name $backend {
#         schat.uz   127.0.0.1:8445;
#         default    127.0.0.1:9444;
#     }
#     server { listen 443; ssl_preread on; proxy_protocol on; proxy_pass $backend; }
#
# On such a server a site that writes "listen 443 ssl" is doing two harmful
# things at once: it asks nginx to bind an address the stream server already
# binds, which fails with EADDRINUSE and takes every site on the machine down at
# the next restart, and until then its hostname is missing from the map, so
# visitors keep getting whatever certificate the default backend serves.
#
# This joins the map instead. JARVIS gets a local port of its own, terminates
# TLS there with its own certificate, and the router sends it the connections
# for its hostname. Other entries in the map are never touched, and every change
# is rolled back if nginx rejects it or if a neighbouring site stops answering.

set -euo pipefail

readonly INSTALL_DIR="${JARVIS_INSTALL_DIR:-/opt/jarvis}"
readonly ENV_FILE="$INSTALL_DIR/deploy/.env"
readonly SITE_FILE="/etc/nginx/sites-available/jarvis"
readonly SITE_LINK="/etc/nginx/sites-enabled/jarvis"
readonly WEBROOT="/var/www/jarvis-acme"

readonly BOLD=$'\033[1m' CYAN=$'\033[36m' GREEN=$'\033[32m' YELLOW=$'\033[33m' RED=$'\033[31m' RESET=$'\033[0m'
step() { printf '\n%s==> %s%s\n' "$CYAN$BOLD" "$*" "$RESET"; }
info() { printf '    %s\n' "$*"; }
ok()   { printf '%s    ✓ %s%s\n' "$GREEN" "$*" "$RESET"; }
warn() { printf '%s    ! %s%s\n' "$YELLOW" "$*" "$RESET"; }
die()  { printf '\n%s✗ %s%s\n\n' "$RED$BOLD" "$*" "$RESET" >&2; exit 1; }

DOMAIN="${1:-${JARVIS_DOMAIN:-}}"
[[ $EUID -eq 0 ]] || die "Run as root:  sudo bash $0 $*"
[[ -n "$DOMAIN" ]] || die "Usage: bash $0 <domain>"
[[ -f "$ENV_FILE" ]] || die "No installation at $INSTALL_DIR — run deploy/install.sh first."
[[ -f "/etc/letsencrypt/live/$DOMAIN/fullchain.pem" ]] ||
	die "No certificate for $DOMAIN — run deploy/add-domain.sh first."

BIND_PORT="$(sed -n 's/^JARVIS_BIND_PORT=//p' "$ENV_FILE" | head -1)"
[[ -n "$BIND_PORT" ]] || die "JARVIS_BIND_PORT is missing from $ENV_FILE"

# ------------------------------------------------------------ the router ----

step "Finding the router that owns 443"

# -R, not -r: the files in stream-enabled and sites-enabled are symlinks, and
# lowercase -r walks straight past them.
# shellcheck disable=SC2016  # the dollar is nginx's variable, not the shell's
ROUTER="$(grep -RlE '\$ssl_preread_server_name' /etc/nginx 2>/dev/null | head -1 || true)"
[[ -n "$ROUTER" ]] || die "No ssl_preread router found. This server serves 443 the ordinary way — use deploy/add-domain.sh."
ROUTER="$(readlink -f "$ROUTER")"
info "$ROUTER"

# shellcheck disable=SC2016  # same here
MAP_VAR="$(sed -nE 's/.*map[[:space:]]+\$ssl_preread_server_name[[:space:]]+\$([A-Za-z0-9_]+).*/\1/p' "$ROUTER" | head -1)"
[[ -n "$MAP_VAR" ]] || die "Could not find the map in $ROUTER"
info "map variable: \$$MAP_VAR"

# Already in the map? Then reuse the port it names and only rewrite the site.
existing="$(sed -nE "s/^[[:space:]]*${DOMAIN//./\\.}[[:space:]]+127\.0\.0\.1:([0-9]+);.*/\1/p" "$ROUTER" | head -1 || true)"

pick_port() {
	local p
	for p in $(seq 8446 8500); do
		ss -tlnH "sport = :$p" 2>/dev/null | grep -q . && continue
		grep -RqF "127.0.0.1:$p" /etc/nginx 2>/dev/null && continue
		printf '%s' "$p"
		return 0
	done
	return 1
}

if [[ -n "$existing" ]]; then
	PORT="$existing"
	info "$DOMAIN is already in the map, on port $PORT"
else
	PORT="$(pick_port)" || die "No free local port between 8446 and 8500."
	info "free local port for JARVIS: $PORT"
fi

# ------------------------------------------------------------ the writing ----

stamp="$(date -u +%Y%m%d%H%M%S)"
ROUTER_BACKUP="$ROUTER.bak.$stamp"
cp "$ROUTER" "$ROUTER_BACKUP"
SITE_BACKUP=""
if [[ -f "$SITE_FILE" ]]; then
	SITE_BACKUP="$SITE_FILE.bak.$stamp"
	cp "$SITE_FILE" "$SITE_BACKUP"
fi
SITE_WAS_ENABLED=0
[[ -L "$SITE_LINK" ]] && SITE_WAS_ENABLED=1

restore() {
	cp "$ROUTER_BACKUP" "$ROUTER"
	if [[ -n "$SITE_BACKUP" ]]; then
		cp "$SITE_BACKUP" "$SITE_FILE"
	else
		rm -f "$SITE_FILE"
	fi
	if [[ $SITE_WAS_ENABLED -eq 1 ]]; then
		ln -sfn "$SITE_FILE" "$SITE_LINK"
	else
		rm -f "$SITE_LINK"
	fi
	if nginx -t >/dev/null 2>&1; then
		systemctl reload nginx || true
	fi
}

step "Writing the site on 127.0.0.1:$PORT"

extra=""
[[ -f /etc/letsencrypt/options-ssl-nginx.conf ]] &&
	extra+="    include /etc/letsencrypt/options-ssl-nginx.conf;"$'\n'
[[ -f /etc/letsencrypt/ssl-dhparams.pem ]] &&
	extra+="    ssl_dhparam /etc/letsencrypt/ssl-dhparams.pem;"$'\n'

mkdir -p "$WEBROOT/.well-known/acme-challenge"

cat > "$SITE_FILE" <<CONF
# JARVIS backend. Written by deploy/attach-to-sni-router.sh.
#
# Port 443 on this server belongs to the stream router in
#   $ROUTER
# which reads the hostname from the TLS handshake and forwards the connection
# to a local port. So this site must not listen on 443: it listens where the
# router sends $DOMAIN, and terminates TLS there.
server {
    listen 80;
    server_name $DOMAIN;

    location /.well-known/acme-challenge/ {
        root $WEBROOT;
    }

    location / {
        return 301 https://\$host\$request_uri;
    }
}

server {
    listen 127.0.0.1:$PORT ssl proxy_protocol;
    server_name $DOMAIN;

    # The connection comes from the router, so the socket says 127.0.0.1. The
    # client's real address is in the PROXY protocol header.
    set_real_ip_from 127.0.0.1;
    real_ip_header   proxy_protocol;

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
ln -sfn "$SITE_FILE" "$SITE_LINK"
ok "site written and enabled"

if [[ -z "$existing" ]]; then
	step "Adding one line to the router's map"
	# Before the default entry if there is one, otherwise before the closing
	# brace. Every other line in the map is left exactly as it was.
	target="$(awk '
		/map[[:space:]]+\$ssl_preread_server_name/ { inmap = 1 }
		inmap && /^[[:space:]]*default[[:space:]]/ { print NR; exit }
		inmap && /^[[:space:]]*}/                  { print NR; exit }
	' "$ROUTER")"
	[[ -n "$target" ]] || { restore; die "Could not find where the map ends in $ROUTER"; }
	sed -i "${target}i\\    $DOMAIN  127.0.0.1:$PORT;" "$ROUTER"
	info "$DOMAIN  ->  127.0.0.1:$PORT"
fi

# ------------------------------------------------------------- verifying ----

step "Checking the configuration"
if ! nginx -t 2>/tmp/nginx-test.log; then
	cat /tmp/nginx-test.log >&2
	restore
	die "nginx rejected it. Everything is back as it was."
fi
ok "nginx -t passes"

# A reload reports success even when the new configuration could not be applied,
# so the only trustworthy check is asking the server for a page afterwards.
neighbours=()
while read -r name; do
	[[ -n "$name" && "$name" != "$DOMAIN" ]] && neighbours+=("$name")
done < <(sed -nE 's/^[[:space:]]*([A-Za-z0-9.-]+\.[A-Za-z]{2,})[[:space:]]+127\.0\.0\.1:[0-9]+;.*/\1/p' "$ROUTER" | sort -u)

step "Reloading"
systemctl reload nginx
sleep 2

fetch_status() { # hostname -> HTTP status over the public 443 path, via loopback
	curl -s -o /dev/null -w '%{http_code}' --max-time 10 -k \
		--resolve "$1:443:127.0.0.1" "https://$1/" 2>/dev/null || printf '000'
}
cert_subject() {
	echo | timeout 10 openssl s_client -connect 127.0.0.1:443 -servername "$1" 2>/dev/null |
		openssl x509 -noout -subject 2>/dev/null | sed 's/^subject=//'
}

failed=""
for name in "${neighbours[@]}"; do
	code="$(fetch_status "$name")"
	if [[ "$code" == "000" ]]; then
		failed="$name"
		warn "$name no longer answers"
	else
		ok "$name still answers ($code)"
	fi
done

subject="$(cert_subject "$DOMAIN" || true)"
if [[ "$subject" != *"$DOMAIN"* ]]; then
	failed="${failed:-$DOMAIN}"
	warn "$DOMAIN is served ${subject:-nothing} instead of its own certificate"
else
	ok "$DOMAIN is served its own certificate: $subject"
fi

if [[ -n "$failed" ]]; then
	restore
	die "Something broke, so the previous configuration is back in place."
fi

health="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 \
	--resolve "$DOMAIN:443:127.0.0.1" "https://$DOMAIN/health" || printf '000')"
if [[ "$health" == "200" ]]; then
	ok "https://$DOMAIN/health answers 200"
else
	warn "https://$DOMAIN/health answered $health — TLS is right, the backend is not"
	info "docker compose -f $INSTALL_DIR/deploy/docker-compose.prod.yml --env-file $ENV_FILE logs --tail 30 jarvis-server"
fi

printf '\n%s%sDone.%s\n\n' "$GREEN" "$BOLD" "$RESET"
cat <<SUMMARY
    Admin panel    ${BOLD}https://$DOMAIN/admin${RESET}
    Download page  ${BOLD}https://$DOMAIN/${RESET}

    Backups of what was changed:
        $ROUTER_BACKUP
${SITE_BACKUP:+        $SITE_BACKUP}

SUMMARY
