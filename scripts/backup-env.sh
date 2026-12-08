#!/bin/bash
# Sourced by backup-postgres.sh and restore-postgres.sh so both read the same settings.
# load_backup_env exports only the keys it is given, read with grep from ~/portfolio-backend/.env
# rather than sourcing the file, so a value with spaces cannot break the scripts. A variable
# already set in the environment wins over the file.

BACKUP_ENV_FILE="${BACKUP_ENV_FILE:-$HOME/portfolio-backend/.env}"

backup_env_value() {
  { grep -E "^[[:space:]]*(export[[:space:]]+)?$1=" "$BACKUP_ENV_FILE" || true; } | tail -n1 \
    | cut -d= -f2- | sed -E 's/^[[:space:]]+|[[:space:]]+$//g; s/^"(.*)"$/\1/; s/^'"'"'(.*)'"'"'$/\1/'
}

load_backup_env() {
  local key value
  [ -f "$BACKUP_ENV_FILE" ] || return 0
  for key in "$@"; do
    if [ -z "${!key}" ]; then
      value="$(backup_env_value "$key")"
      if [ -n "$value" ]; then
        export "$key=$value"
      fi
    fi
  done
}
