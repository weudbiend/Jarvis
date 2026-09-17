#!/usr/bin/env bash
#
# Read-only survey of a server that already runs something else.
#
#   curl -fsSL https://raw.githubusercontent.com/weudbiend/Jarvis/main/deploy/survey.sh -o survey.sh
#   sudo bash survey.sh
#
# It changes nothing: no packages, no firewall rules, no containers, no files.
# It answers the questions you need before installing anything alongside a
# running project — which ports are taken, who owns 80 and 443, which
# certificates already exist, and which ports are free for JARVIS.

set -uo pipefail

readonly BOLD=$'\033[1m' CYAN=$'\033[36m' GREEN=$'\033[32m' YELLOW=$'\033[33m' DIM=$'\033[2m' RESET=$'\033[0m'

section() { printf '\n%s━━ %s %s\n' "$CYAN$BOLD" "$*" "$RESET"; }
item()    { printf '   %s\n' "$*"; }
good()    { printf '%s   ✓ %s%s\n' "$GREEN" "$*" "$RESET"; }
note()    { printf '%s   ! %s%s\n' "$YELLOW" "$*" "$RESET"; }
dim()     { printf '%s   %s%s\n' "$DIM" "$*" "$RESET"; }

[[ $EUID -eq 0 ]] || note "Not running as root — process names for other users will be hidden. Prefer: sudo bash $0"

# ---------------------------------------------------------------- machine ----

section "Machine"
if [[ -r /etc/os-release ]]; then
	# shellcheck disable=SC1091
	. /etc/os-release
	item "${PRETTY_NAME:-unknown}  ·  kernel $(uname -r)  ·  $(uname -m)"
fi
item "CPU cores: $(nproc 2>/dev/null || echo '?')"
item "Memory:    $(free -h 2>/dev/null | awk '/^Mem:/ {print $3 " used of " $2}' || echo '?')"
item "Disk:      $(df -h / 2>/dev/null | awk 'NR==2 {print $3 " used of " $2 " (" $5 " full)"}')"

available_kb="$(df -k / 2>/dev/null | awk 'NR==2 {print $4}')"
if [[ -n "$available_kb" && "$available_kb" -lt 5000000 ]]; then
	note "Less than 5 GB free. Building the Go image needs about 2 GB of temporary space."
fi

# ------------------------------------------------------------------ ports ----

# One line per listening socket: "port proto process"
listening_ports() {
	if command -v ss >/dev/null 2>&1; then
		ss -tulpnH 2>/dev/null | awk '
			{
				split($5, a, ":"); port = a[length(a)]
				proto = $1
				process = "?"
				if (match($0, /users:\(\("[^"]+/)) {
					process = substr($0, RSTART + 8, RLENGTH - 8)
					gsub(/"/, "", process)
				}
				print port, proto, process
			}'
	elif command -v netstat >/dev/null 2>&1; then
		netstat -tulpn 2>/dev/null | awk 'NR > 2 {
			split($4, a, ":"); port = a[length(a)]
			split($NF, b, "/"); process = (b[2] != "" ? b[2] : "?")
			print port, $1, process
		}'
	elif command -v lsof >/dev/null 2>&1; then
		lsof -nP -iTCP -sTCP:LISTEN 2>/dev/null | awk 'NR > 1 {
			split($9, a, ":"); print a[length(a)], "tcp", $1
		}'
	fi
}

port_owner() {
	listening_ports | awk -v want="$1" '$1 == want {print $3; exit}'
}

port_in_use() {
	listening_ports | awk -v want="$1" '$1 == want {found = 1} END {exit !found}'
}

