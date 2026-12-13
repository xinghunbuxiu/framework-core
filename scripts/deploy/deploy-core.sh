#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(git rev-parse --show-toplevel 2>/dev/null)" || {
  echo "ERROR: run this script from inside a Framework Core Git checkout." >&2
  exit 2
}
cd "$ROOT"

CONFIG_FILE="${FRAMEWORK_CORE_DEPLOY_CONFIG:-/etc/framework/core-deploy.conf}"
if [[ ! -r "$CONFIG_FILE" ]]; then
  echo "ERROR: deployment config is not readable: $CONFIG_FILE" >&2
  echo "Copy scripts/deploy/core-deploy.conf.example to $CONFIG_FILE and configure the real systemd unit." >&2
  exit 2
fi
# shellcheck source=/dev/null
source "$CONFIG_FILE"

: "${FRAMEWORK_CORE_SERVICE:?FRAMEWORK_CORE_SERVICE is required}"
HEALTH_URL="${FRAMEWORK_CORE_HEALTH_URL:-http://127.0.0.1:8080/auth/human/login}"
BACKUP_DIR="${FRAMEWORK_CORE_BACKUP_DIR:-/var/backups/framework-core}"
HEALTH_TIMEOUT="${FRAMEWORK_CORE_HEALTH_TIMEOUT_SECONDS:-60}"
EXPECTED_CODES="${FRAMEWORK_CORE_HEALTH_EXPECTED_CODES:-400 401 405 422}"

if [[ "$(id -u)" -ne 0 ]]; then
  echo "ERROR: run with sudo so the script can update the service JAR and restart systemd." >&2
  exit 2
fi
command -v git >/dev/null
command -v mvn >/dev/null
command -v java >/dev/null
command -v systemctl >/dev/null
command -v curl >/dev/null

if [[ "$(git branch --show-current)" != "main" ]]; then
  echo "ERROR: deployment checkout must be on main." >&2
  exit 2
fi
if [[ -n "$(git status --porcelain)" ]]; then
  echo "ERROR: Git checkout has local changes; refusing to overwrite them." >&2
  git status --short >&2
  exit 2
fi

systemctl is-active --quiet "$FRAMEWORK_CORE_SERVICE" || {
  echo "ERROR: target service is not currently active; inspect it before deploying." >&2
  systemctl --no-pager --full status "$FRAMEWORK_CORE_SERVICE" >&2 || true
  exit 2
}

exec_start="$(systemctl show "$FRAMEWORK_CORE_SERVICE" --property=ExecStart --value)"
current_jar="$(printf '%s' "$exec_start" | grep -oE '/[^ ;"]+\.jar' | head -n1 || true)"
if [[ -z "$current_jar" || "$current_jar" != /* || ! -f "$current_jar" ]]; then
  echo "ERROR: could not safely identify the active JAR from systemd ExecStart." >&2
  echo "ExecStart: $exec_start" >&2
  echo "No files were changed. Configure a standard systemd ExecStart pointing directly to the JAR, then retry." >&2
  exit 2
fi

TARGET_JAR="$ROOT/framework-core/target/framework-core-0.1.0-SNAPSHOT.jar"
mkdir -p "$BACKUP_DIR" "$(dirname "$current_jar")"
chmod 750 "$BACKUP_DIR"
git fetch origin main
git pull --ff-only origin main

echo "Building Framework Core from $(git rev-parse HEAD)"
mvn -pl framework-core -am clean package
if [[ ! -s "$TARGET_JAR" ]]; then
  echo "ERROR: build completed without the expected JAR: $TARGET_JAR" >&2
  exit 1
fi

read -r -p "Confirm a PostgreSQL backup has completed. Type DB_BACKUP_DONE: " db_backup_confirmation
if [[ "$db_backup_confirmation" != "DB_BACKUP_DONE" ]]; then
  echo "Cancelled: database backup confirmation was not provided." >&2
  exit 1
fi

timestamp="$(date -u +%Y%m%dT%H%M%SZ)"
backup_jar="$BACKUP_DIR/framework-core-$timestamp.jar"
install -m 0640 "$current_jar" "$backup_jar"
new_jar="${current_jar}.new"
install -m 0640 "$TARGET_JAR" "$new_jar"
mv -f "$new_jar" "$current_jar"

if ! systemctl restart "$FRAMEWORK_CORE_SERVICE"; then
  echo "ERROR: service restart failed; restoring previous JAR." >&2
  install -m 0640 "$backup_jar" "$new_jar"
  mv -f "$new_jar" "$current_jar"
  systemctl restart "$FRAMEWORK_CORE_SERVICE" || true
  exit 1
fi

deadline=$((SECONDS + HEALTH_TIMEOUT))
last_code="000"
healthy=false
while (( SECONDS < deadline )); do
  if systemctl is-active --quiet "$FRAMEWORK_CORE_SERVICE"; then
    last_code="$(curl --silent --output /dev/null --write-out '%{http_code}' --max-time 5 "$HEALTH_URL" 2>/dev/null || true)"
    for expected in $EXPECTED_CODES; do
      if [[ "$last_code" == "$expected" ]]; then
        healthy=true
        break 2
      fi
    done
  fi
  sleep 2
done

if [[ "$healthy" != true ]]; then
  echo "ERROR: post-deployment health check failed (last HTTP status: $last_code); rolling back." >&2
  install -m 0640 "$backup_jar" "$new_jar"
  mv -f "$new_jar" "$current_jar"
  systemctl restart "$FRAMEWORK_CORE_SERVICE" || true
  journalctl -u "$FRAMEWORK_CORE_SERVICE" -n 100 --no-pager >&2 || true
  exit 1
fi

echo "DEPLOYMENT_OK"
echo "Commit: $(git rev-parse HEAD)"
echo "JAR: $current_jar"
echo "Backup: $backup_jar"
echo "Service: $FRAMEWORK_CORE_SERVICE"
echo "Health: HTTP $last_code"
echo "Database migrations: application-managed by Flyway at startup; inspect logs for migration result."
