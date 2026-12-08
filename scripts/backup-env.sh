#!/bin/bash
# Sourced by backup-postgres.sh and restore-postgres.sh so both read the same settings.
# load_backup_env exports only the keys it is given, read from ~/portfolio-backend/.env without
# sourcing it. Values are parsed the way Docker Compose reads .env: spaces around "=" are allowed,
# quoted values are taken as written, and an unquoted value ends at " #". A variable already set
# in the environment wins. A missing or unreadable file is an error, not "nothing set".

BACKUP_ENV_FILE="${BACKUP_ENV_FILE:-$HOME/portfolio-backend/.env}"

backup_env_value() {
  local line value
  line="$(grep -E "^[[:space:]]*(export[[:space:]]+)?$1[[:space:]]*=" "$BACKUP_ENV_FILE" | tail -n1)" \
    || [ $? -eq 1 ] || return 2
  [ -n "$line" ] || return 0
  value="$(printf '%s' "${line#*=}" | sed -E 's/^[[:space:]]+//')"
  case "$value" in
    \"*) value="${value#\"}"; value="${value%%\"*}" ;;
    \'*) value="${value#\'}"; value="${value%%\'*}" ;;
    *) value="$(printf '%s' "$value" | sed -E 's/[[:space:]]+#.*$//; s/[[:space:]]+$//')" ;;
  esac
  printf '%s' "$value"
}

load_backup_env() {
  local key value
  if [ ! -r "$BACKUP_ENV_FILE" ]; then
    echo "ERROR: cannot read $BACKUP_ENV_FILE" >&2
    return 1
  fi
  for key in "$@"; do
    if [ -z "${!key}" ]; then
      value="$(backup_env_value "$key")" || {
        echo "ERROR: failed to read $key from $BACKUP_ENV_FILE" >&2
        return 1
      }
      if [ -n "$value" ]; then
        export "$key=$value"
      fi
    fi
  done
}
