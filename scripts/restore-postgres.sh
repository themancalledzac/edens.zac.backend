#!/bin/bash
# Restores a backup-postgres.sh dump into an EMPTY database in the portfolio-postgres container.
# The dump has no DROP statements, so restoring over live tables cannot work. The script refuses
# a target that already has tables, and runs psql with ON_ERROR_STOP=1 in one transaction so a
# failed restore leaves nothing half-loaded. See ai_docs/ai_deployment_strategy.md for the steps.
set -eo pipefail

# shellcheck source=scripts/backup-env.sh
source "$(dirname "${BASH_SOURCE[0]}")/backup-env.sh"
load_backup_env POSTGRES_DB POSTGRES_USER

CONTAINER_NAME="portfolio-postgres"
DB_USER="${POSTGRES_USER:-zedens}"

if [ -z "$1" ]; then
  echo "Usage: $0 <backup-file.sql.gz> [target-db]"
  echo ""
  echo "target-db defaults to \$POSTGRES_DB (or edens_zac). It must exist and be empty."
  echo ""
  echo "Available backups:"
  ls -lh ~/portfolio-backend/backups/postgres_*.sql.gz 2>/dev/null || echo "  No backups found"
  exit 1
fi

BACKUP_FILE="$1"
TARGET_DB="${2:-${POSTGRES_DB:-edens_zac}}"

if [ ! -f "$BACKUP_FILE" ]; then
  echo "ERROR: Backup file not found: $BACKUP_FILE"
  exit 1
fi

TABLE_COUNT=$(docker exec "$CONTAINER_NAME" psql -U "$DB_USER" -d "$TARGET_DB" -tAc \
  "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'")

if [ "$TABLE_COUNT" != "0" ]; then
  echo "ERROR: Database '$TARGET_DB' already has $TABLE_COUNT tables. Restore into an empty database."
  echo ""
  echo "To replace the live database, stop the app first, then recreate it:"
  echo "  (cd ~/portfolio-backend/repo && docker compose stop backend)"
  echo "  docker exec $CONTAINER_NAME dropdb --force -U $DB_USER $TARGET_DB"
  echo "  docker exec $CONTAINER_NAME createdb -U $DB_USER -O $DB_USER $TARGET_DB"
  echo ""
  echo "To test a backup without touching the live database, restore into a scratch one:"
  echo "  docker exec $CONTAINER_NAME createdb -U $DB_USER restore_check"
  echo "  $0 $BACKUP_FILE restore_check"
  exit 1
fi

echo "Restoring $BACKUP_FILE into empty database '$TARGET_DB'"
read -r -p "Continue? (y/N): " confirm
if [ "$confirm" != "y" ] && [ "$confirm" != "Y" ]; then
  echo "Cancelled"
  exit 0
fi

gunzip -c "$BACKUP_FILE" | docker exec -i "$CONTAINER_NAME" \
  psql -U "$DB_USER" -d "$TARGET_DB" -v ON_ERROR_STOP=1 --single-transaction -q

echo "Restore complete"
