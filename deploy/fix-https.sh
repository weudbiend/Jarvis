#!/usr/bin/env bash
#
# Make nginx hand the JARVIS certificate to the outside world.
#
#   bash deploy/fix-https.sh jarvis.example.com            # diagnose and repair
#   bash deploy/fix-https.sh jarvis.example.com --dry-run  # only say what it would do
#
# Two things can make a browser get another site's certificate even though the
# JARVIS server block is in the configuration and its certificate is valid:
#
#   1. Another project pinned its listen address. nginx picks the server block
#      by listen address before it looks at the hostname, so a block listening
#      on 1.2.3.4:443 wins every connection to that address, even for a name it
#      does not serve.
#
#   2. A process from an older generation still holds the listening socket. A
#      binary upgrade (the USR2 signal package upgrades use) leaves the previous
#      master running with the sockets inherited; it keeps accepting
#      connections, and it has never seen the new site. nginx -T and systemctl
#      only ever talk to the current one, so both look perfectly healthy.
#
# Only processes that actually hold the listening socket are ever signalled, and
# only when they are host processes outside the nginx unit. Anything running in
# a container belongs to another project and is left alone — listing processes
# with ps is not enough to tell the difference, because a container's processes
# are visible on the host too.

set -euo pipefail

readonly SITE_FILE="/etc/nginx/sites-available/jarvis"

readonly BOLD=$'\033[1m' CYAN=$'\033[36m' GREEN=$'\033[32m' YELLOW=$'\033[33m' RED=$'\033[31m' RESET=$'\033[0m'
step() { printf '\n%s==> %s%s\n' "$CYAN$BOLD" "$*" "$RESET"; }
info() { printf '    %s\n' "$*"; }
ok()   { printf '%s    ✓ %s%s\n' "$GREEN" "$*" "$RESET"; }
warn() { printf '%s    ! %s%s\n' "$YELLOW" "$*" "$RESET"; }
die()  { printf '\n%s✗ %s%s\n\n' "$RED$BOLD" "$*" "$RESET" >&2; exit 1; }

DOMAIN=""
DRY_RUN=0
for arg in "$@"; do
	case "$arg" in
	--dry-run) DRY_RUN=1 ;;
	*) [[ -z "$DOMAIN" ]] && DOMAIN="$arg" ;;
	esac
done
DOMAIN="${DOMAIN:-${JARVIS_DOMAIN:-}}"

[[ $EUID -eq 0 ]] || die "Run as root:  sudo bash $0 $*"
[[ -n "$DOMAIN" ]] || die "Usage: bash $0 <domain> [--dry-run]"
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

# The pids actually holding a listening socket on this port. This is the only
# list worth acting on: a process that does not hold the socket cannot be
# answering, however much its command line looks like nginx.
socket_holders() {
	ss -tlnpH "sport = :$1" 2>/dev/null |
		grep -oE 'pid=[0-9]+' | cut -d= -f2 | sort -un
}

# A container's processes are visible on the host, so the cgroup is what tells
# host from container. Empty means the host.
container_of() {
	local line
	line="$(tr '\0' ' ' < "/proc/$1/cgroup" 2>/dev/null || true)"
	case "$line" in
	*docker* | *containerd* | *kubepods* | *libpod*) printf 'container' ;;
	*) printf '' ;;
	esac
}

# The pids systemd counts as part of the nginx unit.
service_pids() {
	local f
	for f in /sys/fs/cgroup/system.slice/nginx.service/cgroup.procs \
		/sys/fs/cgroup/systemd/system.slice/nginx.service/cgroup.procs; do
		[[ -r "$f" ]] && { cat "$f"; return; }
	done
	systemctl show -p MainPID --value nginx 2>/dev/null || true
}

describe() {
	local pid="$1" where
	where="$(container_of "$pid")"
	printf '%s  %-10s %s\n' "$pid" "${where:-host}" \
		"$(tr '\0' ' ' < "/proc/$pid/cmdline" 2>/dev/null | cut -c1-60)"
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

step "Who holds port 443"
mapfile -t holders < <(socket_holders 443)
[[ ${#holders[@]} -gt 0 ]] || die "Nothing holds port 443 — is nginx running?"
mapfile -t unit_pids < <(service_pids)
unit_list=" ${unit_pids[*]} "
for pid in "${holders[@]}"; do
	mark="  "
	[[ "$unit_list" == *" $pid "* ]] && mark="* "
	printf '    %s%s\n' "$mark" "$(describe "$pid")"
done
info ""
info "* = part of the nginx.service unit, the one systemctl reloads"

# Stale holders: on the host, outside the unit. Container processes belong to
# other projects and are never touched.
stale=()
for pid in "${holders[@]}"; do
	[[ "$unit_list" == *" $pid "* ]] && continue
	[[ -n "$(container_of "$pid")" ]] && continue
	stale+=("$pid")
done

repaired=0

if [[ ${#stale[@]} -gt 0 ]]; then
	step "Retiring the host processes that hold 443 outside the nginx unit"
	if ! nginx -T 2>/dev/null | grep -q "server_name $DOMAIN;"; then
		die "The current configuration does not serve $DOMAIN — run deploy/add-domain.sh first."
	fi
	for pid in "${stale[@]}"; do
		if [[ $DRY_RUN -eq 1 ]]; then
			info "would ask $pid to finish its connections and exit"
			continue
		fi
		info "asking $pid to finish its connections and exit"
		kill -s QUIT "$pid" 2>/dev/null || warn "could not signal $pid"
		repaired=1
	done
	if [[ $DRY_RUN -eq 0 ]]; then
		for _ in $(seq 1 20); do
			mapfile -t holders < <(socket_holders 443)
			left=0
			for pid in "${holders[@]}"; do
				printf '%s\n' "${stale[@]}" | grep -qx "$pid" && left=$((left + 1))
			done
			[[ $left -eq 0 ]] && break
			sleep 1
		done
		if [[ $left -eq 0 ]]; then
			ok "they released the socket"
		else
			warn "$left still holding it — they may be serving open connections"
		fi
	fi
else
	info ""
	info "Every holder is either the nginx unit or a container — no stale host process."
fi

# -------------------------------------------- cause 1: a pinned address ----

if [[ $repaired -eq 0 && $DRY_RUN -eq 0 ]]; then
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
		# running process loaded. A reload costs nothing and rules that out; it
		# is graceful, so the other sites do not drop a connection.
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

[[ $DRY_RUN -eq 1 ]] && { printf '\n    Dry run — nothing was changed.\n\n'; exit 0; }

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
	info "Open connections keep a retired process alive; wait a minute and run this again."
	exit 1
else
	warn "still ${subject:-no answer}."
	printf '\n    A full restart of the nginx unit is the remaining step. It drops\n'
	printf '    connections for every site on this server for about a second:\n\n'
	printf '        systemctl restart nginx && bash deploy/fix-https.sh %s\n\n' "$DOMAIN"
	exit 1
fi
