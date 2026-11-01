# Government File storage cleanup — operations runbook

Audience: the operator on call for an Almanara EDMS deployment (single tenant), and the engineer who supports them.
Scope: the durable deletion of Government File objects in Cloudflare R2 (tables and code from V36 and V38, decisions
§37 REC-D44..REC-D56). Written 2026-10-31. Nothing here has been run against a real R2 bucket, a Stage/UAT/Production
database or more than one application instance; see "Not yet verified" at the end.

## 1. What the cleanup does

Every Government File object that may have to be deleted has a row in `edms.government_file_storage_cleanups`.

| Reason | Written by | Due | Meaning |
|---|---|---|---|
| `GOVERNMENT_FILE_PURGE` | a file's Permanent Purge, in the purge transaction | at once | the row is gone; delete the object |
| `SHIPMENT_PURGE` | a Shipment Permanent Purge, in the purge transaction | at once | the rows are gone; delete each object |
| `UPLOAD_INTENT` | an upload, in its own transaction **before** the object is written | upload lease (5 min) | removed in the transaction that commits the file row; if it is still there, the upload did not commit |
| `UPLOAD_ROLLED_BACK`, `UPLOAD_OUTCOME_UNKNOWN` | the V36 design only (no longer written) | — | worked off like `UPLOAD_INTENT` |

State machine of one row (`status`, plus `claim_token`, `deleted_at`):

```
            claim (short tx: lock SKIP LOCKED, re-check due, attempts+1, claim_token, next_attempt_at = now + claim lease)
PENDING ──────────────────────────────────────────────────────────────────────────────┐
FAILED  ──┘                                                                            │
   a government_files row has this storage_key? ── yes ──► COMPLETED / STILL_REFERENCED (object kept)
   no: store call, without a transaction:
     purge reasons:   delete ── ok ──► COMPLETED / DELETED
     upload reasons:  deleted_at empty → delete ── ok ──► PENDING, deleted_at = now, due = now + verify delay (10 min)
                      deleted_at set   → exists? ── no ──► COMPLETED / DELETED
                                                  └ yes ─► delete again, late_objects+1, PENDING, due = now + verify delay
     any store error ──► FAILED, last_error, due = now + backoff (1 min doubling, max 6 h)
   result recorded only if claim_token is still this worker's; otherwise discarded (GF_STORAGE_CLEANUP_CLAIM_LAPSED)
```

Who runs it: each application instance runs a cleanup worker (`GovernmentFileStorageCleanupWorker`): 2 worker
threads with a queue of 500, and 1 poller thread that every 60 s queues due rows (at most the free queue space, at most
50) and refreshes the signals, and every hour deletes old COMPLETED rows. These threads are separate from the
application's scheduler (outbox, e-mail recovery, token cleanup). A purge hands its rows to the worker after its commit
and returns at once. Several instances on one database are safe: a row is claimed by one transaction at a time
(`FOR UPDATE SKIP LOCKED`), and the claim lease keeps others away while the store is called.

Guarantees (under the operating assumptions in §8):
- an object a `government_files` row references is never deleted;
- a purge that committed always has a durable record for each of its objects;
- an upload that did not commit always leaves an `UPLOAD_INTENT` row, even after a process crash, so its object is
  found and deleted;
- an object written late (after its first delete) is found by the verification and deleted again;
- a row is COMPLETED only after the store confirmed the delete (or, for upload objects, confirmed the object is gone).

## 2. Signals and alerts

SEC-01 stays in force: `/actuator/**` serves only the loopback health check; no metrics endpoint is reachable. The
signals therefore exist in two forms.

**Log markers** (stable; search for the exact token). Logs carry ids, reasons, counts and exception class names only:
never a storage key, file name, file content or credential. Since Phase 1 (F6, decisions §38) this also holds for the
storage layer's own lines (the R2 store, the replacement of a generated document's file, permanent generation
failures, the Government File upload line); the key stays in the database (file and cleanup rows) and, for a failed
document, in its stored failure reason, which is unchanged.

Correction (2026-11-01): the R2 store's error lines still include the SDK/service error message (status, request id,
endpoint text) and the store's `RuntimeException` texts, which are not key-free by construction. The generated-document,
template, signature and recoverer lines were changed in the Phase 1 closure to log class names only. The dead-letter
headers `x-exception-message` / `x-exception-stacktrace`, written by the RabbitMQ republishing recoverer, can carry a
local storage path (residual, owner decision).

