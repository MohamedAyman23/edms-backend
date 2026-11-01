#!/usr/bin/env sh
# Nightly PostgreSQL backup for the production stack (OD-D3: RPO 24 h). Run from the deployment directory by cron:
#   15 2 * * * cd /opt/almanara-edms && ./deploy/backup/pg-backup.sh >> backups/backup.log 2>&1
# Streams a custom-format dump to ./backups on the host (owned by the cron user), verifies it is readable, keeps
# RETENTION_DAYS of them, and runs OFFSITE_CMD (if set) with the dump path, e.g. an `aws s3 cp` to a separate,
# versioned R2 bucket.
set -eu

COMPOSE="docker compose -f docker-compose.prod.yml --env-file .env.prod"
RETENTION_DAYS="${RETENTION_DAYS:-14}"
FILE="backups/edms-$(date -u +%Y%m%dT%H%M%SZ).dump"

mkdir -p backups
umask 077
# shellcheck disable=SC2016 # expanded inside the container
$COMPOSE exec -T postgres sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > "$FILE"
# A dump that cannot be listed is not a backup
$COMPOSE exec -T postgres pg_restore --list < "$FILE" > /dev/null

echo "BACKUP_OK file=$FILE size=$(wc -c < "$FILE")"

if [ -n "${OFFSITE_CMD:-}" ]; then
  $OFFSITE_CMD "$FILE"
  echo "BACKUP_OFFSITE_OK file=$FILE"
fi

find backups -name 'edms-*.dump' -type f -mtime +"$RETENTION_DAYS" -delete
