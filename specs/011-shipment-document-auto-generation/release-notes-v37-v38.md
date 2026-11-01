# Release notes and rehearsal plan: V37, V38 (Government File storage hardening)

Audience: the engineer or DBA who deploys this release, and the owner who approves it. Written 2026-10-31. Neither
migration has been applied to the shared DEV database or any persistent environment; they ran only on disposable
Testcontainers PostgreSQL 16 databases (evidence `evidence.md` EV-SCH-2).

## V37 — `restrict_government_file_shipment_delete`

- **Change:** `government_files.government_files_shipment_id_fkey` goes from `ON DELETE CASCADE` to `ON DELETE
  RESTRICT` (same name, same column, same referenced table). No other constraint changes.
- **Why:** deleting a shipment row directly (SQL, tooling, a future code path) silently removed its Government File
  rows without the durable cleanup records that prevent orphaned R2 objects. The application's purge
  (`ShipmentService.purge`) already deletes the file rows itself, after recording their cleanups in the same
  transaction, so it is unaffected.
- **Guard:** the migration first checks that exactly one FK from `government_files` to `shipments` exists and that it
  is the V1 one (name, `shipment_id`, ON DELETE CASCADE); otherwise it stops with a message naming what it found, and
  Flyway rolls it back (nothing changed, the version stays at 36).
- **Locks (measured on PostgreSQL 16, `GovernmentFileStorageMigrationPostgresTest.v37LockModesAreKnown`):** one
  `ALTER TABLE` in Flyway's transaction holds `ACCESS EXCLUSIVE` on **both** `government_files` and `shipments` until
  the commit (dropping the old FK drops its triggers on `shipments`), plus one scan of `government_files` to validate
  the new FK. **Every read and write of shipments and Government Files waits for that time**; the window must be
  chosen from the rehearsal's measured duration.
- **Operational consequence:** `DELETE FROM shipments` for a shipment that still has file rows now fails with SQLSTATE
  `23503`. Manual data repairs must delete the file rows first, and must record their storage keys in
  `government_file_storage_cleanups` (reason `SHIPMENT_PURGE`) in the same transaction (runbook §4).

## V38 — `harden_government_file_storage_cleanups`

- **Change:** `government_file_storage_cleanups` gains `claim_token UUID`, `deleted_at TIMESTAMPTZ`, `late_objects INT
  NOT NULL DEFAULT 0`; reason check accepts `UPLOAD_INTENT`; new checks `ck_gf_cleanups_claim` (no claim on a
  COMPLETED row) and `ck_gf_cleanups_late_objects` (≥ 0); new partial index `idx_gf_cleanups_completed_at`.
- **Data:** existing rows keep their values (new columns NULL / 0). Legacy reasons are still processed.
- **Locks:** `ACCESS EXCLUSIVE` on `government_file_storage_cleanups` (small table; adding columns with a constant
  default does not rewrite it in PostgreSQL ≥ 11), plus the index build.

## Application changes that ship with them

R2 client timeouts (`app.r2.*`), the upload intent and commit fence, the cleanup worker and poller, retention, log
markers and meters: see `government-file-storage-cleanup-runbook.md` and decisions §37. **The application of this
release requires V38** (the entity maps the new columns); deploy the migrations with the application, as usual.

## Rollback (corrected 2026-10-31, Phase 1, F3)

**The released baseline is `main` at `8e7209c`, whose newest migration is V34.** V35, V36, V37 and V38 and the
application that needs them ship together, uncommitted at the time of writing; no image with only some of them has
ever been deployed. Flyway has no undo. "Rolling back" therefore means redeploying the `8e7209c` image, and it has
these consequences:

- **Before V35 is applied:** redeploy the `8e7209c` image; nothing else to do.
- **After V35-V38 are applied, the schema stays at V38.** Reverting the schema needs forward migrations that do not
  exist (an owner/DBA decision, not prepared here). Whether the `8e7209c` image starts against a V38 schema rests on
  Flyway ignoring applied migrations it does not have (default `ignoreMigrationPatterns=*:future`; the image validates
  on migrate): INFERENCE, to be verified in rehearsal step 6.
- **Storage cleanup rows are abandoned (V36/V38).** The `8e7209c` image does not know
  `government_file_storage_cleanups`. Every open row (PENDING or FAILED, including `UPLOAD_INTENT`) stops being
  processed, so its R2 object stays in the bucket: storage cost and data-retention exposure, no integrity impact (no
  file row points to it). The rows stay durable; do not delete them. Processing resumes when this release is
  redeployed. To keep the exposure small: stop uploads and purges, wait until the overview query of the runbook (§3)
  shows no open row, then roll back; record the ids of rows still open in the incident.
- **Government File behaviour reverts to `8e7209c`:** upload inside the database transaction without name validation
  (an orphan object on rollback), soft delete and purge deleting the object, a Shipment purge removing the file rows
  through the JPA cascade (`Shipment.governmentFiles`, `cascade = ALL, orphanRemoval = true`) **without** cleanup
  records, so their objects are orphaned. The JPA cascade deletes the file rows before the shipment, so V37's
  `ON DELETE RESTRICT` should not block that purge (INFERENCE from the `8e7209c` mapping; verify in step 6).
