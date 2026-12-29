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

# Canonicalize a JAR path. Relative paths are resolved against base_dir.
manager_canonicalize_jar_path() {
  local jar_arg="$1"
  local base_dir="${2:-}"
  local candidate
  if [[ -z "$jar_arg" ]]; then
    return 1
  fi
  if [[ "$jar_arg" = /* ]]; then
    candidate="$jar_arg"
  else
    [[ -n "$base_dir" ]] || return 1
    candidate="$base_dir/$jar_arg"
  fi
  if [[ -e "$candidate" || -L "$candidate" ]]; then
    readlink -f "$candidate"
  else
    # Path may be temporarily missing during clean rebuild; still normalize for comparison.
    if command -v realpath >/dev/null 2>&1; then
      realpath -m "$candidate"
    else
      printf '%s\n' "$candidate"
    fi
  fi
}

manager_resolve_jar() {
  case "$FRAMEWORK_CORE_MANAGER" in
    systemd)
      local exec_start working_directory
      exec_start="$(systemctl show "$FRAMEWORK_CORE_SERVICE" --property=ExecStart --value)"
      working_directory="$(systemctl show "$FRAMEWORK_CORE_SERVICE" --property=WorkingDirectory --value)"
      [[ -n "$working_directory" && "$working_directory" != "/" ]] || working_directory=""
      # Collect jar-looking tokens from ExecStart (absolute or relative).
      local -a tokens=()
      local -a resolved=()
      local token canon
      # shellcheck disable=SC2207
      mapfile -t tokens < <(grep -oE '[^ ;"]+\.jar' <<<"$exec_start" || true)
      for token in "${tokens[@]}"; do
        if [[ "$token" = /* ]]; then
          canon="$(manager_canonicalize_jar_path "$token")" || continue
        else
          [[ -n "$working_directory" ]] || continue
          canon="$(manager_canonicalize_jar_path "$token" "$working_directory")" || continue
        fi
        [[ -f "$canon" ]] || continue
        resolved+=("$canon")
      done
      # Unique resolved paths only.
      local -A seen=()
      local -a unique=()
      for canon in "${resolved[@]}"; do
        [[ -n "${seen[$canon]:-}" ]] && continue
        seen[$canon]=1
        unique+=("$canon")
      done
      if [[ "${#unique[@]}" -ne 1 ]]; then
        echo "ERROR: cannot unambiguously resolve the JAR from systemd ExecStart." >&2
        echo "Configure ExecStart to reference exactly one JAR path (absolute preferred)." >&2
        echo "ExecStart: $exec_start" >&2
        return 2
      fi
      printf '%s\n' "${unique[0]}"
      ;;
    process)
      [[ -e "$FRAMEWORK_CORE_JAR" || -L "$FRAMEWORK_CORE_JAR" ]] || {
        echo "ERROR: configured JAR does not exist: $FRAMEWORK_CORE_JAR" >&2; return 2;
      }
      manager_canonicalize_jar_path "$FRAMEWORK_CORE_JAR"
      ;;
  esac
}

# True when pid is a java process whose -jar argument canonicalizes to expected_jar.
process_pid_matches_jar() {
  local pid="$1" expected_jar="$2"
  [[ "$pid" =~ ^[0-9]+$ && -r "/proc/$pid/cmdline" && -e "/proc/$pid/exe" ]] || return 1
  [[ "$(basename "$(readlink -f "/proc/$pid/exe")")" == java ]] || return 1
  local expected_real cwd
  expected_real="$(manager_canonicalize_jar_path "$expected_jar")" || return 1
  cwd="$(readlink -f "/proc/$pid/cwd" 2>/dev/null || true)"
  local -a argv
  mapfile -d '' -t argv < "/proc/$pid/cmdline" || true
  local i jar_arg actual_real
  for ((i=0; i+1<${#argv[@]}; i++)); do
    if [[ "${argv[$i]}" == "-jar" ]]; then
      jar_arg="${argv[$((i+1))]}"
      actual_real="$(manager_canonicalize_jar_path "$jar_arg" "$cwd" 2>/dev/null || true)"
      [[ -n "$actual_real" && "$actual_real" == "$expected_real" ]] && return 0
    fi
  done
  return 1
}

manager_adopt_existing_process() {
  # Adopt a nohup process started before a PID file existed.
  # Match by canonical JAR path so relative -jar args (resolved via /proc/<pid>/cwd) work.
  local expected_real
  expected_real="$(manager_canonicalize_jar_path "$FRAMEWORK_CORE_JAR")" || {
    echo "ERROR: configured JAR cannot be resolved: $FRAMEWORK_CORE_JAR" >&2
    return 2
  }
  local proc pid count=0 found="" cwd jar_arg actual_real
  local -a argv
  for proc in /proc/[0-9]*/cmdline; do
    [[ -r "$proc" ]] || continue
    pid="${proc#/proc/}"
    pid="${pid%/cmdline}"
    [[ -e "/proc/$pid/exe" ]] || continue
    [[ "$(basename "$(readlink -f "/proc/$pid/exe" 2>/dev/null || true)")" == java ]] || continue
    cwd="$(readlink -f "/proc/$pid/cwd" 2>/dev/null || true)"
    [[ -n "$cwd" ]] || continue
    argv=()
    mapfile -d '' -t argv < "$proc" 2>/dev/null || true
    local i
    for ((i=0; i+1<${#argv[@]}; i++)); do
      if [[ "${argv[$i]}" == "-jar" ]]; then
        jar_arg="${argv[$((i+1))]}"
        actual_real="$(manager_canonicalize_jar_path "$jar_arg" "$cwd" 2>/dev/null || true)"
        if [[ -n "$actual_real" && "$actual_real" == "$expected_real" ]]; then
          found="$pid"
          count=$((count + 1))
          break
        fi
      fi
    done
  done
  if [[ "$count" -ne 1 ]]; then
    [[ "$count" -eq 0 ]] && echo "ERROR: no process matches configured JAR: $FRAMEWORK_CORE_JAR (resolved: $expected_real)" >&2
    [[ "$count" -gt 1 ]] && echo "ERROR: multiple processes match configured JAR; refusing ambiguous adoption." >&2
    return 1
  fi
  mkdir -p "$(dirname "$FRAMEWORK_CORE_PID_FILE")"
  printf '%s\n' "$found" > "${FRAMEWORK_CORE_PID_FILE}.tmp"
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
        export LOADER_PATH="${LOADER_PATH:-${FRAMEWORK_CORE_STARTUP_PLUGIN_DIR:-$(dirname "$FRAMEWORK_CORE_JAR")/startup-plugins}}"
        # Always start with the configured absolute JAR path so later adopts are stable.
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
