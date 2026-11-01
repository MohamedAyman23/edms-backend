# Go-live closure register (v1.0.0)

Date: 2026-11-01. Source: the project-wide assessment (open issues OI-01..OI-38, Owner decisions OD-*). The owner
approved the recommended answers to OD-A1, A2, A3, A4, A6, B1, B2, B4, B5, B8, D1, D2, D3 and D4 and asked for every
issue to be closed.

Status values:
- **Fixed**: code or config changed, with tests.
- **Ready**: the artefact exists; it is executed at deploy or UAT time.
- **Owner/legal**: needs a person outside engineering; it cannot be closed in code.

## Release blockers

| ID | Issue | Status | Resolution |
|---|---|---|---|
| OI-01 | S3: registration open on an empty database | Fixed | `app.security.registration.enabled` (default false; prod forces false, and `RegistrationProductionGuard` refuses to start if it is overridden). First admin from `BOOTSTRAP_ADMIN_*` (`BootstrapAdministratorInitializer`, race-safe role lock). `/register` throttled per IP. `RegistrationAndShipmentCreateIT` checks the 403 against a started app |
| OI-02 | App published on all interfaces | Fixed | Standalone `docker-compose.prod.yml`: the app only `expose`s 8080, and only the proxy publishes 80/443 (`ComposeProductionTopologyTest`) |
| OI-03 | No TLS/proxy; forwarded headers off | Fixed | Caddy with automatic TLS (`deploy/caddy/Caddyfile`, actuator 404). Prod `forward-headers-strategy=native`, trusting only the proxy's fixed address 172.30.0.10 |
| OI-04 | Baseline uncommitted | Fixed | Committed as its own commit before the hardening commits |
| OI-05 | Java 21 gate | Ready | `RUNTIME_IMAGE` build argument; rebuild the RC on the first eligible patched build (runbook section 9). Applies to the RC image only (OD-D1) |
| OI-06 | No backup/restore | Ready | `deploy/backup/pg-backup.sh` and `pg-restore.sh` (restore drill into a scratch database), R2 versioning (runbook section 5). Drill to run on the VM |
| OI-07 | No alerting | Ready | `deploy/monitoring/check.sh` (container health, DLQ depth, disk, ERROR markers, heartbeat) plus an external uptime check |
| OI-08 | V35–V38 unrehearsed | Fixed by decision | Production starts empty (OD-A6), so V1..V38 run on a fresh database. The full suite runs the chain on Testcontainers |
| OI-09 | No deployment target | Ready | Single VM with Docker Compose (OD-D2); sizing and setup in the runbook |
| OI-10 | Redis unauthenticated | Fixed | Both prod Redis servers use `requirepass` from `secrets/redis-auth.conf`, and the app passes `REDIS_PASSWORD` to both |
| OI-11 | Config shadowed by Compose defaults | Fixed | Prod stack is standalone, has no `env_file`, and every credential is `${VAR:?}`. The base file lost its `guest`/`almanara` defaults |
| OI-12 | Shipment created with any status | Fixed | `ShipmentStatusPolicy` is the one transition table; create accepts only PLANNED; legacy statuses can only move to CANCELLED |
| OI-13 | Exception text in DLQ headers / stored errors | Fixed | Sanitized republisher (only `x-error-code`, `x-original-routing-key`); stored errors keep only allow-listed messages; Graph failure reasons store the status only |
| OI-18 | DB pool 10 | Fixed | Prod Hikari pool 25 |
| OI-21 | Root container, floating tags, no limits | Fixed | Non-root `edms` user, image `HEALTHCHECK`, JVM flags, versioned image tags, Compose memory limits. Digest pinning is done at RC build time via build args |
| OI-24 | LibreOffice real conversion not in the suite | Ready | RC smoke test (runbook section 6); Noto fonts added for Arabic |
| OI-26 | Graph untested; no timeouts | Fixed / Ready | Timeouts 10/60/60/90 s; token restricted to `graph.microsoft.com`. Real send in UAT |
| OI-29 | Stale records | Fixed | This register supersedes the stale gate pins; the roadmap points here |
| OI-30 | Prod Compose and credentials review | Fixed | See OI-02, OI-10, OI-11 |

## Other issues

