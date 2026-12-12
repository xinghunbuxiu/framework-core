#!/bin/sh
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$ROOT"

mvn -pl framework-test-plugin -am -DskipTests package

ARTIFACT="$ROOT/framework-test-plugin/target/framework-test-plugin-0.1.0-SNAPSHOT.jar"
OUTPUT_DIR="${1:-$ROOT/target/framework-test-fixture/plugins}"
if [ ! -f "$ARTIFACT" ]; then
  printf '%s\n' "Test plugin artifact was not produced: $ARTIFACT" >&2
  exit 1
fi

mkdir -p "$OUTPUT_DIR"
cp "$ARTIFACT" "$OUTPUT_DIR/"
if command -v sha256sum >/dev/null 2>&1; then
  DIGEST=$(sha256sum "$OUTPUT_DIR/framework-test-plugin-0.1.0-SNAPSHOT.jar" | awk '{print $1}')
else
  DIGEST=$(shasum -a 256 "$OUTPUT_DIR/framework-test-plugin-0.1.0-SNAPSHOT.jar" | awk '{print $1}')
fi
printf '%s\n' "$DIGEST" > "$OUTPUT_DIR/framework-test-plugin-0.1.0-SNAPSHOT.jar.sha256"
printf 'Test fixture plugin and SHA-256 sidecar written to %s\n' "$OUTPUT_DIR"
