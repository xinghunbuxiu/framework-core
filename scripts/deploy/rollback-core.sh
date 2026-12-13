#!/usr/bin/env bash
set -Eeuo pipefail

CONFIG_FILE="${FRAMEWORK_CORE_DEPLOY_CONFIG:-/etc/framework/core-deploy.conf}"
if [[ ! -r "$CONFIG_FILE" ]]; then
  echo "ERROR: deployment config is not readable: $CONFIG_FILE" >&2
  exit 2
fi
# shellcheck source=/dev/null
source "$CONFIG_FILE"

: "${FRAMEWORK_CORE_SERVICE:?FRAMEWORK_CORE_SERVICE is required}"
BACKUP_DIR="${FRAMEWORK_CORE_BACKUP_DIR:-/var/backups/framework-core}"

if [[ "$(id -u)" -ne 0 ]]; then
  echo "ERROR: run with sudo." >&2
  exit 2
fi

exec_start="$(systemctl show "$FRAMEWORK_CORE_SERVICE" --property=ExecStart --value)"
current_jar="$(printf '%s' "$exec_start" | grep -oE '/[^ ;"]+\.jar' | head -n1 || true)"
if [[ -z "$current_jar" || "$current_jar" != /* || ! -f "$current_jar" ]]; then
  echo "ERROR: could not safely identify the active JAR from systemd ExecStart." >&2
  exit 2
fi

backup_jar="${1:-}"
if [[ -z "$backup_jar" ]]; then
  backup_jar="$(find "$BACKUP_DIR" -maxdepth 1 -type f -name 'framework-core-*.jar' -printf '%T@ %p\n' | sort -nr | head -n1 | cut -d' ' -f2-)"
fi
if [[ -z "$backup_jar" || ! -s "$backup_jar" ]]; then
  echo "ERROR: provide a valid backup JAR path; no usable backup was found." >&2
  exit 2
fi

read -r -p "Restore $backup_jar to $current_jar and restart $FRAMEWORK_CORE_SERVICE? Type ROLLBACK: " confirmation
if [[ "$confirmation" != "ROLLBACK" ]]; then
  echo "Cancelled."
  exit 1
fi

install -m 0640 "$backup_jar" "${current_jar}.rollback"
mv -f "${current_jar}.rollback" "$current_jar"
systemctl restart "$FRAMEWORK_CORE_SERVICE"
echo "Rollback JAR installed. Run scripts/deploy/health-check.sh to verify service readiness."
