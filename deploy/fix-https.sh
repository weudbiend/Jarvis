#!/usr/bin/env bash
#
# Make nginx hand the JARVIS certificate to the outside world.
#
#   bash deploy/fix-https.sh jarvis.example.com
#
# nginx picks the server block by listen address before it ever looks at the
# hostname: a block listening on 1.2.3.4:443 wins every connection to that
# address, even for a name it does not serve. So on a server where another
# project pinned its listen address, the JARVIS block — listening on the
# wildcard — answers on loopback but never from outside, and a browser gets the
# other project's certificate: ERR_CERT_COMMON_NAME_INVALID.
#
# This adds those same addresses to the JARVIS block, so the hostname decides
# again. No other site file is read or written, and if nginx rejects the result
# the previous file is put back.

set -euo pipefail

readonly SITE_FILE="/etc/nginx/sites-available/jarvis"

readonly BOLD=$'\033[1m' CYAN=$'\033[36m' GREEN=$'\033[32m' YELLOW=$'\033[33m' RED=$'\033[31m' RESET=$'\033[0m'
step() { printf '\n%s==> %s%s\n' "$CYAN$BOLD" "$*" "$RESET"; }
info() { printf '    %s\n' "$*"; }
ok()   { printf '%s    ✓ %s%s\n' "$GREEN" "$*" "$RESET"; }
warn() { printf '%s    ! %s%s\n' "$YELLOW" "$*" "$RESET"; }
die()  { printf '\n%s✗ %s%s\n\n' "$RED$BOLD" "$*" "$RESET" >&2; exit 1; }

DOMAIN="${1:-${JARVIS_DOMAIN:-}}"
[[ $EUID -eq 0 ]] || die "Run as root:  sudo bash $0 $*"
[[ -n "$DOMAIN" ]] || die "Usage: bash $0 <domain>"
[[ -f "$SITE_FILE" ]] || die "$SITE_FILE does not exist — run deploy/add-domain.sh first."

PUBLIC_IP="$(curl -fsS --max-time 10 https://api.ipify.org 2>/dev/null || hostname -I | awk '{print $1}')"

# What a browser is handed right now, asked for over the public address with the
# right SNI — the only question that matters here.
served_name() {
	echo | timeout 10 openssl s_client -connect "$PUBLIC_IP:443" -servername "$DOMAIN" 2>/dev/null |
		openssl x509 -noout -subject 2>/dev/null | sed 's/^subject=//'
}

# Addresses another block already pinned on this port. Wildcards are skipped:
# the JARVIS block already listens on those, and a duplicate breaks nginx.
pinned_addresses() {
	local port="$1"
	nginx -T 2>/dev/null |
		sed -nE "s/^[[:space:]]*listen[[:space:]]+(\[[0-9a-fA-F:]+\]|[0-9]+(\.[0-9]+){3}):$port([[:space:];].*)?$/\1/p" |
		grep -vxE '0\.0\.0\.0|\[::\]|\[::0\]|127\.0\.0\.1|\[::1\]' |
		sort -u
}

step "What this server hands out for $DOMAIN"
before="$(served_name || true)"
if [[ -z "$before" ]]; then
	info "nothing answered on $PUBLIC_IP:443"
elif [[ "$before" == *"$DOMAIN"* ]]; then
	ok "already the right certificate: $before"
	info "If the browser still complains, it cached the old one — reload the page."
	exit 0
else
	warn "a certificate for another site: $before"
fi

step "Giving the JARVIS site the same listen addresses"
backup="$SITE_FILE.bak.$(date -u +%Y%m%d%H%M%S)"
cp "$SITE_FILE" "$backup"

added=0
for port in 443 80; do
	pattern="listen $port ssl;"
	suffix=" ssl"
	if [[ "$port" == 80 ]]; then
		pattern="listen 80;"
		suffix=""
	fi
	grep -qF "    $pattern" "$SITE_FILE" || continue
	while read -r addr; do
		[[ -n "$addr" ]] || continue
		grep -qF "listen $addr:$port" "$SITE_FILE" && continue
		sed -i "0,/^[[:space:]]*$pattern\$/s//&\n    listen $addr:$port$suffix;/" "$SITE_FILE"
		info "added  listen $addr:$port$suffix;"
		added=$((added + 1))
	done < <(pinned_addresses "$port")
done

if [[ $added -eq 0 ]]; then
	rm -f "$backup"
	warn "No other site pins a listen address, so that is not the cause."
	printf '\n    Send me the output of these two:\n\n'
	printf '        nginx -T 2>/dev/null | grep -nE "server_name|listen" | grep -B2 443\n'
	printf '        curl -sv --resolve %s:443:127.0.0.1 https://%s/health 2>&1 | tail -20\n\n' "$DOMAIN" "$DOMAIN"
	exit 1
fi

if ! nginx -t 2>/tmp/nginx-test.log; then
	cat /tmp/nginx-test.log >&2
	cp "$backup" "$SITE_FILE"
	nginx -t >/dev/null 2>&1 && systemctl reload nginx
	die "nginx rejected the change. The previous file is back in place."
fi
systemctl reload nginx
ok "nginx reloaded"

step "Checking again"
after="$(served_name || true)"
if [[ "$after" == *"$DOMAIN"* ]]; then
	ok "the certificate for $DOMAIN is now served: $after"
	if curl -fsS --max-time 10 "https://$DOMAIN/health" >/dev/null 2>&1; then
		ok "https://$DOMAIN/health answers"
	fi
	printf '\n%s%sOpen https://%s in the browser again.%s\n\n' "$GREEN" "$BOLD" "$DOMAIN" "$RESET"
else
	warn "still ${after:-no answer}."
	printf '\n    Send me the output of:\n\n'
	printf '        nginx -T 2>/dev/null | grep -nE "server_name|listen" | grep -B2 443\n\n'
	exit 1
fi
