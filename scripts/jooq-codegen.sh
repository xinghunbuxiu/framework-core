#!/usr/bin/env sh
# Regenerate committed jOOQ sources from Flyway migrations.
# Prefers local PostgreSQL; falls back to Docker when JOOQ_CODEGEN_USE_DOCKER=1.
# Writes into framework-persistence/src/main/java/io/framework/core/jooq/
set -eu

ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
cd "$ROOT"

PG_DB=${JOOQ_CODEGEN_DB:-framework_jooq}
PG_USER=${JOOQ_CODEGEN_USER:-framework}
PG_PASSWORD=${JOOQ_CODEGEN_PASSWORD:-framework}
PG_HOST=${JOOQ_CODEGEN_HOST:-localhost}
PG_PORT=${JOOQ_CODEGEN_PORT:-5432}

cleanup_docker() {
  if [ -n "${CONTAINER_NAME:-}" ]; then
    docker rm -f "$CONTAINER_NAME" >/dev/null 2>&1 || true
  fi
}

pick_free_host_port() {
  # Prefer an explicit port; otherwise probe a small range (CI flake: 55432 already in use).
  if [ -n "${JOOQ_CODEGEN_PORT:-}" ]; then
    echo "$JOOQ_CODEGEN_PORT"
    return 0
  fi
  candidate=55432
  attempts=0
  while [ "$attempts" -lt 20 ]; do
    if command -v python3 >/dev/null 2>&1; then
      if python3 -c "import socket; s=socket.socket(); s.bind(('127.0.0.1', $candidate)); s.close()" 2>/dev/null; then
        echo "$candidate"
        return 0
      fi
    elif command -v ss >/dev/null 2>&1; then
      if ! ss -ltn "( sport = :$candidate )" 2>/dev/null | grep -q ":$candidate"; then
        echo "$candidate"
        return 0
      fi
    else
      echo "$candidate"
      return 0
    fi
    candidate=$((55433 + attempts))
    attempts=$((attempts + 1))
  done
  echo "Unable to find a free host port for jOOQ Docker PostgreSQL" >&2
  return 1
}

start_docker_postgres() {
  CONTAINER_NAME=${JOOQ_CODEGEN_CONTAINER:-framework-jooq-codegen}
  IMAGE=${JOOQ_CODEGEN_IMAGE:-postgres:16-alpine}
  docker rm -f "$CONTAINER_NAME" >/dev/null 2>&1 || true
  PG_PORT=$(pick_free_host_port)
  attempt=0
  while [ "$attempt" -lt 5 ]; do
    if docker run -d --name "$CONTAINER_NAME" \
      -e POSTGRES_DB="$PG_DB" \
      -e POSTGRES_USER="$PG_USER" \
      -e POSTGRES_PASSWORD="$PG_PASSWORD" \
      -p "127.0.0.1:${PG_PORT}:5432" \
      "$IMAGE" >/dev/null 2>/tmp/jooq-docker-run.err; then
      break
    fi
    err=$(cat /tmp/jooq-docker-run.err 2>/dev/null || true)
    docker rm -f "$CONTAINER_NAME" >/dev/null 2>&1 || true
    case "$err" in
      *address\ already\ in\ use*|*port\ is\ already\ allocated*)
        attempt=$((attempt + 1))
        PG_PORT=$((55432 + attempt * 17 + ($$ % 100)))
        echo "Host port busy; retrying Docker PostgreSQL on localhost:${PG_PORT}..." >&2
        continue
        ;;
      *)
        echo "$err" >&2
        exit 1
        ;;
    esac
  done
  if [ "$attempt" -ge 5 ]; then
    echo "Failed to bind Docker PostgreSQL host port after retries" >&2
    cat /tmp/jooq-docker-run.err >&2 || true
    exit 1
  fi
  trap cleanup_docker EXIT
  echo "Waiting for Docker PostgreSQL on localhost:${PG_PORT}..."
  i=0
  ready=0
  while [ "$i" -lt 60 ]; do
    if docker exec "$CONTAINER_NAME" pg_isready -U "$PG_USER" -d "$PG_DB" >/dev/null 2>&1; then
      ready=1
      break
    fi
    i=$((i + 1))
    sleep 1
  done
  if [ "$ready" -ne 1 ]; then
    echo "Docker PostgreSQL did not become ready; container logs follow:" >&2
    docker logs "$CONTAINER_NAME" >&2 || true
    exit 1
  fi
}

prepare_local_postgres() {
  if [ "${JOOQ_CODEGEN_ALLOW_LOCAL_DB_RESET:-0}" != "1" ]; then
    echo "Refusing to drop local database ${PG_DB}. Set JOOQ_CODEGEN_ALLOW_LOCAL_DB_RESET=1 only for a disposable development database." >&2
    exit 1
  fi
  if ! command -v psql >/dev/null 2>&1; then
    echo "psql not found; set JOOQ_CODEGEN_USE_DOCKER=1 or install PostgreSQL client tools" >&2
    exit 1
  fi
  export PGPASSWORD="$PG_PASSWORD"
  # Ensure role exists (ignore if already present / no superuser).
  psql -h "$PG_HOST" -p "$PG_PORT" -d postgres -v ON_ERROR_STOP=0 <<SQL >/dev/null 2>&1 || true
DO \$\$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '${PG_USER}') THEN
    CREATE ROLE ${PG_USER} LOGIN PASSWORD '${PG_PASSWORD}';
  END IF;
