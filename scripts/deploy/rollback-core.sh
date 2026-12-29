#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
CONFIG_FILE="${FRAMEWORK_CORE_DEPLOY_CONFIG:-/etc/framework/core-deploy.conf}"
[[ -r "$CONFIG_FILE" ]] || { echo "ERROR: deployment config is not readable: $CONFIG_FILE" >&2; exit 2; }
# shellcheck source=/dev/null
source "$CONFIG_FILE"
# shellcheck source=core-deploy-manager.sh
source "$SCRIPT_DIR/core-deploy-manager.sh"
source "$SCRIPT_DIR/startup-plugin-artifacts.sh"
manager_require_config

[[ "$(id -u)" -eq 0 ]] || { echo "ERROR: run with sudo." >&2; exit 2; }
current_jar="$(manager_resolve_jar)"
backup_dir="${FRAMEWORK_CORE_BACKUP_DIR:-/var/backups/framework-core}"
backup_jar="${1:-}"
if [[ -z "$backup_jar" ]]; then
  backup_jar="$(find "$backup_dir" -maxdepth 1 -type f -name 'framework-core-*.jar' -printf '%T@ %p\n' | sort -nr | head -n1 | cut -d' ' -f2-)"
fi
[[ -n "$backup_jar" && -s "$backup_jar" ]] || { echo "ERROR: provide a valid backup JAR; no usable backup was found." >&2; exit 2; }

read -r -p "Restore $backup_jar to $current_jar and restart manager '$FRAMEWORK_CORE_MANAGER'? Type ROLLBACK: " confirmation
[[ "$confirmation" == ROLLBACK ]] || { echo "Cancelled."; exit 1; }

new_jar="${current_jar}.rollback"
install -m 0640 "$backup_jar" "$new_jar"
manager_stop
mv -f "$new_jar" "$current_jar"
restore_startup_plugins "$current_jar" "$backup_jar"
if ! manager_start || ! manager_health_check >/dev/null; then
  echo "ERROR: rollback JAR installed but runtime health check failed." >&2
  manager_show_status
  exit 1
fi
echo "ROLLBACK_OK"
echo "Restored: $backup_jar"
echo "JAR: $current_jar"
echo "Manager: $FRAMEWORK_CORE_MANAGER"