| Marker | Level | Meaning | Action |
|---|---|---|---|
| `GF_STORAGE_CLEANUP_BACKLOG` | WARN, at most every 15 min per instance | a row is FAILED, or a row has been open longer than 1 h | follow §4 |
| `GF_STORAGE_CLEANUP_FAILED` | ERROR | one attempt failed at the store; retried after `nextAttemptAt` | none for a single line; §4 if it repeats |
| `GF_STORAGE_CLEANUP_LATE_OBJECT` | WARN | an object came back after its delete and was deleted again | none; investigate if frequent (§8) |
| `GF_STORAGE_CLEANUP_UPLOAD_FENCED` | WARN | an upload finished after the cleanup took it over; the user got 409 and must upload again | none; investigate if frequent (slow R2) |
| `GF_STORAGE_CLEANUP_DEFERRED` | WARN | the worker queue was full (or the worker stopped); rows wait in the database for the next poll | none; §4 if the backlog grows |
| `GF_STORAGE_CLEANUP_CLAIM_LAPSED` | WARN | a worker finished after its claim lease; result discarded, row retried | check for hung R2 calls |
| `GF_STORAGE_CLEANUP_ERROR` | ERROR | an attempt could not run at all (usually the database) | check database health |
| `GF_STORAGE_CLEANUP_POLL_ERROR` | ERROR | a poll or retention run failed | check database health |
| `GF_STORAGE_CLEANUP_KEPT_REFERENCED` | WARN | a row's object is used by a file row and was kept | none (expected for legacy unknown-outcome rows) |
| `GF_STORAGE_CLEANUP_RETENTION` | INFO | old COMPLETED rows were deleted | none |

