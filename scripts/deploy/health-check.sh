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
: "${FRAMEWORK_CORE_HEALTH_URL:?FRAMEWORK_CORE_HEALTH_URL is required}"
TIMEOUT="${FRAMEWORK_CORE_HEALTH_TIMEOUT_SECONDS:-60}"
EXPECTED="${FRAMEWORK_CORE_HEALTH_EXPECTED_CODES:-400 401 405 422}"

systemctl is-active --quiet "$FRAMEWORK_CORE_SERVICE" || {
  echo "ERROR: $FRAMEWORK_CORE_SERVICE is not active" >&2
  systemctl --no-pager --full status "$FRAMEWORK_CORE_SERVICE" >&2 || true
  exit 1
}

deadline=$((SECONDS + TIMEOUT))
last_code="000"
until (( SECONDS >= deadline )); do
  last_code="$(curl --silent --show-error --output /dev/null --write-out '%{http_code}' --max-time 5 "$FRAMEWORK_CORE_HEALTH_URL" 2>/dev/null || true)"
  for expected in $EXPECTED; do
    if [[ "$last_code" == "$expected" ]]; then
      echo "OK: service active; application endpoint responded with HTTP $last_code"
      exit 0
    fi
  done
  sleep 2
done

echo "ERROR: application endpoint did not become ready; last HTTP status: $last_code" >&2
systemctl --no-pager --full status "$FRAMEWORK_CORE_SERVICE" >&2 || true
journalctl -u "$FRAMEWORK_CORE_SERVICE" -n 100 --no-pager >&2 || true
exit 1