- **Security behaviour reverts to `8e7209c`:** SEC-01 is lost (`/actuator/health` anonymous on 8080, `/actuator/prometheus`
  and `/actuator/info` open to `SYSTEM_METRICS_READ`, exposure `health,info,prometheus`); the last-administrator guard
  (S2) and the separate blacklist Redis (S1) are gone; `SHIPMENT_PURGE` is no longer restricted to the system role by
  the application (V35 checked it once, at migration time), so a custom role could be granted it again and a later
  roll-forward would not re-check it. Run the REC-D37 query before rolling forward again.
- **Role identity:** `roles.system_key` and its trigger stay; the `8e7209c` image ignores the column and never changes
  the key or deletes the role. But it protects the administrator role **by name** (`RoleService.PROTECTED_ROLE`) and
  bootstraps by name. If the system role was renamed under this release, rename it back to `ADMINISTRATOR` before
  rolling back; otherwise the old image would let its permissions be edited.
- **Configuration:** the old image ignores the new keys (`app.security.redis.*`,
  `app.government-files.storage-cleanup.*`, `server.shutdown`); the `redis-security` service can keep running.

## Pre-deployment rehearsal (corrected 2026-10-31, Phase 1, F2; required before any server deployment)

The rehearsal starts from **Flyway V34** (the `8e7209c` baseline; DEV is at V34, EV-GL-4) and covers **V35, V36, V37
and V38** in one run, exactly as the release applies them. Run it on a restored copy of production (or the most
production-like dataset available), never on the shared DEV database or Production itself, by an authorized person.
Lock-timeout policy and the maintenance window remain owner/DBA decisions (F4); this plan only measures.

1. Restore the latest backup into an isolated PostgreSQL 16 instance; record the row counts of `roles`, `users`,
   `role_permissions`, `shipments`, `government_files`.
2. Pre-checks (all read-only):
   ```sql
   SELECT max(version::int) FROM edms.flyway_schema_history WHERE success;   -- expect 34
   SELECT count(*) FROM edms.roles WHERE name = 'ADMINISTRATOR';             -- expect 1 (V35 stops otherwise)
   SELECT r.name FROM edms.role_permissions rp JOIN edms.roles r ON r.id = rp.role_id
   JOIN edms.permissions p ON p.id = rp.permission_id
   WHERE p.name = 'SHIPMENT_PURGE' AND r.name <> 'ADMINISTRATOR';             -- expect none (V35 stops otherwise, REC-D37)
   SELECT conname, confdeltype, pg_get_constraintdef(oid) FROM pg_constraint
   WHERE conrelid = 'edms.government_files'::regclass AND contype = 'f';     -- expect one row, 'c', ON DELETE CASCADE
   SELECT pg_size_pretty(pg_total_relation_size('edms.government_files')),
          pg_size_pretty(pg_total_relation_size('edms.shipments'));
   ```
3. In a second session, start a monitor of waiting locks:
   `SELECT now(), pid, wait_event_type, state, left(query, 80) FROM pg_stat_activity WHERE wait_event_type = 'Lock';`
4. Start the release's application image against the copy (Flyway runs at startup) with the release configuration,
   R2 pointed at a non-production bucket or the local store only. Record from Flyway's output the duration of each of
   V35, V36, V37 and V38 and the longest observed lock wait. What each one locks:
   - V35: `ACCESS EXCLUSIVE` on `roles` (new column, constraints, trigger). Every authenticated request reads roles, so
     no request is served meanwhile (the application is not serving during its own startup migration; a second,
     still-running instance would block).
   - V36: creates `government_file_storage_cleanups` and builds `idx_gov_files_storage_key` on `government_files`
     without `CONCURRENTLY`: a `SHARE` lock that blocks writes to `government_files` for the build.
   - V37: `ACCESS EXCLUSIVE` on `government_files` **and** `shipments` until commit, plus a validation scan
     (section V37 above).
   - V38: `ACCESS EXCLUSIVE` on `government_file_storage_cleanups` and one index build.
5. Post-checks: `max(version) = 38`; `SELECT name, system_key FROM edms.roles WHERE system_key IS NOT NULL` returns
   one row (`ADMINISTRATOR`); the FK is `RESTRICT` (`confdeltype = 'r'`); row counts unchanged. With the application:
   sign in as an administrator, upload a file, soft-delete and purge it, purge a test shipment with files; confirm the
   cleanup rows complete (non-production bucket only).
6. Rollback check on the same copy: stop the release image, start the `8e7209c` image against the V38 schema; record
   whether it starts (future migrations ignored) and whether a Shipment purge with files succeeds under `RESTRICT`.
   Then start the release image again and confirm open cleanup rows are processed.
7. Decide the deployment window from the measured durations (step 4).
8. Record the results (per-migration durations, longest lock wait, counts, environment, who ran it) in `evidence.md`
   before deployment approval.
