#!/usr/bin/env bash
# CI smoke: assemble the isolated test-environment package and verify layout.
# Packaging only — does NOT run Core/MCP or claim live acceptance DONE.
#
# Usage:
#   ./scripts/ci-assemble-isolated-test-smoke.sh [absolute-output-dir]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:-$ROOT/target/ci-isolated-test-package}"
if [[ "$OUT" != /* ]]; then
  OUT="$(cd "$(dirname "$OUT")" 2>/dev/null && pwd)/$(basename "$OUT")" || OUT="$ROOT/$OUT"
fi

bash "$ROOT/scripts/assemble-isolated-test-package.sh" "$OUT"

VERSION="$(mvn -f "$ROOT/pom.xml" -q -DforceStdout help:evaluate -Dexpression=project.version)"
test -f "$OUT/MANIFEST.txt"
test -f "$OUT/ACCEPTANCE_CHECKLIST.md"
test -f "$OUT/README.md"
test -f "$OUT/jars/framework-core-${VERSION}.jar"
test -f "$OUT/jars/startup-plugins/framework-plugin-auth.jar"
test -f "$OUT/jars/framework-mcp-${VERSION}.jar"
test -f "$OUT/fixture-plugins/framework-test-plugin-${VERSION}.jar"
grep -Eq '^[0-9a-f]{64}$' "$OUT/fixture-plugins/framework-test-plugin-${VERSION}.jar.sha256"
test -f "$OUT/console/index.html"
test -f "$OUT/console/app.js"
test -f "$OUT/env/core.env.example"
test -f "$OUT/env/mcp.env.example"
test -f "$OUT/docs/ISOLATED_TEST_ENVIRONMENT_PACKAGE.md"
test -f "$OUT/docs/FRAMEWORK_TEST_ENVIRONMENT.md"
grep -q 'framework-isolated-test-package' "$OUT/MANIFEST.txt"
grep -q "project-version=${VERSION}" "$OUT/MANIFEST.txt"

echo "CI isolated-test package smoke OK: $OUT"
