#!/usr/bin/env bash
#
# Make nginx hand the JARVIS certificate to the outside world.
#
#   bash deploy/fix-https.sh jarvis.example.com
#
# Two things can make a browser get another site's certificate even though the
# JARVIS server block is in the configuration and its certificate is valid:
#
#   1. Another project pinned its listen address. nginx picks the server block
#      by listen address before it looks at the hostname, so a block listening
#      on 1.2.3.4:443 wins every connection to that address, even for a name it
#      does not serve.
#
#   2. Two nginx master processes are running. A binary upgrade (the USR2 signal
#      package upgrades use) starts a new master that inherits the listening
#      sockets while the old one keeps running. Both accept connections, but
#      only the one systemctl talks to has been reloaded with the new site, so
#      the answer depends on which master took the connection.
#
# This finds which it is and repairs it. Other projects keep serving throughout:
# case 1 only adds listen lines to the JARVIS file, and case 2 asks the stale
# master to finish its connections and exit, which is the documented end of a
# binary upgrade rather than a restart.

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

# The subject of the certificate handed out for $DOMAIN, asked over one address.
served_name() {
	echo | timeout 10 openssl s_client -connect "${1:-$PUBLIC_IP}:443" -servername "$DOMAIN" 2>/dev/null |
		openssl x509 -noout -subject 2>/dev/null | sed 's/^subject=//'
}

# How many of ten connections get the right certificate. Anything between 1 and
# 9 means two listeners share the port and only one of them knows the site.
sample_correct() {
	local hits=0 subject
	for _ in $(seq 1 10); do
		subject="$(served_name "$1" || true)"
		[[ "$subject" == *"$DOMAIN"* ]] && hits=$((hits + 1))
	done
	printf '%s' "$hits"
}

# Addresses another block pinned on this port. Wildcards are skipped: the JARVIS
# block already listens on those and a duplicate listen breaks nginx.
pinned_addresses() {
	local port="$1"
	nginx -T 2>/dev/null |
		sed -nE "s/^[[:space:]]*listen[[:space:]]+(\[[0-9a-fA-F:]+\]|[0-9]+(\.[0-9]+){3}):$port([[:space:];].*)?$/\1/p" |
		grep -vxE '0\.0\.0\.0|\[::\]|\[::0\]|127\.0\.0\.1|\[::1\]' |
		sort -u
}

# Master processes, one pid per line. A master's command line says so; workers
# and cache managers say something else.
nginx_masters() {
	ps -eo pid,args 2>/dev/null | awk '/nginx: master process/ && !/awk/ {print $1}' | sort -un
}

running_master() {
	local f
	for f in /run/nginx.pid /var/run/nginx.pid; do
		[[ -r "$f" ]] && { tr -d '[:space:]' < "$f"; return; }
	done
}

# ------------------------------------------------------------- diagnosis ----

step "What this server hands out for $DOMAIN"
hits="$(sample_correct "$PUBLIC_IP")"
info "$hits of 10 connections got the certificate for $DOMAIN"
subject="$(served_name "$PUBLIC_IP" || true)"
if [[ $hits -eq 10 ]]; then
	ok "already correct: ${subject:-$DOMAIN}"
	info "If the browser still complains it cached the old one — reload the page."
	exit 0
fi
[[ -n "$subject" ]] && info "one of them was: $subject"

repaired=0

# ---------------------------------------------- cause 2: a stale master ----

step "Looking for a second nginx master process"
mapfile -t masters < <(nginx_masters)
current="$(running_master || true)"
info "masters running: ${masters[*]:-none}"
info "the one systemctl manages: ${current:-unknown}"
[[ -e /run/nginx.pid.oldbin ]] && info "/run/nginx.pid.oldbin exists — an unfinished binary upgrade"

if [[ ${#masters[@]} -gt 1 ]]; then
	if [[ -z "$current" ]]; then
		warn "cannot tell which master systemctl manages — leaving all of them alone."
	elif ! nginx -T 2>/dev/null | grep -q "server_name $DOMAIN;"; then
		warn "the managed master does not serve $DOMAIN either — run deploy/add-domain.sh first."
	else
		for pid in "${masters[@]}"; do
			[[ "$pid" == "$current" ]] && continue
			info "asking master $pid to finish its connections and exit"
			kill -s QUIT "$pid" 2>/dev/null || warn "could not signal $pid"
			repaired=1
		done
		for _ in $(seq 1 15); do
			mapfile -t masters < <(nginx_masters)
			[[ ${#masters[@]} -le 1 ]] && break
			sleep 1
		done
		if [[ ${#masters[@]} -le 1 ]]; then
			ok "one master left: ${masters[*]:-$current}"
		else
			warn "still running: ${masters[*]} — they may still be serving open connections."
		fi
	fi
else
	info "only one master — that is not the cause"
fi

# -------------------------------------------- cause 1: a pinned address ----

if [[ $repaired -eq 0 ]]; then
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
		info "no other site pins a listen address either"
		# nginx -T reads the files on disk, which says nothing about what the
		# running master actually loaded. A reload costs nothing and rules that
		# out; it is graceful, so the other sites do not drop a connection.
		info "reloading nginx in case the running configuration is older than the files"
		systemctl reload nginx || warn "systemctl reload nginx failed"
	else
		if ! nginx -t 2>/tmp/nginx-test.log; then
			cat /tmp/nginx-test.log >&2
			cp "$backup" "$SITE_FILE"
			nginx -t >/dev/null 2>&1 && systemctl reload nginx
			die "nginx rejected the change. The previous file is back in place."
		fi
		systemctl reload nginx
		ok "nginx reloaded"
		repaired=1
	fi
fi

# --------------------------------------------------------------- verdict ----

step "Checking again"
hits="$(sample_correct "$PUBLIC_IP")"
subject="$(served_name "$PUBLIC_IP" || true)"
if [[ $hits -eq 10 ]]; then
	ok "every connection now gets the certificate for $DOMAIN"
	curl -fsS --max-time 10 "https://$DOMAIN/health" >/dev/null 2>&1 &&
		ok "https://$DOMAIN/health answers"
	printf '\n%s%sOpen https://%s in the browser again.%s\n\n' "$GREEN" "$BOLD" "$DOMAIN" "$RESET"
elif [[ $hits -gt 0 ]]; then
	warn "$hits of 10 — something is still sharing port 443."
	info "Open connections keep a stale master alive; wait a minute and run this again."
	exit 1
else
	warn "still ${subject:-no answer}."
	if [[ $repaired -eq 0 ]]; then
		printf '\n    Neither cause applies. Send me the output of:\n\n'
		printf '        ps -eo pid,ppid,etimes,args | grep "[n]ginx"\n'
		printf '        nginx -T 2>/dev/null | grep -nE "server_name|listen .*443"\n\n'
	fi
	exit 1
fi
