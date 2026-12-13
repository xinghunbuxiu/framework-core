#!/usr/bin/env bash
# Shared runtime-manager adapter. Caller must source core-deploy.conf first.
set -Eeuo pipefail

: "${FRAMEWORK_CORE_MANAGER:?FRAMEWORK_CORE_MANAGER must be systemd or process}"
FRAMEWORK_CORE_HEALTH_URL="${FRAMEWORK_CORE_HEALTH_URL:-http://127.0.0.1:8080/auth/human/login}"
FRAMEWORK_CORE_HEALTH_EXPECTED_CODES="${FRAMEWORK_CORE_HEALTH_EXPECTED_CODES:-400 401 405 422}"
FRAMEWORK_CORE_HEALTH_TIMEOUT_SECONDS="${FRAMEWORK_CORE_HEALTH_TIMEOUT_SECONDS:-60}"
FRAMEWORK_CORE_BACKUP_DIR="${FRAMEWORK_CORE_BACKUP_DIR:-/var/backups/framework-core}"

manager_require_config() {
  case "$FRAMEWORK_CORE_MANAGER" in
    systemd)
      : "${FRAMEWORK_CORE_SERVICE:?FRAMEWORK_CORE_SERVICE is required for systemd mode}"
      command -v systemctl >/dev/null
      ;;
    process)
      : "${FRAMEWORK_CORE_JAR:?FRAMEWORK_CORE_JAR is required for process mode}"
      : "${FRAMEWORK_CORE_WORKDIR:?FRAMEWORK_CORE_WORKDIR is required for process mode}"
      : "${FRAMEWORK_CORE_PID_FILE:?FRAMEWORK_CORE_PID_FILE is required for process mode}"
      : "${FRAMEWORK_CORE_LOG_FILE:?FRAMEWORK_CORE_LOG_FILE is required for process mode}"
      [[ "$FRAMEWORK_CORE_JAR" = /* ]] || { echo "ERROR: FRAMEWORK_CORE_JAR must be absolute." >&2; return 2; }
      [[ "$FRAMEWORK_CORE_WORKDIR" = /* ]] || { echo "ERROR: FRAMEWORK_CORE_WORKDIR must be absolute." >&2; return 2; }
      [[ "$FRAMEWORK_CORE_PID_FILE" = /* && "$FRAMEWORK_CORE_LOG_FILE" = /* ]] || {
        echo "ERROR: PID and log paths must be absolute." >&2; return 2;
      }
      ;;
    *)
      echo "ERROR: unsupported FRAMEWORK_CORE_MANAGER='$FRAMEWORK_CORE_MANAGER' (use systemd or process)." >&2
      return 2
      ;;
  esac
  command -v java >/dev/null
  command -v curl >/dev/null
}

manager_resolve_jar() {
  case "$FRAMEWORK_CORE_MANAGER" in
    systemd)
      local exec_start
      exec_start="$(systemctl show "$FRAMEWORK_CORE_SERVICE" --property=ExecStart --value)"
      # Accept only a direct java -jar /absolute/path.jar ExecStart.
      local -a matches
      mapfile -t matches < <(grep -oE '/[^ ;"]+\.jar' <<<"$exec_start" || true)
      if [[ "${#matches[@]}" -ne 1 || ! -f "${matches[0]}" ]]; then
        echo "ERROR: cannot unambiguously resolve the JAR from systemd ExecStart." >&2
        echo "Configure ExecStart to reference exactly one absolute JAR path." >&2
        return 2
      fi
      printf '%s\n' "${matches[0]}"
      ;;
    process)
      [[ -f "$FRAMEWORK_CORE_JAR" ]] || { echo "ERROR: configured JAR does not exist: $FRAMEWORK_CORE_JAR" >&2; return 2; }
      printf '%s\n' "$FRAMEWORK_CORE_JAR"
      ;;
  esac
}

process_pid_matches_jar() {
  local pid="$1" expected_jar="$2"
  [[ "$pid" =~ ^[0-9]+$ && -r "/proc/$pid/cmdline" && -e "/proc/$pid/exe" ]] || return 1
  [[ "$(basename "$(readlink -f "/proc/$pid/exe")")" == java ]] || return 1
  local -a argv
  mapfile -d '' -t argv < "/proc/$pid/cmdline" || true
  local i
  for ((i=0; i+1<${#argv[@]}; i++)); do
    if [[ "${argv[$i]}" == "-jar" && "${argv[$((i+1))]}" == "$expected_jar" ]]; then
      return 0
    fi
  done
  return 1
}

manager_adopt_existing_process() {
  # One-time adoption for a nohup process started before a PID file was configured.
  # Only an exact Java executable + "-jar" + configured absolute JAR match is eligible.
  local proc pid count=0 found=""
  local -a argv
  for proc in /proc/[0-9]*/cmdline; do
    [[ -r "$proc" ]] || continue
    pid="${proc#/proc/}"
    pid="${pid%/cmdline}"
    [[ -e "/proc/$pid/exe" ]] || continue
    [[ "$(basename "$(readlink -f "/proc/$pid/exe" 2>/dev/null || true)")" == java ]] || continue
    argv=()
    mapfile -d '' -t argv < "$proc" 2>/dev/null || true
    local i
    for ((i=0; i+1<${#argv[@]}; i++)); do
      if [[ "${argv[$i]}" == "-jar" && "${argv[$((i+1))]}" == "$FRAMEWORK_CORE_JAR" ]]; then
        found="$pid"
        count=$((count + 1))
        break
      fi
    done
  done
  if [[ "$count" -ne 1 ]]; then
    [[ "$count" -eq 0 ]] && echo "ERROR: no process matches configured JAR: $FRAMEWORK_CORE_JAR" >&2
    [[ "$count" -gt 1 ]] && echo "ERROR: multiple processes match configured JAR; refusing ambiguous adoption." >&2
    return 1
  fi
  mkdir -p "$(dirname "$FRAMEWORK_CORE_PID_FILE")"
  printf '%s\\n' "$found" > "${FRAMEWORK_CORE_PID_FILE}.tmp"
  mv -f "${FRAMEWORK_CORE_PID_FILE}.tmp" "$FRAMEWORK_CORE_PID_FILE"
}

manager_is_active() {
  case "$FRAMEWORK_CORE_MANAGER" in
    systemd) systemctl is-active --quiet "$FRAMEWORK_CORE_SERVICE" ;;
    process)
      if [[ ! -r "$FRAMEWORK_CORE_PID_FILE" ]]; then
        manager_adopt_existing_process || return 1
      fi
      local pid
      read -r pid < "$FRAMEWORK_CORE_PID_FILE" || return 1
      process_pid_matches_jar "$pid" "$FRAMEWORK_CORE_JAR"
      ;;
  esac
}

manager_stop() {
  case "$FRAMEWORK_CORE_MANAGER" in
    systemd)
      systemctl stop "$FRAMEWORK_CORE_SERVICE"
      ;;
    process)
      if [[ ! -e "$FRAMEWORK_CORE_PID_FILE" ]]; then
        manager_adopt_existing_process || {
          echo "ERROR: no unique configured Framework Core process could be adopted; no process was signalled." >&2
          return 2
        }
      fi
      local pid
      read -r pid < "$FRAMEWORK_CORE_PID_FILE" || true
      if ! kill -0 "$pid" 2>/dev/null; then
        rm -f "$FRAMEWORK_CORE_PID_FILE"
        echo "ERROR: PID file was stale; no process was signalled." >&2
        return 2
      fi
      if ! process_pid_matches_jar "$pid" "$FRAMEWORK_CORE_JAR"; then
        echo "ERROR: PID $pid does not identify the configured Framework Core JAR; refusing to signal it." >&2
        return 2
      fi
      kill -TERM "$pid"
      local deadline=$((SECONDS + 30))
      while kill -0 "$pid" 2>/dev/null && (( SECONDS < deadline )); do sleep 1; done
      if kill -0 "$pid" 2>/dev/null; then
        process_pid_matches_jar "$pid" "$FRAMEWORK_CORE_JAR" || {
          echo "ERROR: PID identity changed while stopping; refusing SIGKILL." >&2; return 2;
        }
        kill -KILL "$pid"
      fi
      rm -f "$FRAMEWORK_CORE_PID_FILE"
      ;;
  esac
}

