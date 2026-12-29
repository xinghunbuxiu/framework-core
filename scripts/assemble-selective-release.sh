#!/usr/bin/env bash
# Assemble a selective first-party plugin release-root (ADR-0071 / REL-01).
# Writes release-manifest.json provenance after assemble-scan (ADR-0075).
#
# Usage:
#   ./scripts/assemble-selective-release.sh <target-release-root> <short-name>...
#
# Short names: payment organization event scheduler integration storage
#              messaging workflow search reporting ai test
#
# Builds selected modules into a temporary catalog, expands declared JAR
# dependencies via SelectiveReleaseAssembleMain, copies the closure into
# <target-release-root>, and re-scans (fail closed).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if [[ $# -lt 2 ]]; then
  echo "Usage: $0 <target-release-root> <short-name>..." >&2
  exit 1
fi

TARGET_ROOT="$1"
shift

map_build() {
  case "$1" in
    payment) echo "build-payment-plugin.sh|io.framework.payment" ;;
    organization) echo "build-organization-plugin.sh|io.framework.organization" ;;
    event) echo "build-event-plugin.sh|io.framework.event" ;;
    scheduler) echo "build-scheduler-plugin.sh|io.framework.scheduler" ;;
    integration) echo "build-integration-plugin.sh|io.framework.integration" ;;
    storage) echo "build-storage-plugin.sh|io.framework.storage" ;;
    messaging) echo "build-messaging-plugin.sh|io.framework.messaging" ;;
    workflow) echo "build-workflow-plugin.sh|io.framework.workflow" ;;
    search) echo "build-search-plugin.sh|io.framework.search" ;;
    reporting) echo "build-reporting-plugin.sh|io.framework.reporting" ;;
    ai) echo "build-ai-plugin.sh|io.framework.ai" ;;
    test) echo "build-test-plugin.sh|io.framework.test-fixture" ;;
    *)
      echo "Unknown plugin short-name: $1" >&2
      exit 1
      ;;
  esac
}

CATALOG="$(mktemp -d "${TMPDIR:-/tmp}/framework-plugin-catalog.XXXXXX")"
CP_FILE="$(mktemp "${TMPDIR:-/tmp}/framework-core-cp.XXXXXX")"
trap 'rm -rf "$CATALOG"; rm -f "$CP_FILE"' EXIT

PLUGIN_IDS=()
for short in "$@"; do
  IFS='|' read -r script plugin_id <<<"$(map_build "$short")"
  PLUGIN_IDS+=("$plugin_id")
  bash "$ROOT/scripts/$script" "$CATALOG"
done

API_VERSION="$(mvn -f "$ROOT/pom.xml" -q -DforceStdout help:evaluate -Dexpression=project.version)"
# Compile only: Boot fat JAR nests classes under BOOT-INF; use target/classes for the CLI.
mvn -f "$ROOT/pom.xml" -pl framework-core -am -DskipTests install -q
mvn -f "$ROOT/framework-core/pom.xml" -q \
  org.apache.maven.plugins:maven-dependency-plugin:3.6.1:build-classpath \
  -Dmdep.outputFile="$CP_FILE"

CORE_CLASSES="$ROOT/framework-kernel/target/classes"
API_JAR="$ROOT/framework-api/target/framework-api-${API_VERSION}.jar"
if [[ ! -d "$CORE_CLASSES" || ! -f "$API_JAR" ]]; then
  echo "Missing Core classes or API jar after compile" >&2
  exit 1
fi
if [[ ! -f "$CORE_CLASSES/io/framework/core/plugin/SelectiveReleaseAssembleMain.class" ]]; then
  echo "SelectiveReleaseAssembleMain was not compiled" >&2
  exit 1
fi

mkdir -p "$TARGET_ROOT"
java -cp "${CORE_CLASSES}:${API_JAR}:$(cat "$CP_FILE")" \
  io.framework.core.plugin.SelectiveReleaseAssembleMain \
  "$CATALOG" "$TARGET_ROOT" "$API_VERSION" "${PLUGIN_IDS[@]}"

echo "Selective release-root ready: $TARGET_ROOT"
echo "Set framework.plugin.release-root to this directory, then install by pluginId+version."
