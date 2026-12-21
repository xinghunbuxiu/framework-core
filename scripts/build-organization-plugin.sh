#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUTPUT_DIR="${1:-$ROOT/target/organization-plugin}"
mkdir -p "$OUTPUT_DIR"
mvn -f "$ROOT/pom.xml" -pl framework-plugin-organization -am -DskipTests package
ARTIFACT="$ROOT/framework-plugin-organization/target/framework-plugin-organization-0.1.0-SNAPSHOT.jar"
cp "$ARTIFACT" "$OUTPUT_DIR/"
if command -v sha256sum >/dev/null 2>&1; then
  DIGEST=$(sha256sum "$OUTPUT_DIR/framework-plugin-organization-0.1.0-SNAPSHOT.jar" | awk '{print $1}')
else
  DIGEST=$(shasum -a 256 "$OUTPUT_DIR/framework-plugin-organization-0.1.0-SNAPSHOT.jar" | awk '{print $1}')
fi
printf '%s\n' "$DIGEST" > "$OUTPUT_DIR/framework-plugin-organization-0.1.0-SNAPSHOT.jar.sha256"
echo "Wrote $OUTPUT_DIR/framework-plugin-organization-0.1.0-SNAPSHOT.jar"
echo "Digest $DIGEST"