END \$\$;
SQL
  psql -h "$PG_HOST" -p "$PG_PORT" -d postgres -v ON_ERROR_STOP=1 <<SQL
SELECT pg_terminate_backend(pid)
FROM pg_stat_activity
WHERE datname = '${PG_DB}' AND pid <> pg_backend_pid();
DROP DATABASE IF EXISTS ${PG_DB};
CREATE DATABASE ${PG_DB} OWNER ${PG_USER};
SQL
  echo "Prepared local database ${PG_DB} on ${PG_HOST}:${PG_PORT}"
}

if [ "${JOOQ_CODEGEN_USE_DOCKER:-0}" = "1" ]; then
  start_docker_postgres
else
  prepare_local_postgres
fi

JDBC_URL="jdbc:postgresql://${PG_HOST}:${PG_PORT}/${PG_DB}"

echo "Ensuring reactor artifacts are installed..."
mvn -pl framework-api -am -q install -DskipTests

echo "Running Flyway migrate..."
mvn -pl framework-persistence -q \
  flyway:migrate \
  -Dflyway.url="$JDBC_URL" \
  -Dflyway.user="$PG_USER" \
  -Dflyway.password="$PG_PASSWORD" \
  -Dflyway.locations=filesystem:${ROOT}/framework-schema-history/src/main/resources/db/migration

echo "Running jOOQ codegen..."
rm -rf framework-persistence/src/main/java/io/framework/core/jooq
mvn -pl framework-persistence -q \
  -Pjooq-codegen \
  -Djooq.codegen.jdbc.url="$JDBC_URL" \
  -Djooq.codegen.jdbc.user="$PG_USER" \
  -Djooq.codegen.jdbc.password="$PG_PASSWORD" \
  generate-sources

echo "jOOQ codegen complete: framework-persistence/src/main/java/io/framework/core/jooq"

echo "Regenerating the authentication plugin's own table model..."
mvn -pl framework-plugin-auth -q -Pjooq-codegen \
  -Djooq.codegen.jdbc.url="$JDBC_URL" \
  -Djooq.codegen.jdbc.user="$PG_USER" \
  -Djooq.codegen.jdbc.password="$PG_PASSWORD" generate-sources

# Export one reproducible schema-only baseline from the same migrated database.
# This is a snapshot artifact, not a replacement for migration history until
# every deployed database has explicitly transitioned to the baseline.
BASELINE_FILE=${JOOQ_CODEGEN_BASELINE_FILE:-framework-schema-history/src/main/resources/db/baseline/framework-schema.sql}
mkdir -p "$(dirname "$BASELINE_FILE")"
DUMP_FILE="${BASELINE_FILE}.dump"
if [ "${JOOQ_CODEGEN_USE_DOCKER:-0}" = "1" ]; then
  if docker exec -e PGPASSWORD="$PG_PASSWORD" "$CONTAINER_NAME" \
      pg_dump -U "$PG_USER" -d "$PG_DB" --schema-only --no-owner --no-privileges \
        --no-comments --exclude-table=public.flyway_schema_history > "$DUMP_FILE"; then
    sed '/^\\restrict /d; /^\\unrestrict /d; /^-- Dumped from database version /d; /^-- Dumped by pg_dump version /d; /^-- Started on /d; /^-- Completed on /d' \
      "$DUMP_FILE" > "$BASELINE_FILE"
    rm -f "$DUMP_FILE"
  else
    rm -f "$DUMP_FILE"
    echo "Failed to export schema baseline from Docker PostgreSQL" >&2
    exit 1
  fi
else
  if ! command -v pg_dump >/dev/null 2>&1; then
    echo "pg_dump not found; install PostgreSQL client tools to export the schema baseline" >&2
    exit 1
  fi
  if PGPASSWORD="$PG_PASSWORD" pg_dump -h "$PG_HOST" -p "$PG_PORT" -U "$PG_USER" \
      -d "$PG_DB" --schema-only --no-owner --no-privileges --no-comments \
      --exclude-table=public.flyway_schema_history > "$DUMP_FILE"; then
    sed '/^\\restrict /d; /^\\unrestrict /d; /^-- Dumped from database version /d; /^-- Dumped by pg_dump version /d; /^-- Started on /d; /^-- Completed on /d' \
      "$DUMP_FILE" > "$BASELINE_FILE"
    rm -f "$DUMP_FILE"
  else
    rm -f "$DUMP_FILE"
    echo "Failed to export schema baseline from local PostgreSQL" >&2
    exit 1
  fi
fi
echo "Schema baseline exported: $BASELINE_FILE"
