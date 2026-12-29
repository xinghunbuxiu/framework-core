#!/usr/bin/env bash
# Mirror a published registry snapshot into Core's release-root (ADR-0091).
#
# Usage:
#   ./scripts/sync-plugin-release-from-registry.sh \
#     <registry-root> <target-release-root> [releaseId|current]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if [[ $# -lt 2 || $# -gt 3 ]]; then
  echo "Usage: $0 <registry-root> <target-release-root> [releaseId|current]" >&2
  exit 1
fi

REGISTRY_ROOT="$1"
TARGET_ROOT="$2"
RELEASE_REF="${3:-current}"

API_VERSION="$(mvn -f "$ROOT/pom.xml" -q -DforceStdout help:evaluate -Dexpression=project.version)"
CP_FILE="$(mktemp "${TMPDIR:-/tmp}/framework-core-cp.XXXXXX")"
trap 'rm -f "$CP_FILE"' EXIT

mvn -f "$ROOT/pom.xml" -pl framework-core -am -DskipTests install -q
mvn -f "$ROOT/framework-core/pom.xml" -q \
  org.apache.maven.plugins:maven-dependency-plugin:3.6.1:build-classpath \
  -Dmdep.outputFile="$CP_FILE"

CORE_CLASSES="$ROOT/framework-kernel/target/classes"
API_JAR="$ROOT/framework-api/target/framework-api-${API_VERSION}.jar"

java -cp "${CORE_CLASSES}:${API_JAR}:$(cat "$CP_FILE")" \
  io.framework.core.plugin.PluginReleaseRegistrySyncMain \
  "$REGISTRY_ROOT" "$TARGET_ROOT" "$RELEASE_REF"

echo "Set framework.plugin.release-root=$TARGET_ROOT then install by pluginId+version."
