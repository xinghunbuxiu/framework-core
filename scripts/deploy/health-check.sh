#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
CONFIG_FILE="${FRAMEWORK_CORE_DEPLOY_CONFIG:-/etc/framework/core-deploy.conf}"
[[ -r "$CONFIG_FILE" ]] || { echo "ERROR: deployment config is not readable: $CONFIG_FILE" >&2; exit 2; }
# shellcheck source=/dev/null
source "$CONFIG_FILE"
# shellcheck source=core-deploy-manager.sh
source "$SCRIPT_DIR/core-deploy-manager.sh"
manager_require_config
manager_health_check
echo "OK: $FRAMEWORK_CORE_MANAGER runtime is active and application endpoint is healthy."
