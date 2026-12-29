#!/usr/bin/env bash
# CI smoke: assemble a fixed first-party release-root and verify release-manifest
# (ADR-0077 / PLUG-02). Expects a JDK + Maven; typically run after `mvn verify`.
#
# Usage:
#   ./scripts/ci-assemble-first-party-smoke.sh [target-release-root]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TARGET_ROOT="${1:-$ROOT/target/ci-first-party-release-root}"
SMOKE_SHORTS=(payment organization event scheduler)
EXPECTED_IDS=(
  io.framework.payment
  io.framework.organization
  io.framework.event
  io.framework.scheduler
)

rm -rf "$TARGET_ROOT"
bash "$ROOT/scripts/assemble-selective-release.sh" "$TARGET_ROOT" "${SMOKE_SHORTS[@]}"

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
  io.framework.core.plugin.PluginReleaseManifestVerifyMain \
  "$TARGET_ROOT" "$API_VERSION"

python3 - "$TARGET_ROOT" "${EXPECTED_IDS[@]}" <<'PY'
import json, sys
root = sys.argv[1]
expected = set(sys.argv[2:])
path = root + "/release-manifest.json"
with open(path, encoding="utf-8") as fh:
    doc = json.load(fh)
if doc.get("schemaVersion") != 1:
    raise SystemExit(f"unexpected schemaVersion: {doc.get('schemaVersion')}")
actual = {p["pluginId"] for p in doc.get("plugins", [])}
if actual != expected:
    raise SystemExit(f"pluginId set mismatch; expected={sorted(expected)} actual={sorted(actual)}")
print(f"CI smoke OK: {path} ({len(actual)} plugins)")
PY

# ADR-0091: publish assembled root into a temp filesystem registry and sync back
REGISTRY_ROOT="${TARGET_ROOT}.registry"
SYNC_ROOT="${TARGET_ROOT}.synced"
rm -rf "$REGISTRY_ROOT" "$SYNC_ROOT"
java -cp "${CORE_CLASSES}:${API_JAR}:$(cat "$CP_FILE")" \
  io.framework.core.plugin.PluginReleaseRegistryPublishMain \
  "$TARGET_ROOT" "$REGISTRY_ROOT" "$API_VERSION" "ci_smoke" "" "false" "true"
java -cp "${CORE_CLASSES}:${API_JAR}:$(cat "$CP_FILE")" \
  io.framework.core.plugin.PluginReleaseRegistrySyncMain \
  "$REGISTRY_ROOT" "$SYNC_ROOT" "current"
java -cp "${CORE_CLASSES}:${API_JAR}:$(cat "$CP_FILE")" \
  io.framework.core.plugin.PluginReleaseManifestVerifyMain \
  "$SYNC_ROOT" "$API_VERSION"
python3 - "$REGISTRY_ROOT" <<'PY'
import json, sys
reg = sys.argv[1]
with open(reg + "/index.json", encoding="utf-8") as fh:
    idx = json.load(fh)
if idx.get("schemaVersion") != 1:
    raise SystemExit(f"bad index schemaVersion: {idx.get('schemaVersion')}")
if idx.get("current") != "ci_smoke":
    raise SystemExit(f"expected current=ci_smoke got {idx.get('current')}")
if not idx.get("releases"):
    raise SystemExit("index releases empty")
print(f"CI registry publish OK: {reg}/index.json")
PY