**Meters** (registered in the application's meter registry; **not served** while SEC-01 exposes no metrics path):
`edms.gf.storage.cleanup.open`, `edms.gf.storage.cleanup.failed`, `edms.gf.storage.cleanup.oldest.open.age`
(seconds), `edms.gf.storage.cleanup.last.completed` (epoch second), counter `edms.gf.storage.cleanup.deferred`.

**Alert definitions** (to configure in the log platform; the repository has no alerting infrastructure, so none of
these is operational until it is configured and tested there):

| Alert | Condition | Severity |
|---|---|---|
| GF cleanup backlog | any `GF_STORAGE_CLEANUP_BACKLOG` line in 15 min | warning; page if it persists 2 h |
| GF cleanup failing | ≥ 10 `GF_STORAGE_CLEANUP_FAILED` lines in 1 h | warning |
| GF cleanup cannot run | any `GF_STORAGE_CLEANUP_ERROR` or `GF_STORAGE_CLEANUP_POLL_ERROR` in 15 min | critical |
| GF late objects | ≥ 5 `GF_STORAGE_CLEANUP_LATE_OBJECT` in 24 h | warning (assumption check, §8) |

When a Platform Admin metrics path exists (spec 013), the same conditions map to: `failed > 0`,
`oldest.open.age > 3600`, `increase(deferred[1h]) > 0` sustained, and `time() - last.completed` large while
`open > 0`.

## 3. Inspection queries (read-only)

Run as a database user with read access to schema `edms`, never as the application user from a shell on a production
host without the change process. The storage key is a file-related identifier: do not paste it into tickets or chat.

```sql
-- Overview
SELECT status, reason, count(*), min(created_at) AS oldest, max(attempts) AS max_attempts
FROM edms.government_file_storage_cleanups
WHERE status <> 'COMPLETED'
GROUP BY status, reason ORDER BY status, reason;

-- The open rows that need attention: FAILED, or open for more than an hour
SELECT id, reason, status, attempts, late_objects, last_error, last_attempt_at, next_attempt_at,
       claim_token IS NOT NULL AS claimed, deleted_at, shipment_id, government_file_id, created_at
FROM edms.government_file_storage_cleanups
WHERE status = 'FAILED' OR (status <> 'COMPLETED' AND created_at < now() - interval '1 hour')
ORDER BY created_at
LIMIT 100;

-- The audit trail of one cleanup (no key or file name is in it)
SELECT created_at, action, new_value FROM edms.audit_logs
WHERE entity_type = 'GovernmentFileStorageCleanup' AND entity_id = '<cleanup id>' ORDER BY created_at;

-- Is the object of a cleanup still referenced? (must be 0 before any manual delete)
SELECT count(*) FROM edms.government_files f
JOIN edms.government_file_storage_cleanups c ON c.storage_key = f.storage_key
WHERE c.id = '<cleanup id>';
```

## 4. Diagnosis and recovery

1. **Read `last_error`** of the FAILED rows (query above). Typical causes: R2 credentials without delete permission
   (`S3Exception ... 403`), R2 outage or throttling (`5xx`, `SdkClientException`, timeouts), network/DNS from the
   application host.
2. **Fix the cause** (credentials, network, R2 status). Rows are retried automatically with backoff up to every 6 h.
3. **Re-drive now** (optional, after the cause is fixed). Making rows due is safe: the worker re-checks everything
   under its own lock, never deletes a referenced object, and never touches a row another worker has claimed:

   ```sql
   -- Re-drive FAILED rows (or one row: add AND id = '<cleanup id>'); claimed rows are left alone
   UPDATE edms.government_file_storage_cleanups
   SET next_attempt_at = now(), updated_at = now()
   WHERE status = 'FAILED' AND claim_token IS NULL;
   ```

   The next poll (≤ 60 s) picks them up. Do **not** set `status`, `outcome`, `completed_at`, `claim_token` or
   `deleted_at` by hand, do not delete rows, and do not re-drive `UPLOAD_INTENT` rows younger than 5 minutes (their
   upload may still be writing).
4. **Verify**: the rows become COMPLETED (`outcome = DELETED`), an audit row `STORAGE_CLEANUP_COMPLETED` exists per
   row, and `GF_STORAGE_CLEANUP_BACKLOG` stops.
5. **A row that keeps failing** although R2 is healthy: escalate to engineering with the cleanup id. Never delete the
   object by hand without first running the "still referenced" query above (it must return 0) and recording the action
   in the incident.
6. **A claim that looks stuck** (`claim_token` set, `next_attempt_at` in the past): it is taken over automatically by
   the next poll; nothing to do. A claim with `next_attempt_at` in the future belongs to a running worker; wait.

Permissions: there is no API or UI for these rows and none must be added for ordinary users. Inspection needs read
access to `edms`; a re-drive needs `UPDATE` on `government_file_storage_cleanups` through the change process of the
environment (owner/DBA). Application roles, including `ADMINISTRATOR`, have no path to it.

## 5. Retention

COMPLETED rows older than `app.government-files.storage-cleanup.retention` (default **180 days**, an operational
default) are deleted every hour, at most 20 batches of 500 rows per run, skipping rows another transaction holds. Open
rows (PENDING, FAILED) are never deleted, whatever their age. **Audit rows are never deleted by this job**: every
attempt, including every failure, is recorded in `edms.audit_logs` and stays under the general audit retention. A legal
or contractual retention period for either table needs owner/counsel confirmation (not decided here).

## 6. Configuration and capacity

| Property | Default | Rule |
|---|---|---|
| `app.r2.connection-timeout` | 5s | ≤ attempt timeout |
| `app.r2.socket-timeout` | 30s | ≤ attempt timeout |
| `app.r2.api-call-attempt-timeout` | 60s | one HTTP attempt (a 10 MB upload on a slow link fits) |
| `app.r2.api-call-timeout` | 120s | the whole call, SDK retries (standard strategy, backoff with jitter) included |
| `app.r2.max-attempts` | 3 | 1..5 |
| `app.government-files.storage-cleanup.upload-lease` | 5m | ≥ api-call-timeout + 1 min (checked at startup) |
| `…claim-lease` | 5m | ≥ 2 × api-call-timeout + 1 min (checked at startup) |
| `…verify-delay` | 10m | ≥ api-call-timeout + 1 min (checked at startup) |
| `…worker-threads` / `…queue-capacity` / `…batch-size` | 2 / 500 / 50 | bounded; a full queue defers to the next poll |
| `…poll-interval` | 60s | positive (F5) |
| `…first-retry` / `…max-retry` | 1m / 6h | positive; max-retry ≥ first-retry (F5) |
| `…shutdown-timeout` / `…interrupt-grace` | 30s / 5s | positive; stop takes at most their sum (F7, §7) |
| `…retention` | 180d | positive (F5); the period itself: owner/counsel to confirm |
| `…backlog-alert-age` | 1h | positive (F5); `…signal-log-interval` (15m) and the initial delays may be 0 |

Every duration is validated at startup (F5): a zero or negative value stops the application with a binding error
naming the property.

Worst cases: one R2 call never blocks a thread longer than 120 s; a cleanup attempt never holds a database connection
while it calls R2. **Connection pool:** no code path holds two connections at once; per instance the pool must cover
peak concurrent HTTP requests that touch the database + 2 cleanup workers + 1 poller + 2 application scheduler threads
+ the outbox/e-mail listeners. Hikari's default of 10 is the production setting today (no override in
`application-prod.properties`); raising it is a capacity decision, not a fix for this feature. The PostgreSQL
`max_connections` must exceed the sum over all instances.

### 6.1 Throughput and backlog sizing (F9; ESTIMATES from the configuration, not measurements)

