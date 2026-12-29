#!/usr/bin/env bash
# Publish a verified release-root into a filesystem plugin registry (ADR-0091).
#
# Usage:
#   ./scripts/publish-plugin-release-registry.sh \
#     <source-release-root> <registry-root> \
#     [releaseId] [trustedPublicKeyBase64,...] [requireSignature=true|false] [setCurrent=true|false]
#
# Defaults: releaseId=UTC timestamp; requireSignature=false; setCurrent=true.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if [[ $# -lt 2 || $# -gt 6 ]]; then
  echo "Usage: $0 <source-release-root> <registry-root> [releaseId] [trustedKeysCsv] [requireSignature] [setCurrent]" >&2
  exit 1
fi

SOURCE_ROOT="$1"
REGISTRY_ROOT="$2"
RELEASE_ID="${3:-}"
TRUSTED_KEYS="${4:-}"
REQUIRE_SIG="${5:-false}"
SET_CURRENT="${6:-true}"

API_VERSION="$(mvn -f "$ROOT/pom.xml" -q -DforceStdout help:evaluate -Dexpression=project.version)"
CP_FILE="$(mktemp "${TMPDIR:-/tmp}/framework-core-cp.XXXXXX")"
trap 'rm -f "$CP_FILE"' EXIT

mvn -f "$ROOT/pom.xml" -pl framework-core -am -DskipTests install -q
mvn -f "$ROOT/framework-core/pom.xml" -q \
  org.apache.maven.plugins:maven-dependency-plugin:3.6.1:build-classpath \
  -Dmdep.outputFile="$CP_FILE"

CORE_CLASSES="$ROOT/framework-kernel/target/classes"
API_JAR="$ROOT/framework-api/target/framework-api-${API_VERSION}.jar"
if [[ ! -f "$CORE_CLASSES/io/framework/core/plugin/PluginReleaseRegistryPublishMain.class" ]]; then
  echo "PluginReleaseRegistryPublishMain was not compiled" >&2
  exit 1
fi

ARGS=("$SOURCE_ROOT" "$REGISTRY_ROOT" "$API_VERSION")
# Always pass releaseId slot (may be empty → CLI generates timestamp)
ARGS+=("$RELEASE_ID")
ARGS+=("$TRUSTED_KEYS")
ARGS+=("$REQUIRE_SIG")
ARGS+=("$SET_CURRENT")

java -cp "${CORE_CLASSES}:${API_JAR}:$(cat "$CP_FILE")" \
  io.framework.core.plugin.PluginReleaseRegistryPublishMain \
  "${ARGS[@]}"
