#!/bin/bash
# Dumps the production PostgreSQL database to ~/portfolio-backend/backups and keeps 7 days locally.
# If DB_BACKUP_S3_BUCKET is set, also copies the dump to that private bucket under db-backups/.
# The image bucket (AWS_PORTFOLIO_S3_BUCKET) is served by the public CDN, so the script refuses
# to upload there. BACKUP_HEALTHCHECK_URL is pinged only after a verified dump reached S3; with the
# URL set and no bucket the run fails. With neither set it is a local-only backup and exits 0.
# See ai_docs/ai_deployment_strategy.md.
set -eo pipefail
umask 077

# shellcheck source=scripts/backup-env.sh
source "$(dirname "${BASH_SOURCE[0]}")/backup-env.sh"
load_backup_env POSTGRES_DB POSTGRES_USER AWS_PORTFOLIO_S3_BUCKET DB_BACKUP_S3_BUCKET \
  AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_DEFAULT_REGION AWS_REGION BACKUP_HEALTHCHECK_URL
export AWS_DEFAULT_REGION="${AWS_DEFAULT_REGION:-${AWS_REGION:-us-west-2}}"

BACKUP_DIR="$HOME/portfolio-backend/backups"
CONTAINER_NAME="portfolio-postgres"
KEEP_DAYS=7
MIN_DUMP_BYTES="${MIN_DUMP_BYTES:-10240}"
DB_NAME="${POSTGRES_DB:-edens_zac}"
DB_USER="${POSTGRES_USER:-zedens}"
DATE=$(date +%Y%m%d_%H%M%S)
BACKUP_FILE="$BACKUP_DIR/postgres_${DB_NAME}_${DATE}.sql.gz"
PARTIAL_FILE="$BACKUP_FILE.partial"

if [ -n "$DB_BACKUP_S3_BUCKET" ]; then
  if ! [[ $DB_BACKUP_S3_BUCKET =~ ^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$ ]]; then
    echo "ERROR: DB_BACKUP_S3_BUCKET must be a bare bucket name (no s3://, slash or path)." >&2
    exit 1
  fi
  if [ "$DB_BACKUP_S3_BUCKET" = "$AWS_PORTFOLIO_S3_BUCKET" ]; then
    echo "ERROR: DB_BACKUP_S3_BUCKET equals AWS_PORTFOLIO_S3_BUCKET. That bucket is public through" >&2
    echo "       the image CDN. Set DB_BACKUP_S3_BUCKET to the private backup bucket." >&2
    exit 1
  fi
  if ! command -v aws &> /dev/null; then
    echo "ERROR: DB_BACKUP_S3_BUCKET is set but the AWS CLI is not installed." >&2
    exit 1
  fi
fi

mkdir -p "$BACKUP_DIR"
chmod 700 "$BACKUP_DIR"
trap 'rm -f "$PARTIAL_FILE"' EXIT

echo "Backing up PostgreSQL database: $DB_NAME"
docker exec "$CONTAINER_NAME" pg_dump -U "$DB_USER" "$DB_NAME" | gzip > "$PARTIAL_FILE"
if ! gzip -t "$PARTIAL_FILE"; then
  echo "ERROR: the dump is not a valid gzip file. Not keeping it." >&2
  exit 1
fi
DUMP_BYTES=$(wc -c < "$PARTIAL_FILE" | tr -d ' ')
if [ "$DUMP_BYTES" -lt "$MIN_DUMP_BYTES" ]; then
  echo "ERROR: the dump is $DUMP_BYTES bytes, under the $MIN_DUMP_BYTES-byte minimum. Not keeping it." >&2
  exit 1
fi
mv "$PARTIAL_FILE" "$BACKUP_FILE"

echo "Backup saved: $BACKUP_FILE ($(du -h "$BACKUP_FILE" | cut -f1))"

echo "Removing backups older than $KEEP_DAYS days..."
find "$BACKUP_DIR" -name "postgres_*.sql.gz" -mtime +"$KEEP_DAYS" -delete
find "$BACKUP_DIR" -name "postgres_*.sql.gz.partial" -delete

if [ -z "$DB_BACKUP_S3_BUCKET" ]; then
  if [ -n "$BACKUP_HEALTHCHECK_URL" ]; then
    echo "ERROR: BACKUP_HEALTHCHECK_URL is set but DB_BACKUP_S3_BUCKET is not. The dump is on this" >&2
    echo "       host only. Not pinging the health check." >&2
    exit 1
  fi
  echo "DB_BACKUP_S3_BUCKET is not set: skipping the S3 copy. The dump is on this host only."
  echo "Backup complete (local only)"
  exit 0
fi

echo "Copying backup to s3://$DB_BACKUP_S3_BUCKET/db-backups/ ..."
aws s3 cp "$BACKUP_FILE" "s3://$DB_BACKUP_S3_BUCKET/db-backups/" --storage-class STANDARD_IA
echo "S3 copy complete"

if [ -n "$BACKUP_HEALTHCHECK_URL" ]; then
  if curl -fs -m 10 --retry 3 -o /dev/null "$BACKUP_HEALTHCHECK_URL"; then
    echo "Health check pinged"
  else
    echo "WARNING: health check ping failed. The monitor will report this run as missed." >&2
  fi
fi

echo "Backup complete"
