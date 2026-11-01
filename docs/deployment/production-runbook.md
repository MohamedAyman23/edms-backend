# Production runbook (v1)

Single Linux VM, Docker Compose, one app instance. Everything below runs from the deployment directory
(e.g. `/opt/almanara-edms`) as a user in the `docker` group.

```
COMPOSE="docker compose -f docker-compose.prod.yml --env-file .env.prod"
```

## 1. Topology and constraints

| Component | Exposure | Notes |
|---|---|---|
| `proxy` (Caddy) | 80/443 public | TLS via ACME for `EDMS_DOMAIN`; `/actuator/**` answers 404 |
| `app` | internal only (`expose: 8080`) | prod profile; trusts `X-Forwarded-*` only from the proxy's fixed address 172.30.0.10 |
| `postgres`, `redis`, `redis-security`, `rabbitmq` | internal only | every credential required; both Redis servers password-protected |

- **Single instance only.** Scheduled jobs (outbox relay, retention, cleanup worker) have no cross-instance lock.
  Never run two `app` containers against one database.
- Minimum VM: 4 vCPU, 8 GB RAM, 100 GB SSD (container limits total about 7 GB). Open only 22 (restricted), 80 and 443.
- Self-registration is off in production, and the app refuses to start if it is enabled there
  (`REGISTRATION_ENABLED_IN_PROD`). The first administrator comes from `BOOTSTRAP_ADMIN_*` (section 3).
- The Compose network uses the subnet 172.30.0.0/24. If it collides with a host network, change it and the proxy's
  `ipv4_address` together, and set `TRUSTED_PROXY_REGEX` (escaped dots) to the new proxy address.
- If a CDN or load balancer (e.g. Cloudflare) is put in front of Caddy, configure Caddy `trusted_proxies` for it.
  Otherwise every client appears with the CDN's address and the per-IP login throttle counts them together.

## 2. One-time host setup

1. Install Docker Engine and the Compose plugin; enable automatic security updates.
2. Clone the release tag, then create the secrets:
   ```
   cp .env.prod.example .env.prod && chmod 600 .env.prod      # fill every value (openssl rand -hex 32)
   mkdir -m 700 secrets && echo "requirepass <REDIS_PASSWORD>" > secrets/redis-auth.conf && chmod 644 secrets/redis-auth.conf
   mkdir -p backups
   ```
3. Point the `EDMS_DOMAIN` DNS record at the VM before the first start (Caddy needs it to obtain the certificate).
4. R2: use a dedicated production bucket with **object versioning on** and a lifecycle rule that expires
   non-current versions after 30 days. Create a second, separate bucket (different credentials) for database backups.
5. Install the cron entries from `deploy/backup/pg-backup.sh` and `deploy/monitoring/check.sh`. Set
   `ALERT_WEBHOOK_URL`, `HEARTBEAT_URL` and `OFFSITE_CMD` in the crontab environment.
6. Configure an external uptime check on `https://EDMS_DOMAIN/` (any HTTP answer = up; also alerts on certificate expiry).

## 3. First deployment

```
export GIT_COMMIT=$(git rev-parse HEAD)            # recorded in the image and build-info.properties
$COMPOSE build app
$COMPOSE config > /tmp/effective.yml               # review: no guest, no localhost CORS, no empty secret
$COMPOSE up -d
$COMPOSE logs -f app                               # wait for "Started EdmsApplication"
```

Expected first-start log markers:
- Flyway applies V1..V38 on the empty database.
- `BOOTSTRAP_ADMIN_CREATED username=...`. If you see `BOOTSTRAP_NO_ADMINISTRATOR` or `BOOTSTRAP_ADMIN_REJECTED`, fix
  `BOOTSTRAP_ADMIN_*` in `.env.prod` and restart the app.

Then:
1. Log in as the bootstrap administrator and **change the password**.
2. Remove the three `BOOTSTRAP_ADMIN_*` lines from `.env.prod`, then run `$COMPOSE up -d app`.
3. Load master data through the controlled import (OD-A6).
4. Run the smoke test (section 6).

## 4. Upgrade (every release)

1. `./deploy/backup/pg-backup.sh`. Never deploy without a fresh, listed dump.
2. `git fetch --tags && git checkout <release-tag>`, set `EDMS_IMAGE_TAG` to the new version in `.env.prod`.
3. `GIT_COMMIT=$(git rev-parse HEAD) $COMPOSE build app && $COMPOSE up -d app`
4. Watch `$COMPOSE logs -f app` until it has started, then run the smoke test.

