#!/bin/bash
# Dumps the production PostgreSQL database to ~/portfolio-backend/backups and keeps 7 days locally.
# If DB_BACKUP_S3_BUCKET is set, also copies the dump to that private bucket under db-backups/.
# The image bucket (AWS_PORTFOLIO_S3_BUCKET) is served by the public CDN, so the script refuses
# to upload there. See ai_docs/ai_deployment_strategy.md, "Database Backup & Recovery".
set -eo pipefail

BACKUP_DIR="$HOME/portfolio-backend/backups"
CONTAINER_NAME="portfolio-postgres"
KEEP_DAYS=7

ENV_FILE="$HOME/portfolio-backend/.env"
if [ -f "$ENV_FILE" ]; then
  set -a
  # shellcheck source=/dev/null
  source "$ENV_FILE"
  set +a
fi

DB_NAME="${POSTGRES_DB:-edens_zac}"
DB_USER="${POSTGRES_USER:-zedens}"
DATE=$(date +%Y%m%d_%H%M%S)
BACKUP_FILE="$BACKUP_DIR/postgres_${DB_NAME}_${DATE}.sql.gz"

mkdir -p "$BACKUP_DIR"
chmod 700 "$BACKUP_DIR"

echo "Backing up PostgreSQL database: $DB_NAME"
docker exec "$CONTAINER_NAME" pg_dump -U "$DB_USER" "$DB_NAME" | gzip > "$BACKUP_FILE"
chmod 600 "$BACKUP_FILE"

echo "Backup saved: $BACKUP_FILE ($(du -h "$BACKUP_FILE" | cut -f1))"

echo "Removing backups older than $KEEP_DAYS days..."
find "$BACKUP_DIR" -name "postgres_*.sql.gz" -mtime +"$KEEP_DAYS" -delete

if [ -z "$DB_BACKUP_S3_BUCKET" ]; then
  echo "DB_BACKUP_S3_BUCKET is not set: skipping the S3 copy. The dump is on this host only."
elif [ "$DB_BACKUP_S3_BUCKET" = "$AWS_PORTFOLIO_S3_BUCKET" ]; then
  echo "ERROR: DB_BACKUP_S3_BUCKET equals AWS_PORTFOLIO_S3_BUCKET. That bucket is public through" >&2
  echo "       the image CDN. Set DB_BACKUP_S3_BUCKET to the private backup bucket. Not uploading." >&2
  exit 1
elif ! command -v aws &> /dev/null; then
  echo "ERROR: DB_BACKUP_S3_BUCKET is set but the AWS CLI is not installed. Not uploading." >&2
  exit 1
else
  echo "Copying backup to s3://$DB_BACKUP_S3_BUCKET/db-backups/ ..."
  aws s3 cp "$BACKUP_FILE" "s3://$DB_BACKUP_S3_BUCKET/db-backups/" --storage-class STANDARD_IA
  echo "S3 copy complete"
fi

echo "Backup complete"
