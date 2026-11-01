#!/usr/bin/env sh
# Restores a dump made by pg-backup.sh (OD-D3: RTO 4 h; rehearse before go-live, see production-runbook.md).
#   ./deploy/backup/pg-restore.sh backups/edms-YYYYMMDDTHHMMSSZ.dump [target-database]
# Without a target database it restores into a scratch database "<DB_NAME>_restore_check" and leaves production alone:
# that is the restore drill. Restoring over production requires TARGET=<DB_NAME> and the app stopped.
set -eu

DUMP="${1:?usage: pg-restore.sh <backups/file.dump> [target-database]}"
COMPOSE="docker compose -f docker-compose.prod.yml --env-file .env.prod"
# Read the one value needed; .env.prod is never executed as shell (secrets may contain shell metacharacters)
DB_NAME="$(sed -n 's/^DB_NAME=//p' .env.prod | tail -n 1)"
[ -n "$DB_NAME" ] || { echo "DB_NAME is not set in .env.prod" >&2; exit 1; }
TARGET="${2:-${DB_NAME}_restore_check}"
case "$TARGET" in *[!A-Za-z0-9_]*) echo "Invalid database name: $TARGET" >&2; exit 1 ;; esac

if [ "$TARGET" = "$DB_NAME" ] && $COMPOSE ps --status running --services | grep -qx app; then
  echo "Stop the app first: $COMPOSE stop app" >&2
  exit 1
fi

# shellcheck disable=SC2016 # $POSTGRES_USER is expanded inside the container
$COMPOSE exec -T postgres sh -c 'dropdb -U "$POSTGRES_USER" --if-exists "'"$TARGET"'" && createdb -U "$POSTGRES_USER" "'"$TARGET"'"'
# shellcheck disable=SC2016
$COMPOSE exec -T postgres sh -c 'pg_restore -U "$POSTGRES_USER" -d "'"$TARGET"'" --no-owner --exit-on-error' < "$DUMP"

# Sanity check: Flyway history and row counts of the core tables
# shellcheck disable=SC2016
$COMPOSE exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "'"$TARGET"'" -At' <<'SQL'
SELECT 'flyway_max_version=' || max(version::int) FROM edms.flyway_schema_history WHERE success;
SELECT 'users=' || count(*) FROM edms.users;
SELECT 'shipments=' || count(*) FROM edms.shipments;
SELECT 'generated_documents=' || count(*) FROM edms.generated_documents;
SQL

echo "RESTORE_OK target=$TARGET dump=$DUMP"