| ID | Issue | Status | Resolution |
|---|---|---|---|
| OI-14 | Security Redis: string check only | Fixed by decision | Single private host, no TLS/ACL (OD-B3); password added |
| OI-15 | No target-privilege check; status change not audited | Fixed | Only an administrator may update, lock or delete an administrator; `ACCOUNT_STATUS_CHANGE` audit |
| OI-16 | Throttle fails open; evictable counters; `/register` unthrottled | Fixed | Counters on the security Redis (noeviction), fail closed with 503; register throttle |
| OI-17 | Email DLQs unconsumed | Fixed | `EmailDeliveryDlqListener` marks the email FAILED (idempotent) and logs `EMAIL_DELIVERY_DEAD_LETTERED`. Legacy queue removed |
| OI-19 | Cleanup stop budget exceeds the shutdown phase | Fixed | 20 s + 5 s, inside the 30 s phase |
| OI-20 | Orphan storage objects | Fixed | Regenerate, signature create and template-from-mapping upload outside the DB transaction, with delete-on-failure. Nightly `StorageOrphanReportJob` (report only by default). Signature purge order kept (REC-D72) |
| OI-22 | No build traceability | Fixed | Version 1.0.0-SNAPSHOT (becomes 1.0.0 at release sign-off); `build-info.properties` with the commit; OCI revision label |
| OI-23 | WARN logging hides runbook markers | Fixed | Prod `com.almanara.edms=INFO`, uncoloured log pattern |
| OI-25 | R2 untested against S3 | Ready | UAT against a non-production R2 bucket |
| OI-27 | Missing authorization tests; S3 and shipment-create untested | Fixed | Authorization tests for the audit log, template version and Government File controllers; `RegistrationAndShipmentCreateIT` |
| OI-28 | Payables/payroll silently skipped | Fixed | Payslips create no financial record in v1; the dead branches are gone |
| OI-31 | Client-declared upload type; long signed links | Fixed | Magic-byte sniffing (pdf, png, jpeg, docx, xlsx, xlsm, xltx, xltm, xls, doc). Rule violations are 400s with a reason. Signed links last at most 300 s |
| OI-32 | Unpaged list endpoints | Fixed | Audit trail per entity capped at the newest 500. The other lists are bounded per parent (template versions, document defaults) |
| OI-33 | Audit logs grow forever; credentials in pre-V16 rows | Owner/legal | Rotate pre-V16 credentials (runbook section 8). Retention policy is OD-C2 (owner and counsel) |
| OI-34 | Doc gaps | Fixed | `GRAPH_BOUNCE_EMAIL`, `FRONTEND_URL` and the production variables documented; `docker-setup.md` rewritten |
| OI-35 | Dead code | Fixed | Removed `generateDocumentAsync`, `AsyncConfig` executors, the unlistened event, `@EnableAsync`, and the legacy email path (`/api/v1/email/send`, `/send/sync`, its queue, listener and `GraphEmailService`) |
| OI-36 | Untracked files edited without pre-edit copies | Fixed | Committed in the baseline commit, as found on disk |
| OI-37 | DEV database state unknown | Ready | DEV gets V35–V38 on next start; production starts empty |
| OI-38 | No LICENSE; dependency review | Owner/legal | Licence choice is the owner's |
| — | Outbox poller held row locks across broker confirms | Fixed | Unlocked id read, then one row lock (`SKIP LOCKED`) per transaction; sent retention configurable |
| — | Password-reset link host | Fixed | `app.frontend.url=${FRONTEND_URL}` required in prod; the reset email is sent after commit on a background thread and never stored |

## Not closable in code (owner, legal, operations)

- **OD-A7 / A8:** which templates and fonts (Arabic), and the legal validity of generated documents and image
  signatures.
- **OD-C1 / C2 / C7:** retention of cleanup and audit records; personal-data and R2 region obligations.
- **OD-D5:** volumes for the performance test (k6) in UAT.
- **OD-D7 / D8:** UAT sign-off and go-live approval, plus the support and incident owner.
- **Execution steps:** VM provisioning, DNS, TLS issuance, restore drill, alert test, UAT with real Graph and R2, RC
  image on the eligible JDK. All are scripted in `docs/deployment/production-runbook.md`.
- **API change to announce:** `POST /api/v1/email/send` and `/api/v1/email/send/sync` are removed; clients use
  `POST /api/v1/emails`.
