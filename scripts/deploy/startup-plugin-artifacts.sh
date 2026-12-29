#!/usr/bin/env bash
# Artifact pairing only. The caller owns process stop/start and health validation.

startup_plugin_directory() {
  local core_jar="$1"
  local plugin_dir="${FRAMEWORK_CORE_STARTUP_PLUGIN_DIR:-$(dirname "$core_jar")/startup-plugins}"
  [[ "$plugin_dir" = /* ]] || { echo "ERROR: startup plugin directory must be absolute." >&2; return 2; }
  plugin_dir="${plugin_dir%/}"
  [[ -n "$plugin_dir" && "$(basename "$plugin_dir")" != . && "$(basename "$plugin_dir")" != .. ]] || {
    echo "ERROR: startup plugin directory must identify a dedicated directory." >&2; return 2;
  }
  printf '%s\n' "$plugin_dir"
}

backup_startup_plugins() {
  local core_jar="$1" backup_jar="$2" plugin_dir
  plugin_dir="$(startup_plugin_directory "$core_jar")" || return
  mkdir -p "${backup_jar}.startup-plugins"
  if [[ -d "$plugin_dir" ]]; then
    cp -a "$plugin_dir/." "${backup_jar}.startup-plugins/"
  fi
}

restore_startup_plugins() {
  local core_jar="$1" backup_jar="$2" plugin_dir replacement previous
  plugin_dir="$(startup_plugin_directory "$core_jar")" || return
  mkdir -p "$(dirname "$plugin_dir")"
  replacement="$(mktemp -d "$(dirname "$plugin_dir")/.startup-plugins.restore.XXXXXX")" || return
  if [[ -d "${backup_jar}.startup-plugins" ]]; then
    if ! cp -a "${backup_jar}.startup-plugins/." "$replacement/"; then
      rm -rf "$replacement"
      return 1
    fi
  fi
  # Old backups without a plugin snapshot represent the former self-contained Core.
  previous="${replacement}.previous"
  if [[ -e "$plugin_dir" ]]; then mv "$plugin_dir" "$previous" || return; fi
  if ! mv "$replacement" "$plugin_dir"; then
    [[ ! -e "$previous" ]] || mv "$previous" "$plugin_dir"
    return 1
  fi
  rm -rf "$previous"
}