Facts from the code and the defaults (per application instance):
- **Immediate path:** a purge hands its rows to the worker after commit. At most `queue-capacity` (500) rows wait in
  the queue plus `worker-threads` (2) running; the rest are deferred (`GF_STORAGE_CLEANUP_DEFERRED`) and stay due in
  the database.
- **Poll path:** every `poll-interval` (60 s) the poller queues at most `min(batch-size, free queue space)` due rows:
  **at most 50 rows per minute per instance, about 3,000 per hour.** Deferred rows, retries and upload intents are
  drained only by this path.
- **Two passes for upload rows:** an `UPLOAD_INTENT` row is deleted, then verified after `verify-delay` (10 min): two
  attempts per object and at least 10 minutes from first delete to COMPLETED. Purge rows need one attempt.
- **Retries:** a failing row is retried after 1 min, doubling up to 6 h; while R2 fails, the backlog does not shrink.
- **Several instances** each poll; claims (`FOR UPDATE SKIP LOCKED`) keep them from taking the same row, so the poll
  limit scales with the instance count.

Estimates (assumption: R2 deletes and HEADs take well under the 2.4 s per row that 2 threads x 60 s / 50 rows allow,
so the poll limit, not the store, is the bound; **to be measured against the real bucket**):

| Situation | Rows | Estimated time to COMPLETED, one instance |
|---|---|---|
| Ordinary purges (a few files) | < 500 at once | seconds (immediate path) |
| One Shipment purge of 2,000 files | 2,000 | 502 at once, 1,498 by polls: about 30 min |
| Backlog after an R2 outage | 5,000 purge rows | about 100 min after R2 recovers (plus the current backoff of each row, up to 6 h) |
| 1,000 abandoned uploads | 1,000 intents | about 20 min for the deletes, then about 20 min of verifications from 10 min later |

Sizing guidance (assumptions, not limits): the `GF_STORAGE_CLEANUP_BACKLOG` marker fires when a row is open for more
than 1 h, i.e. above about 3,000 rows queued at once per instance with healthy R2. If routine purges exceed that,
raise `batch-size` (≤ 1,000) or shorten `poll-interval` and size the database pool accordingly (each running
attempt uses a connection only for its two short transactions); measure first. A backlog that keeps growing while R2
is healthy points to the store's latency or permissions, not to these settings (§4).

## 7. Shutdown, restart, crash

On SIGTERM the application shuts down gracefully, phase by phase, and the phases add up (F7, Phase 1): the cleanup
worker stops first and waits up to `shutdown-timeout` (30 s) for running attempts, interrupts them, and waits at most
`interrupt-grace` (5 s) more, so **at most 35 s**; then the message listener containers stop (Spring AMQP default:
5 s), then in-flight HTTP requests drain (`server.shutdown=graceful`, at most
`spring.lifecycle.timeout-per-shutdown-phase` = 30 s), then the pools close. The app container's
`stop_grace_period` is **90 s** (`docker-compose.yml`), so Docker's SIGKILL comes only after all of that; with
Docker's 10 s default it would have cut the shutdown short. A deployment that does not use these compose files must
give the process the same grace period. A cleanup still running after the grace is abandoned: its claim lapses and
another worker takes it over. Nothing is lost: every row is in the database before any worker sees it. After a restart, or a crash of any instance, the next poll resumes
all due rows; a crashed worker's claim lapses after the claim lease (5 min) and another worker takes the row over.

## 8. Operating assumptions and residual risk

The guarantees hold if: (a) instance clocks are synchronized (NTP; skew well below 1 minute), since leases are
computed from the application clock; (b) R2 completes or abandons a PUT no later than `verify-delay` (10 min) after
the client gave up on it. The cleanup cannot fence an R2 write that the store itself applies after the last
verification; S3-compatible stores offer no fencing token for that. If such a write happened, the object would stay
unreferenced (storage cost and data-retention exposure, no integrity impact: no file row can point to it, because the
upload's commit was refused). `GF_STORAGE_CLEANUP_LATE_OBJECT` counts how often (b) is tested in practice; a periodic
bucket-versus-database reconciliation (list objects under `shipments/gov-files/` that no row and no open cleanup
references) is the complete answer and is **not implemented** (owner decision on whether to add it).

## 9. Not yet verified (must be done in an authorized environment)

1. Real Cloudflare R2: delete of an existing and a missing key (idempotent, 204), HEAD of a missing key (404 → absent),
   delete permission of the production credentials, the timeouts against a throttled or unreachable endpoint.
2. Two or more application instances against one database (the tests use two workers in one process).
3. The alerts of §2 in the real log platform.
4. V37/V38 rehearsal on production-like data (lock duration): `release-notes-v37-v38.md`.
