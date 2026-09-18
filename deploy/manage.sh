#!/usr/bin/env bash
#
# Day-to-day operation of an installed JARVIS backend.
# Installed as jarvis-status / jarvis-logs / jarvis-update / jarvis-backup.

set -euo pipefail

readonly INSTALL_DIR="${JARVIS_INSTALL_DIR:-/opt/jarvis}"
readonly ENV_FILE="$INSTALL_DIR/deploy/.env"
readonly COMPOSE_FILE="$INSTALL_DIR/deploy/docker-compose.prod.yml"
readonly BACKUP_DIR="${JARVIS_BACKUP_DIR:-/var/backups/jarvis}"

readonly BOLD=$'\033[1m' GREEN=$'\033[32m' RED=$'\033[31m' RESET=$'\033[0m'

[[ -f "$ENV_FILE" ]] || { echo "No installation found at $INSTALL_DIR" >&2; exit 1; }

compose() { docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" "$@"; }

address()   { sed -n 's/^JARVIS_SITE_ADDRESS=//p' "$ENV_FILE" | head -1; }
bind_port() { sed -n 's/^JARVIS_BIND_PORT=//p' "$ENV_FILE" | head -1; }

# Behind an existing web server there is no public HTTPS of our own yet, so the
# health check goes to the loopback port the backend actually listens on.
is_proxy_mode() { grep -q '^JARVIS_MODE=proxy' "$ENV_FILE"; }

health_url() {
	if is_proxy_mode; then
		echo "http://127.0.0.1:$(bind_port)/health"
	else
		echo "https://$(address)/health"
	fi
}

# Without a domain the certificate comes from Caddy'"'"'s own CA, which this machine
# does not trust — so the health check allows it rather than reporting a false
# failure.
is_ip_mode() { grep -q '^JARVIS_CADDYFILE=Caddyfile.ip' "$ENV_FILE"; }

case "${1:-status}" in

status)
	compose ps
	printf '\n'
	url="$(health_url)"
	check=(-fsS --max-time 8)
	is_ip_mode && check+=(-k)
	if curl "${check[@]}" "$url" >/dev/null 2>&1; then
		printf '%s✓ %s answers%s\n' "$GREEN" "$url" "$RESET"
	else
		printf '%s✗ %s does not answer — try: jarvis-logs%s\n' "$RED" "$url" "$RESET"
	fi
	# Certificate expiry: the one thing that breaks a working server silently.
	# In proxy mode the certificate belongs to the web server in front, not to us.
	if ! is_proxy_mode && command -v openssl >/dev/null; then
		expiry="$(echo | openssl s_client -servername "$(address)" -connect "$(address)":443 2>/dev/null \
			| openssl x509 -noout -enddate 2>/dev/null | cut -d= -f2)"
		[[ -n "$expiry" ]] && printf '  certificate valid until %s\n' "$expiry"
	fi
	;;

logs)
	shift || true
	compose logs --tail "${1:-200}" -f
	;;

update)
	echo "${BOLD}Backing up first...${RESET}"
	bash "$0" backup

	# Everything below exists because this command used to print
	# "✓ updated to <sha>" whether or not anything had moved. It rebuilt the
	# same source, Docker served every layer from cache, and the operator was
	# told the update had worked — while the app kept talking to a server
	# running week-old code. An update command that cannot fail visibly is
	# worse than no update command.
	before="$(git -C "$INSTALL_DIR" rev-parse HEAD)"
	branch="$(git -C "$INSTALL_DIR" rev-parse --abbrev-ref HEAD)"

	if [[ "$branch" == "HEAD" ]]; then
		printf '%s✗ %s is not on a branch (detached HEAD).%s\n' "$RED" "$INSTALL_DIR" "$RESET"
		echo "  Put it back on one:  git -C $INSTALL_DIR checkout main"
		exit 1
	fi

	# Not --quiet: when a fetch fails on credentials or the network, that
	# message is the whole diagnosis.
	if ! git -C "$INSTALL_DIR" fetch origin "$branch"; then
		printf '%s✗ could not fetch from origin — see the error above%s\n' "$RED" "$RESET"
		echo "  remote: $(git -C "$INSTALL_DIR" remote get-url origin 2>/dev/null || echo unknown)"
		exit 1
	fi

	remote="$(git -C "$INSTALL_DIR" rev-parse "origin/$branch")"
	git -C "$INSTALL_DIR" reset --hard --quiet "origin/$branch"
	after="$(git -C "$INSTALL_DIR" rev-parse HEAD)"

	if [[ "$after" != "$remote" ]]; then
		printf '%s✗ checkout did not land on origin/%s%s\n' "$RED" "$branch" "$RESET"
		exit 1
	fi

	if [[ "$before" == "$after" ]]; then
		printf '%salready at %s on %s — origin has nothing newer%s\n' \
			"$BOLD" "$(git -C "$INSTALL_DIR" rev-parse --short HEAD)" "$branch" "$RESET"
		echo "  remote: $(git -C "$INSTALL_DIR" remote get-url origin)"
		echo "  If GitHub has newer commits than this, the clone is pointed"
		echo "  somewhere else — check the remote and the branch above."
	else
		printf '%s%s..%s on %s%s\n' "$BOLD" \
			"$(git -C "$INSTALL_DIR" rev-parse --short "$before")" \
			"$(git -C "$INSTALL_DIR" rev-parse --short "$after")" "$branch" "$RESET"
	fi

	compose up -d --build
	printf '%s✓ running %s%s\n' "$GREEN" "$(git -C "$INSTALL_DIR" rev-parse --short HEAD)" "$RESET"
	;;

backup)
	mkdir -p "$BACKUP_DIR"
	stamp="$(date -u '+%Y%m%d-%H%M%S')"
	target="$BACKUP_DIR/jarvis-$stamp.sql.gz"
	compose exec -T postgres pg_dump -U jarvis jarvis | gzip > "$target"
	chmod 600 "$target"
	printf '%s✓ %s (%s)%s\n' "$GREEN" "$target" "$(du -h "$target" | cut -f1)" "$RESET"
	# Keep a fortnight; deleting older dumps is the only thing that stops the
	# disk filling up silently.
	find "$BACKUP_DIR" -name 'jarvis-*.sql.gz' -mtime +14 -delete
	;;

restore)
	dump="${2:-}"
	[[ -f "$dump" ]] || { echo "Usage: jarvis-restore /var/backups/jarvis/jarvis-....sql.gz" >&2; exit 1; }
	read -r -p "This overwrites the current database. Type RESTORE to continue: " confirm
	[[ "$confirm" == "RESTORE" ]] || { echo "Cancelled."; exit 1; }
	gunzip -c "$dump" | compose exec -T postgres psql -U jarvis -d jarvis
	printf '%s✓ restored from %s%s\n' "$GREEN" "$dump" "$RESET"
	;;

*)
	cat <<USAGE
Usage: jarvis-<command>

  jarvis-status    containers, health check and certificate expiry
  jarvis-logs [n]  follow the last n lines (default 200)
  jarvis-update    back up, pull the latest code, rebuild and restart
  jarvis-backup    dump the database to $BACKUP_DIR (keeps 14 days)

  bash $0 restore <file.sql.gz>   restore a dump (asks for confirmation)
USAGE
	exit 1
	;;
esac