**First upgrade of a broker that ran a pre-1.0 build:** the legacy queues `edms.email.queue` and `edms.email.dlq` are
no longer declared or consumed. Check that both are empty, then delete them:
`$COMPOSE exec rabbitmq rabbitmqctl delete_queue edms.email.queue` (and `edms.email.dlq`). A fresh production broker
never has them.

**Rollback policy (OD-C5): fix forward.** Flyway migrations are not reversible. If a release must be withdrawn:
stop the app, restore the pre-upgrade dump (section 5) over production, start the previous image tag
(`EDMS_IMAGE_TAG=<previous>`), and record the incident. Documents uploaded to R2 after the backup stay in the bucket.
R2 versioning keeps the overwritten ones.

## 5. Backup and restore (OD-D3: RPO 24 h, RTO 4 h)

- Nightly: `deploy/backup/pg-backup.sh` streams `backups/edms-<UTC>.dump` (mode 600, owned by the cron user),
  verifies it with `pg_restore --list`, copies it offsite (`OFFSITE_CMD`), and keeps 14 days locally.
- R2 objects are protected by bucket versioning. Restoring the database to time T and keeping current objects is safe:
  rows can only point at objects that existed at T, and versioning keeps those.
- **Restore drill (before go-live, then quarterly):** `./deploy/backup/pg-restore.sh backups/<file>.dump` restores
  into `<DB_NAME>_restore_check`, leaving production alone, and prints the Flyway version and row counts. Record the
  duration. Drop the scratch database afterwards.
- **Real restore:** `$COMPOSE stop app`, then `./deploy/backup/pg-restore.sh backups/<file>.dump <DB_NAME>`, then
  `$COMPOSE up -d app`.

## 6. Smoke test

1. `curl -I https://EDMS_DOMAIN/actuator/health` gives **404** (SEC-01 at the proxy).
2. `nc -zv <vm-ip> 8080 5432 6379 5672` from outside: all **refused**.
3. `POST /api/v1/auth/register` gives **403** (registration disabled).
4. Log in, create a shipment (status `PLANNED`), generate one document, download it, send one test email.
5. `$COMPOSE exec redis redis-cli ping` gives `NOAUTH` (password enforced); the same for `redis-security`.

## 7. Monitoring and alerts (OD-D4)

`deploy/monitoring/check.sh` (every 5 min) alerts on:
- a container that is not healthy or running
- a non-empty dead-letter queue (`edms.document.dlq`, `edms.email.delivery.dlq`)
- disk usage at or above 80 %
- ERROR lines or failure markers in the last 5 min of app logs

A missing heartbeat means the host or the cron job is down.

**Dead letters:** both dead-letter queues are consumed by the app. A dead-lettered document or email is marked
`FAILED` in its row, which is the durable record, and the app logs an ERROR marker (`EMAIL_DELIVERY_DEAD_LETTERED`,
or the document recoverer's ERROR line), which `check.sh` alerts on. A queue that keeps a depth above 0 means its
consumer is failing, so check the app log. Dead-letter messages carry only an error code (`x-error-code`), never
exception text; the server log at ERROR has the detail. Fix the cause, then retry through the API (document retry
endpoints, send the email again).

**Government File storage cleanup:** see
`specs/011-shipment-document-auto-generation/government-file-storage-cleanup-runbook.md`. Its markers are visible
because the prod log level for `com.almanara.edms` is INFO.

## 8. Security operations

- Rotate `JWT_SECRET` to sign out all sessions, after any suspected compromise. Restart the app afterwards.
- Pre-V16 audit rows may contain plaintext passwords (OD-B7). Rotate every credential that existed before V16, and
  restrict database access to operators.
- Signed download links are valid for at most 300 s.
- An administrator account can be locked, disabled or changed only by another administrator. Every status change is
  audited (`ACCOUNT_STATUS_CHANGE`).
- Login, register and reset-password fail closed (503) while the security Redis is down.

## 9. Java runtime gate (OD-D1)

The runtime image is `RUNTIME_IMAGE` in `Dockerfile.prod`. When the first eligible patched Java 21 build is
published, rebuild the release candidate with `--build-arg RUNTIME_IMAGE=<image>@sha256:<digest>`, then rerun the smoke
test. Review this gate on the date set in the decision record.
