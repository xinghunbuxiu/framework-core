#!/usr/bin/env bash
# Assemble an isolated test-environment handoff package (no secrets, no deploy).
#
# Usage:
#   ./scripts/assemble-isolated-test-package.sh <absolute-output-dir>
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if [[ $# -ne 1 ]]; then
  echo "Usage: $0 <absolute-output-dir>" >&2
  exit 1
fi
OUT="$1"
if [[ "$OUT" != /* ]]; then
  echo "Output directory must be absolute: $OUT" >&2
  exit 1
fi

VERSION="$(mvn -f "$ROOT/pom.xml" -q -DforceStdout help:evaluate -Dexpression=project.version)"
CORE_JAR="$ROOT/framework-core/target/framework-core-${VERSION}.jar"
MCP_JAR="$ROOT/framework-mcp/target/framework-mcp-${VERSION}.jar"
AUTH_JAR="$ROOT/framework-plugin-auth/target/framework-plugin-auth-${VERSION}.jar"

echo "Building Core + MCP (skipTests)…"
mvn -f "$ROOT/pom.xml" -pl framework-core,framework-plugin-auth,framework-mcp -am -DskipTests package -q

if [[ ! -f "$CORE_JAR" || ! -f "$MCP_JAR" || ! -f "$AUTH_JAR" ]]; then
  echo "Missing built JARs:" >&2
  echo "  $CORE_JAR" >&2
  echo "  $MCP_JAR" >&2
  exit 1
fi

rm -rf "$OUT"
mkdir -p "$OUT/jars/startup-plugins" "$OUT/fixture-plugins" "$OUT/console" "$OUT/env" "$OUT/docs"

cp "$CORE_JAR" "$OUT/jars/"
cp "$MCP_JAR" "$OUT/jars/"
cp "$AUTH_JAR" "$OUT/jars/startup-plugins/framework-plugin-auth.jar"

echo "Building test fixture plugin…"
bash "$ROOT/scripts/build-test-plugin.sh" "$OUT/fixture-plugins"

cp -R "$ROOT/framework-test-console/." "$OUT/console/"
cp "$ROOT/deploy/isolated-test/env/core.env.example" "$OUT/env/"
cp "$ROOT/deploy/isolated-test/env/mcp.env.example" "$OUT/env/"
cp "$ROOT/deploy/isolated-test/ACCEPTANCE_CHECKLIST.md" "$OUT/"
cp "$ROOT/deploy/isolated-test/README.md" "$OUT/"

cp "$ROOT/docs/FRAMEWORK_TEST_ENVIRONMENT.md" "$OUT/docs/"
cp "$ROOT/docs/runbooks/ISOLATED_TEST_ENVIRONMENT_PACKAGE.md" "$OUT/docs/"
cp "$ROOT/docs/runbooks/CORE_V1_DEPLOYMENT.md" "$OUT/docs/"
cp "$ROOT/docs/runbooks/FIRST_PLATFORM_ADMINISTRATOR.md" "$OUT/docs/"
cp "$ROOT/docs/runbooks/CORE_DEPLOYMENT_AUTOMATION.md" "$OUT/docs/"

cat > "$OUT/MANIFEST.txt" <<EOF
framework-isolated-test-package
assembled-at-utc=$(date -u +%Y-%m-%dT%H:%M:%SZ)
project-version=${VERSION}
core-jar=$(basename "$CORE_JAR")
mcp-jar=$(basename "$MCP_JAR")
startup-plugin=framework-plugin-auth.jar
source-commit=$(git -C "$ROOT" rev-parse HEAD 2>/dev/null || echo unknown)
note=No secrets included. Operator provisions env and runs ACCEPTANCE_CHECKLIST.md.
EOF

echo "Isolated test package ready: $OUT"
cat "$OUT/MANIFEST.txt"
