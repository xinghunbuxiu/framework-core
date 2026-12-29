#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(git -C "$SCRIPT_DIR/../.." rev-parse --show-toplevel 2>/dev/null)" || {
  echo "ERROR: script must be inside a Framework Core Git checkout." >&2; exit 2;
}
cd "$ROOT"
CONFIG_FILE="${FRAMEWORK_CORE_DEPLOY_CONFIG:-/etc/framework/core-deploy.conf}"
[[ -r "$CONFIG_FILE" ]] || { echo "ERROR: deployment config is not readable: $CONFIG_FILE" >&2; exit 2; }
# shellcheck source=/dev/null
source "$CONFIG_FILE"
# shellcheck source=core-deploy-manager.sh
source "$SCRIPT_DIR/core-deploy-manager.sh"
source "$SCRIPT_DIR/startup-plugin-artifacts.sh"
manager_require_config

if [[ "$(id -u)" -ne 0 ]]; then
  echo "ERROR: run with sudo to replace the JAR and manage the configured runtime." >&2; exit 2
fi
command -v git >/dev/null
command -v mvn >/dev/null
[[ "$(git branch --show-current)" == "main" ]] || { echo "ERROR: deployment checkout must be on main." >&2; exit 2; }
# Refuse tracked modifications only. Untracked build outputs (target/, logs/) are normal on deploy hosts.
if [[ -n "$(git status --porcelain --untracked-files=no)" ]]; then
  echo "ERROR: Git checkout has local modifications to tracked files; refusing to overwrite them." >&2
  git status --short --untracked-files=no >&2
  exit 2
fi

current_jar="$(manager_resolve_jar)"
manager_is_active || { echo "ERROR: target runtime is not active; inspect it before deploying." >&2; manager_show_status; exit 2; }

read -r -p "Confirm a PostgreSQL backup has completed. Type DB_BACKUP_DONE: " confirmation
[[ "$confirmation" == "DB_BACKUP_DONE" ]] || { echo "Cancelled: database backup confirmation was not provided." >&2; exit 1; }

timestamp="$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$FRAMEWORK_CORE_BACKUP_DIR" "$(dirname "$current_jar")"
chmod 750 "$FRAMEWORK_CORE_BACKUP_DIR"
backup_jar="$FRAMEWORK_CORE_BACKUP_DIR/framework-core-$timestamp.jar"
# Backup the currently running artifact BEFORE mvn clean, especially when deploy JAR == build target.
install -m 0640 "$current_jar" "$backup_jar"
backup_startup_plugins "$current_jar" "$backup_jar"
echo "Backed up current JAR to $backup_jar"

git fetch origin main
git pull --ff-only origin main
TARGET_JAR="$ROOT/framework-core/target/framework-core-0.1.0-SNAPSHOT.jar"
AUTH_JAR="$ROOT/framework-plugin-auth/target/framework-plugin-auth-0.1.0-SNAPSHOT.jar"
startup_dir="$(startup_plugin_directory "$current_jar")"
target_real="$(manager_canonicalize_jar_path "$TARGET_JAR")"
current_real="$(manager_canonicalize_jar_path "$current_jar")"
echo "Building Framework Core from $(git rev-parse HEAD)"
# Skip tests on deploy hosts: CI already verified main; -pl framework-core -am
# does not package sibling plugin modules required by HostInstallPostgresTest.
if ! mvn -pl framework-core,framework-plugin-auth -am clean package -DskipTests; then
  echo "ERROR: Maven build failed." >&2
  if [[ "$target_real" == "$current_real" ]]; then
    echo "Restoring the running JAR removed by the clean build." >&2
    install -m 0640 "$backup_jar" "${current_jar}.restore"
    mv -f "${current_jar}.restore" "$current_jar"
    restore_startup_plugins "$current_jar" "$backup_jar"
  fi
  exit 1
fi
if [[ ! -s "$TARGET_JAR" || ! -s "$AUTH_JAR" ]]; then
  echo "ERROR: expected build artifact missing: $TARGET_JAR" >&2
  if [[ "$target_real" == "$current_real" ]]; then
    echo "Restoring the running JAR because the build target is empty or missing." >&2
    install -m 0640 "$backup_jar" "${current_jar}.restore"
    mv -f "${current_jar}.restore" "$current_jar"
    restore_startup_plugins "$current_jar" "$backup_jar"
  fi
  exit 1
fi

if ! manager_stop; then
  echo "ERROR: could not safely stop the current runtime; retaining previous startup plugins." >&2
  install -m 0640 "$backup_jar" "${current_jar}.restore"
  mv -f "${current_jar}.restore" "$current_jar"
  restore_startup_plugins "$current_jar" "$backup_jar"
  exit 1
fi

if [[ "$target_real" != "$current_real" ]]; then
  new_jar="${current_jar}.new"
  install -m 0640 "$TARGET_JAR" "$new_jar"
  mv -f "$new_jar" "$current_jar"
else
  # Deploy path is the Maven target path; clean package already wrote the new artifact in place.
  echo "Deploy JAR path is the build target; using built artifact in place."
fi

mkdir -p "$startup_dir"
if ! install -m 0640 "$AUTH_JAR" "$startup_dir/framework-plugin-auth.jar.new" \
   || ! mv -f "$startup_dir/framework-plugin-auth.jar.new" "$startup_dir/framework-plugin-auth.jar"; then
  echo "ERROR: startup plugin installation failed; restoring the previous artifact pair." >&2
  install -m 0640 "$backup_jar" "${current_jar}.restore"
  mv -f "${current_jar}.restore" "$current_jar"
  restore_startup_plugins "$current_jar" "$backup_jar"
  manager_start || true
  exit 1
fi

if ! manager_start || ! manager_health_check >/dev/null; then
  echo "ERROR: deployment failed; restoring previous JAR and restarting." >&2
  manager_stop || true
  install -m 0640 "$backup_jar" "${current_jar}.restore"
  mv -f "${current_jar}.restore" "$current_jar"
  restore_startup_plugins "$current_jar" "$backup_jar"
  if manager_start; then manager_health_check >/dev/null || true; fi
  manager_show_status
  exit 1
fi

health_code="$(manager_health_check)"
echo "DEPLOYMENT_OK"
echo "Commit: $(git rev-parse HEAD)"
echo "JAR: $current_jar"
echo "Backup: $backup_jar"
echo "Manager: $FRAMEWORK_CORE_MANAGER"
[[ "$FRAMEWORK_CORE_MANAGER" == systemd ]] && echo "Service: $FRAMEWORK_CORE_SERVICE"
echo "Health: HTTP $health_code"
echo "Database migrations: application-managed by Flyway at startup; inspect runtime logs for migration result."