manager_start() {
  case "$FRAMEWORK_CORE_MANAGER" in
    systemd)
      systemctl start "$FRAMEWORK_CORE_SERVICE"
      ;;
    process)
      [[ -d "$FRAMEWORK_CORE_WORKDIR" ]] || { echo "ERROR: work directory does not exist: $FRAMEWORK_CORE_WORKDIR" >&2; return 2; }
      [[ -s "$FRAMEWORK_CORE_JAR" ]] || { echo "ERROR: configured JAR is missing or empty." >&2; return 2; }
      if [[ -n "${FRAMEWORK_CORE_ENV_FILE:-}" ]]; then
        [[ -r "$FRAMEWORK_CORE_ENV_FILE" ]] || { echo "ERROR: env file is not readable: $FRAMEWORK_CORE_ENV_FILE" >&2; return 2; }
        local env_owner env_mode
        env_owner="$(stat -c '%u' "$FRAMEWORK_CORE_ENV_FILE")"
        env_mode="$(stat -c '%a' "$FRAMEWORK_CORE_ENV_FILE")"
        [[ "$env_owner" == "0" ]] || { echo "ERROR: env file must be owned by root." >&2; return 2; }
        (( (8#$env_mode & 077) == 0 )) || { echo "ERROR: env file permissions must not grant group/other access (recommended mode 0600)." >&2; return 2; }
        # This is a trusted, root-owned shell environment file, not an untrusted dotenv file.
        set -a
        # shellcheck source=/dev/null
        source "$FRAMEWORK_CORE_ENV_FILE"
        set +a
      fi
      mkdir -p "$(dirname "$FRAMEWORK_CORE_PID_FILE")" "$(dirname "$FRAMEWORK_CORE_LOG_FILE")"
      if [[ -e "$FRAMEWORK_CORE_PID_FILE" ]]; then
        local existing
        read -r existing < "$FRAMEWORK_CORE_PID_FILE" || true
        if kill -0 "$existing" 2>/dev/null; then
          echo "ERROR: PID file already points to a live process; refusing to start a duplicate." >&2
          return 2
        fi
        rm -f "$FRAMEWORK_CORE_PID_FILE"
      fi
      (
        cd "$FRAMEWORK_CORE_WORKDIR"
        nohup java -jar "$FRAMEWORK_CORE_JAR" >> "$FRAMEWORK_CORE_LOG_FILE" 2>&1 </dev/null &
        echo "$!" > "${FRAMEWORK_CORE_PID_FILE}.tmp"
        mv -f "${FRAMEWORK_CORE_PID_FILE}.tmp" "$FRAMEWORK_CORE_PID_FILE"
      )
      sleep 1
      manager_is_active || { echo "ERROR: Framework Core process exited or PID identity check failed; inspect $FRAMEWORK_CORE_LOG_FILE." >&2; return 1; }
      ;;
  esac
}

manager_show_status() {
  case "$FRAMEWORK_CORE_MANAGER" in
    systemd)
      systemctl --no-pager --full status "$FRAMEWORK_CORE_SERVICE" >&2 || true
      journalctl -u "$FRAMEWORK_CORE_SERVICE" -n 100 --no-pager >&2 || true
      ;;
    process)
      if [[ -n "${FRAMEWORK_CORE_LOG_FILE:-}" && -r "$FRAMEWORK_CORE_LOG_FILE" ]]; then
        tail -n 100 "$FRAMEWORK_CORE_LOG_FILE" >&2 || true
      fi
      ;;
  esac
}

manager_health_check() {
  local timeout="${FRAMEWORK_CORE_HEALTH_TIMEOUT_SECONDS}" expected_codes="${FRAMEWORK_CORE_HEALTH_EXPECTED_CODES}"
  local deadline=$((SECONDS + timeout)) last_code="000"
  while (( SECONDS < deadline )); do
    if manager_is_active; then
      last_code="$(curl --silent --output /dev/null --write-out '%{http_code}' --max-time 5 "$FRAMEWORK_CORE_HEALTH_URL" 2>/dev/null || true)"
      local expected
      for expected in $expected_codes; do
        [[ "$last_code" == "$expected" ]] && { echo "$last_code"; return 0; }
      done
    fi
    sleep 2
  done
  echo "ERROR: health check failed; last HTTP status: $last_code" >&2
  manager_show_status
  return 1
}