section "Ports already in use"
mapfile -t ports_sorted < <(listening_ports | sort -u -k1,1n | awk '{printf "%-8s %-6s %s\n", $1, $2, $3}')
if [[ ${#ports_sorted[@]} -eq 0 ]]; then
	note "Could not read the socket list (install iproute2 for 'ss')."
else
	printf '   %-8s %-6s %s\n' "PORT" "PROTO" "PROCESS"
	printf '   %s\n' "$(printf '%.0s─' {1..44})"
	for line in "${ports_sorted[@]}"; do
		printf '   %s\n' "$line"
	done
fi

# --------------------------------------------------------------- web tier ----

section "Who owns 80 and 443"
web_owner=""
for port in 80 443; do
	owner="$(port_owner "$port")"
	if [[ -n "$owner" ]]; then
		item "port $port → ${BOLD}$owner${RESET}"
		web_owner="${web_owner:-$owner}"
	else
		item "port $port → free"
	fi
done

if [[ -n "$web_owner" ]]; then
	note "A web server is already running. JARVIS must NOT take these ports."
	note "Install it behind that server (proxy mode) — see docs/EXISTING_SERVER.md."
else
	good "Both ports are free: JARVIS can run its own Caddy and handle HTTPS itself."
fi

# ---------------------------------------------------------------- docker -----

section "Docker"
if command -v docker >/dev/null 2>&1; then
	good "docker $(docker --version 2>/dev/null | awk '{print $3}' | tr -d ,)"
	if docker compose version >/dev/null 2>&1; then
		good "compose plugin $(docker compose version --short 2>/dev/null)"
	else
		note "The compose plugin is missing (docker-compose-plugin)."
	fi
	running="$(docker ps --format '{{.Names}}\t{{.Image}}\t{{.Ports}}' 2>/dev/null)"
	if [[ -n "$running" ]]; then
		item "Running containers — leave these alone:"
		printf '%s\n' "$running" | while IFS=$'\t' read -r name image port_map; do
			printf '     %-22s %-28s %s\n' "$name" "${image:0:28}" "${port_map:-—}"
		done
		if docker ps --format '{{.Names}}' | grep -qx 'jarvis-.*'; then
			note "Something named jarvis-* is already running — a previous install?"
		fi
	else
		item "No containers are running."
	fi
	networks="$(docker network ls --format '{{.Name}}' 2>/dev/null | grep -v '^\(bridge\|host\|none\)$' | tr '\n' ' ')"
	[[ -n "$networks" ]] && dim "networks: $networks"
else
	item "Docker is not installed — the installer will add it."
fi

# --------------------------------------------------------- certificates ------

section "Existing TLS certificates"
found_certs=false
if [[ -d /etc/letsencrypt/live ]]; then
	while IFS= read -r dir; do
		name="$(basename "$dir")"
		[[ "$name" == "live" ]] && continue
		expiry="?"
		if [[ -f "$dir/cert.pem" ]] && command -v openssl >/dev/null; then
			expiry="$(openssl x509 -enddate -noout -in "$dir/cert.pem" 2>/dev/null | cut -d= -f2)"
		fi
		item "Let's Encrypt: ${BOLD}$name${RESET}  (until $expiry)"
		found_certs=true
	done < <(find /etc/letsencrypt/live -maxdepth 1 -type d 2>/dev/null)
fi
for caddy_data in /var/lib/caddy/.local/share/caddy /root/.local/share/caddy; do
	if [[ -d "$caddy_data/certificates" ]]; then
		item "Caddy manages certificates in $caddy_data"
		found_certs=true
	fi
done
$found_certs || item "None found."

if $found_certs; then
	note "Those renew through whatever already manages them. Do not run a second"
	note "ACME client on ports 80/443 — two clients competing will break renewals."
fi

# ------------------------------------------------------------------ nginx ----

section "Reverse proxy configuration"
proxy_found=false
if [[ -d /etc/nginx ]]; then
	proxy_found=true
	item "nginx is installed"
	mapfile -t sites < <(find /etc/nginx/sites-enabled /etc/nginx/conf.d -type f -o -type l 2>/dev/null)
	for site in "${sites[@]}"; do
		names="$(grep -hE '^\s*server_name' "$site" 2>/dev/null | head -2 | sed 's/^\s*server_name\s*//;s/;//' | tr '\n' ' ')"
		[[ -n "$names" ]] && printf '     %-38s %s\n' "$(basename "$site")" "$names"
	done
	dim "add a new site as a file in /etc/nginx/sites-available and symlink it"
fi
if [[ -d /etc/apache2 ]]; then
	proxy_found=true
	item "Apache is installed (/etc/apache2)"
fi
if [[ -f /etc/caddy/Caddyfile ]]; then
	proxy_found=true
	item "Caddy is installed (/etc/caddy/Caddyfile)"
fi
$proxy_found || item "No nginx, Apache or system Caddy configuration found."

# --------------------------------------------------------------- firewall ----

section "Firewall"
if command -v ufw >/dev/null 2>&1; then
	status="$(ufw status 2>/dev/null | head -1)"
	item "ufw: ${status:-unknown}"
	if [[ "$status" == *active* ]]; then
		ufw status numbered 2>/dev/null | sed -n '4,12p' | sed 's/^/     /'
	else
		note "ufw is installed but inactive. Do not enable it blindly — turning it on"
		note "closes every port that is not allowed, including your other projects."
	fi
else
	item "ufw is not installed."
fi
if command -v iptables >/dev/null 2>&1; then
	rule_count="$(iptables -S 2>/dev/null | wc -l)"
	[[ "$rule_count" -gt 3 ]] && dim "iptables has $rule_count rules (something manages them — possibly Docker)"
fi

# ------------------------------------------------------------- free ports ----

section "Suggested free ports for JARVIS"
suggest_free() {
	local start="$1" end="$2" count="$3" found=0
	for (( candidate = start; candidate <= end; candidate++ )); do
		if ! port_in_use "$candidate"; then
			echo "$candidate"
			(( found++ ))
			[[ $found -ge $count ]] && return
		fi
	done
}
mapfile -t free_ports < <(suggest_free 8100 8199 3)
if [[ ${#free_ports[@]} -gt 0 ]]; then
	good "backend  → ${BOLD}${free_ports[0]}${RESET}  (bound to 127.0.0.1 only, never exposed)"
	[[ -n "${free_ports[1]:-}" ]] && dim "spare: ${free_ports[1]} ${free_ports[2]:-}"
else
	note "Nothing free in 8100-8199 — pick a port yourself."
fi
item "PostgreSQL and Redis need no port at all: they stay on the container network."

# ----------------------------------------------------------------- verdict ---

section "What to do next"

# Run from a clone and the installer is at deploy/install.sh; downloaded on its
# own it sits next to you. Print the path that actually exists.
script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [[ -f "$script_dir/install.sh" && -d "$script_dir/../.git" ]]; then
	installer="bash deploy/install.sh"
elif [[ -f "$script_dir/install.sh" ]]; then
	installer="bash $script_dir/install.sh"
else
	installer="bash install.sh"
fi
if [[ -n "$web_owner" ]]; then
	cat <<NEXT
   This server already serves the web on ports 80/443 with ${BOLD}$web_owner${RESET}.
   Install JARVIS in ${BOLD}proxy mode${RESET}: it binds only 127.0.0.1:${free_ports[0]:-8100},
   touches no existing port, and your current web server forwards a hostname to
   it later — reusing the certificate machinery you already have.

       JARVIS_MODE=proxy JARVIS_BIND_PORT=${free_ports[0]:-8100} $installer

NEXT
else
	cat <<NEXT
   Ports 80 and 443 are free, so JARVIS can manage HTTPS itself:

       $installer

NEXT
fi
item "Nothing on this server was changed by this script."
