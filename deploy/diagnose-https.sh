#!/usr/bin/env bash
#
# Find out why a browser gets the wrong certificate for the JARVIS hostname.
#
#   bash deploy/diagnose-https.sh jarvis.example.com
#
# Read-only apart from one repair it can make on its own: re-enabling the site
# file if it is not in the running configuration. Everything else it prints, so
# the answer is in the output rather than in a guess.

set -euo pipefail

readonly SITE_FILE="/etc/nginx/sites-available/jarvis"
readonly SITE_LINK="/etc/nginx/sites-enabled/jarvis"

readonly BOLD=$'\033[1m' CYAN=$'\033[36m' GREEN=$'\033[32m' YELLOW=$'\033[33m' RESET=$'\033[0m'
step() { printf '\n%s== %s%s\n' "$CYAN$BOLD" "$*" "$RESET"; }
info() { printf '    %s\n' "$*"; }
ok()   { printf '%s    + %s%s\n' "$GREEN" "$*" "$RESET"; }
warn() { printf '%s    ! %s%s\n' "$YELLOW" "$*" "$RESET"; }

DOMAIN="${1:-${JARVIS_DOMAIN:-}}"
[[ -n "$DOMAIN" ]] || { echo "Usage: bash $0 <domain>" >&2; exit 1; }
[[ $EUID -eq 0 ]] || { echo "Run as root." >&2; exit 1; }

PUBLIC_IP="$(curl -fsS --max-time 10 https://api.ipify.org 2>/dev/null || hostname -I | awk '{print $1}')"

cert_from() { # host -> subject of the certificate served for $DOMAIN
	echo | timeout 10 openssl s_client -connect "$1:443" -servername "$DOMAIN" 2>/dev/null |
		openssl x509 -noout -subject 2>/dev/null | sed 's/^subject=//'
}

step "certificate served for $DOMAIN"
public_cert="$(cert_from "$PUBLIC_IP" || true)"
loopback_cert="$(cert_from 127.0.0.1 || true)"
info "over $PUBLIC_IP   ${public_cert:-no answer}"
info "over 127.0.0.1    ${loopback_cert:-no answer}"

step "sockets on 80 and 443"
ss -tlnp 2>/dev/null | awk 'NR==1 || /:(80|443) /' | cut -c1-150 || true

step "containers publishing 80 or 443"
docker ps --format '{{.Names}}  {{.Ports}}' 2>/dev/null | grep -E '(:80->|:443->)' || info "none"

step "is the JARVIS site in the running configuration?"
if [[ ! -f "$SITE_FILE" ]]; then
	warn "$SITE_FILE does not exist"
elif [[ ! -L "$SITE_LINK" ]]; then
	warn "$SITE_LINK is missing — the site file exists but is not enabled"
	ln -sfn "$SITE_FILE" "$SITE_LINK"
	if nginx -t 2>/dev/null; then systemctl reload nginx; ok "enabled it and reloaded nginx"; fi
fi
if nginx -T 2>/dev/null | grep -q "server_name $DOMAIN;"; then
	ok "nginx -T contains server_name $DOMAIN"
	nginx -T 2>/dev/null | grep -nE "listen|server_name|ssl_certificate " |
		grep -A4 -B4 "server_name $DOMAIN;" | sed 's/^/        /' || true
else
	warn "nginx -T does NOT contain server_name $DOMAIN — this nginx never sees the site"
fi

step "who owns port 443 by default"
nginx -T 2>/dev/null | grep -nE 'default_server|ssl_certificate .*axentis|ssl_certificate .*live/' |
	sed 's/^/        /' | head -20 || true

step "does nginx.conf include sites-enabled?"
grep -nE '^[[:space:]]*include' /etc/nginx/nginx.conf | sed 's/^/        /' || true

step "plain HTTP through the same name"
code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 --resolve "$DOMAIN:80:$PUBLIC_IP" "http://$DOMAIN/health" || true)"
info "http://$DOMAIN/health -> ${code:-no answer}   (301 = our block, anything else = someone else's)"

printf '\n'
