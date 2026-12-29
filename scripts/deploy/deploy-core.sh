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
deployment_restore_core=false
[[ "$target_real" != "$current_real" ]] || deployment_restore_core=true
deployment_restore_plugins=false
deployment_restart_required=false
deployment_succeeded=false
new_jar="${current_jar}.new"
new_auth_jar="$startup_dir/framework-plugin-auth.jar.new"

restore_deployment_core() {
  install -m 0640 "$backup_jar" "${current_jar}.restore" \
    && mv -f "${current_jar}.restore" "$current_jar"
}

# EXIT also covers failed copies, directory creation, renames and explicit exits.
# Never replace artifacts if the runtime cannot first be confirmed stopped.
finish_deployment() {
  local result=$? recovery_ok=true
  trap - EXIT
  if (( result != 0 )) && ! $deployment_succeeded; then
    echo "ERROR: deployment failed; recovering the previous release." >&2
    if $deployment_restart_required && ! manager_stop; then
      echo "ERROR: cannot confirm runtime stopped; artifacts were not restored. Manual recovery is required." >&2
      recovery_ok=false
    fi
    if $recovery_ok; then
      if $deployment_restore_core && ! restore_deployment_core; then
        echo "ERROR: previous Core JAR could not be restored." >&2
        recovery_ok=false
      fi
      if $deployment_restore_plugins && ! restore_startup_plugins "$current_jar" "$backup_jar"; then
        echo "ERROR: previous startup plugins could not be restored." >&2
        recovery_ok=false
      fi
      if $deployment_restart_required && $recovery_ok; then
        if ! manager_start || ! manager_health_check >/dev/null; then
          echo "ERROR: previous release failed to restart or pass health validation. Manual recovery is required." >&2
        fi
      fi
    fi
    manager_show_status || true
  fi
  rm -f "$new_jar" "$new_auth_jar" || echo "ERROR: candidate artifact cleanup failed." >&2
  exit "$result"
}
trap finish_deployment EXIT

# CI verifies the full reactor; deployment builds only the paired runtime artifacts.
mvn -pl framework-core,framework-plugin-auth -am clean package -DskipTests
[[ -s "$TARGET_JAR" && -s "$AUTH_JAR" ]] || {
  echo "ERROR: expected Core or authentication build artifact is missing." >&2; exit 1;
}

# Prepare both files on their destination filesystems while the old runtime is still active.
install -m 0640 "$TARGET_JAR" "$new_jar"
mkdir -p "$startup_dir"
install -m 0640 "$AUTH_JAR" "$new_auth_jar"
if $deployment_restore_core; then
  # A deployment may run directly from Maven's target directory. Retain the built candidate,
  # then put the previous JAR back until the runtime has been stopped successfully.
  restore_deployment_core
  deployment_restore_core=false
fi

deployment_restart_required=true
manager_stop
deployment_restore_core=true
mv -f "$new_jar" "$current_jar"
deployment_restore_plugins=true
mv -f "$new_auth_jar" "$startup_dir/framework-plugin-auth.jar"
manager_start
health_code="$(manager_health_check)"
deployment_succeeded=true
echo "DEPLOYMENT_OK"
echo "Commit: $(git rev-parse HEAD)"
echo "JAR: $current_jar"
echo "Backup: $backup_jar"
echo "Manager: $FRAMEWORK_CORE_MANAGER"
[[ "$FRAMEWORK_CORE_MANAGER" == systemd ]] && echo "Service: $FRAMEWORK_CORE_SERVICE"
echo "Health: HTTP $health_code"
echo "Database migrations: application-managed by Flyway at startup; inspect runtime logs for migration result."
