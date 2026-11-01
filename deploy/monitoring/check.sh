#!/usr/bin/env sh
# Minimum go-live monitoring (OD-D4). Run from the deployment directory every 5 minutes by cron:
#   */5 * * * * cd /opt/almanara-edms && ./deploy/monitoring/check.sh >> backups/monitor.log 2>&1
# Checks container health, dead-letter queue depth, disk usage and recent ERROR markers. Any failure is posted to
# ALERT_WEBHOOK_URL (Slack/Teams-compatible JSON). When everything passes it pings HEARTBEAT_URL, a dead-man's switch
# (e.g. healthchecks.io) that alerts if the pings stop, so a dead host is reported too.
set -u

COMPOSE="docker compose -f docker-compose.prod.yml --env-file .env.prod"
DISK_LIMIT_PCT="${DISK_LIMIT_PCT:-80}"
LOG_WINDOW="${LOG_WINDOW:-5m}"
FAILURES=""

fail() { FAILURES="${FAILURES}$1; "; }

for svc in app postgres redis redis-security rabbitmq proxy; do
  id="$($COMPOSE ps -q "$svc")"
  if [ -z "$id" ]; then fail "$svc not running"; continue; fi
  state="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id")"
  case "$state" in healthy|running) ;; *) fail "$svc $state" ;; esac
done

# Dead-letter queues must stay empty: every message there needs an operator (runbook "Dead letters")
dlq="$($COMPOSE exec -T rabbitmq rabbitmqctl -q list_queues name messages 2>/dev/null | awk '$1 ~ /dlq$/ && $2 > 0 {print $1"="$2}')"
[ -n "$dlq" ] && fail "dead letters: $dlq"

disk="$(df -P . | awk 'NR==2 {gsub("%","",$5); print $5}')"
[ "$disk" -ge "$DISK_LIMIT_PCT" ] && fail "disk ${disk}%"

errors="$($COMPOSE logs --since "$LOG_WINDOW" --no-log-prefix app 2>/dev/null \
  | grep -E ' ERROR |_FAILED|_ERROR|DEAD_LETTERED|BOOTSTRAP_NO_ADMINISTRATOR|SECURITY_REDIS_' | wc -l)"
[ "$errors" -gt 0 ] && fail "$errors error lines in app log (last $LOG_WINDOW)"

if [ -n "$FAILURES" ]; then
  echo "$(date -u +%FT%TZ) MONITOR_ALERT $FAILURES"
  if [ -n "${ALERT_WEBHOOK_URL:-}" ]; then
    curl -fsS -m 10 -H 'Content-Type: application/json' \
      -d "{\"text\":\"Almanara EDMS alert on $(hostname): ${FAILURES}\"}" "$ALERT_WEBHOOK_URL" > /dev/null
  fi
  exit 1
fi

echo "$(date -u +%FT%TZ) MONITOR_OK"
[ -n "${HEARTBEAT_URL:-}" ] && curl -fsS -m 10 "$HEARTBEAT_URL" > /dev/null
exit 0
