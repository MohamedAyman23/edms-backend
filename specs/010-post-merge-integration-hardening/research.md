# Research: Post-Merge Integration Hardening

Labels: **VERIFIED** (checked in this repository), **INFERENCE**, **OPEN**, **PRIOR REPORT** (stated in an earlier
artifact or code comment, not re-checked).

## R1 — Environment migration history (blocks V24) — OPEN

- VERIFIED: local dev database `almanara_edms_dev` (container `edms-postgres`) applied V1–V17 only, all successful;
  read-only session, 2026-10-09 ([009 handoff §0](../009-remote-main-integration/handoff.md)).
- VERIFIED: before merge `1a5e888` (on `origin/main`), the teammate's branch had
  `V12__add_shipment_bl_and_booking_reference`, `V13__add_employee_sensitive_read_permission`,
  `V14__add_document_sync`, `V15__add_generated_document_shipment`, `V16__track_numbering_period`,
  `V17__document_type_numbering_scheme` — different contents from `main`'s V12–V17. `1a5e888` renumbered them to
  V19–V22 and dropped two.
- VERIFIED: `origin/main` V19–V22 are on `origin/main` and `origin/integration-with-front-end`.
- OPEN: which shared or deployed databases applied the pre-merge V12–V17 or `origin/main` V19–V22; whether any
  deployed environment exists. Ask the teammate. Record each answer here with date and source.
- Answer received 2026-10-09 (teammate, relayed by the user): the teammate made **no code changes beyond the
  commits already pulled from `origin/main`** (`d80adc5`). Scope: code only. It says nothing about which databases
  applied which migrations; do not infer database history from it. Not cross-checked with a new `git fetch`
  (none authorized; last fetched `origin/main` = `d80adc5`).
- User statement 2026-10-09: they ran no migration files in their own environment beyond the stated commit.
  Scope: the user's environment only (consistent with the local dev database at V1–V17); it does not establish the
  history of any shared, staging, demo or production database.
- Still OPEN (question to relay, verbatim): "Has any shared, staging, demo or production database — or any database
  other than your own local one — ever run the `integration-with-front-end` branch before merge `1a5e888` (its
  V12–V17), or `origin/main` V19–V22? For each such database: which versions are in its
  `flyway_schema_history`, and can it be reset?"
- Implication (INFERENCE): a database with the pre-merge V12–V17 history fails Flyway validation against `main`
  regardless of V24 and needs a reset or a repair plan.

## R2 — End-to-end test environment — partly VERIFIED

- VERIFIED (`src/test/java/com/almanara/edms/support/EdmsApiIntegrationTest.java`): runs only when
  `EDMS_TEST_JDBC_URL` is set (else `assumeTrue` aborts and Surefire reports 0 tests); user/password from
  `EDMS_TEST_JDBC_USER` / `EDMS_TEST_JDBC_PASSWORD` (default `postgres`/`postgres`); appends `?currentSchema=edms`
  when the URL has no query; profile `dev`; `spring.flyway.clean-disabled=false`; local file storage under
  `target/it-storage`; RabbitMQ listeners off; inserts an `it_admin` user. Its Javadoc: "never point this at a
  database you care about".
- VERIFIED: `pom.xml` Surefire includes `**/*IT.java`.
- VERIFIED (2026-10-09, code): Redis is required. `JwtAuthenticationFilter` checks every token with
  `TokenBlacklistService` (Redis); a `DataAccessException` marks the request unavailable and it gets 503. The
  `*IT` tests make authenticated calls. Host/port from `REDIS_HOST`/`REDIS_PORT` (defaults `localhost:6379`).
- VERIFIED: images `postgres:16-alpine` and `redis:7-alpine` are present locally (no pull needed).
- PRIOR REPORT (harness comment): a fresh migration fails Hibernate validation (`password_reset_tokens` has no
  `created_by` column), so the harness sets `ddl-auto=none`.
- RESOLVED 2026-10-09: the user approved disposable PostgreSQL and Redis instances (never `almanara_edms_dev`).
- VERIFIED: `.env` is not imported by Spring (no `spring.config.import`/dotenv); no `DB_*`, `REDIS_*`, `RABBITMQ_*`,
  `EDMS_TEST_*` variables were set in the shell, so only the explicitly passed values applied.
- VERIFIED: a RabbitMQ Windows service listens on `5672`. To leave it untouched the run set `RABBITMQ_PORT=55672`
  (closed). The log shows 18 `AmqpConnectException`s, all against `localhost:55672`, none against `5672`; the tests
  do not depend on RabbitMQ (harness Javadoc) and all passed.
- VERIFIED run (2026-10-09, merge `cf34d55`, no code changes): containers `edms-it-postgres-010`
  (`postgres:16-alpine`, `127.0.0.1:55432`, database `edms_it`, created empty) and `edms-it-redis-010`
  (`redis:7-alpine`, `127.0.0.1:56379`); command in [quickstart.md](quickstart.md) §1. Results:
  `DocumentTypeIT` 10 tests, `ShipmentDocumentIT` 3, `TemplateUploadIT` 1 — 14 run, 0 failures, 0 errors,
  0 skipped. Proof of the isolated target: the log names only `jdbc:postgresql://localhost:55432/edms_it`; that
  database then held V1–V23 (23 rows, 0 failed), user `it_admin`, 19 document types, 18 generated documents.
  `edms-postgres` stayed stopped throughout. Afterwards both containers and their two anonymous volumes (created
  19:51:13Z/19:51:14Z) were removed; no other container or volume was touched.

## R3 — Numbering duplication (D2–D4) — VERIFIED code facts, decisions OPEN

- V22 adds `numbering_prefix`, `numbering_suffix`, `numbering_padding`, `numbering_sequence_start`, `reset_policy`,
  `default_template_id` (+3 checks) to `document_types` and copies active configurations onto the types.
- Remote code on `main` now: `NumberingService.configureScheme` writes type and configuration together;
  `adoptScheme` copies type → configuration before each allocation; `publishSchemeTo` copies configuration → type in
  the legacy API; `DocumentTypeService.applyNumberingAndTemplate` calls `configureScheme`.
- Worth keeping, adapted to `NumberingConfiguration`: refuse scheme changes once `current_sequence > 0` (missing
  locally before the merge); length check prefix + suffix + 6 + padding ≤ 50 (`document_number` is `VARCHAR(50)`);
  `DocumentTypeRepository` delete guard counting only configurations with issued numbers.
- Dependents of the type fields: `GeneratedDocumentService` (default-template format and version fallback),
  `DocumentTypeMapper`, `DocumentTypeRequest`/`Response`, `DocumentTypeIT`, `ShipmentDocumentIT`, `TemplateUploadIT`
  (they send `numberingPrefix` to `/document-types`).
- Options:
  - **D2 / FR-014**: keep V22 unchanged and add a later migration that drops its columns (recommended; V22 is
    shared), versus removing V22 (unsafe if any database applied it).
  - **D3**: (A) remove numbering fields from the document-type API (spec 009 FR-006 as written; breaks clients that
    send them); (B) keep them as a pass-through stored only in `NumberingConfiguration` (needs an FR-006 change).
  - **D4**: drop `default_template_id` (spec 009 FR-008), or keep it as a non-numbering feature.
- Decided 2026-10-09: D2 — keep V22, later drop migration after T003 and an approved rule; D3 — Option B
  (pass-throughs backed only by `NumberingConfiguration`); D4 — Option B (keep `default_template_id`). Q4 decided
  2026-10-09 (spec.md Clarifications).
- Implementation details of T018 (2026-10-09) that go slightly beyond Q4's wording — for review:
  - Numbering fields sent for a type that has no configuration, without a prefix → 400 (a configuration needs a
    prefix); with a prefix → configuration created (padding 6, start 1, `NEVER` unless given).
  - A blank `numberingPrefix` → 400 (removal goes through the configurations API); a blank `numberingSuffix` is an
    explicit value that removes the suffix (an issued series refuses it with 409).
  - Responses without an active configuration show prefix/suffix `null` and padding 6, start 1, `NEVER` (the same
    shape the merged API returned for types without a scheme).
  - A soft-deleted configuration is not shown on the document type; a document-type update with numbering fields
    edits it without reactivating it (activation stays with the configurations API).
  - **Superseded 2026-10-09 after review (user-approved):** the no-active-configuration response shape round-trips as
    a no-op; a blank prefix without an active configuration counts as omitted (400 only with an active one); blank
    and absent suffix compare equal; a soft-deleted configuration is never edited from document types (409).
    Authoritative wording: [contracts/api-behavior.md](contracts/api-behavior.md).
- Reconciliation rule for the drop migration: OPEN. Copying type values over configurations is not allowed without
  verified evidence and approval (spec FR-004).

## R4 — FR-013 and sync — DECIDED in spec 009 (do not re-decide)

- Authoritative link `generated_documents.shipment_id`; 409 on a different shipment at every entry point;
  same-shipment no-op; synced `DRAFT` only for changes; permissions; active-only atomic replace-all; shipment-row
  locking protocol; cache eviction; purge behavior. Source:
  [009 spec FR-013 and Clarifications](../009-remote-main-integration/spec.md),
  [009 contracts](../009-remote-main-integration/contracts/api-behavior.md),
  [009 tasks T036/T047](../009-remote-main-integration/tasks.md).
- Sync gaps (009 FR-009–FR-012): `/data`, `/snapshot`, `unsync` skip `DocumentDataAccess`; editability too broad;
  unsynced generation checks live rows; snapshot not validated or audited with before/after.

## R5 — API compatibility (backend evidence only)

- User decision 2026-10-09: no frontend source exists in this repository; investigate backend evidence only. Which
  external clients use these fields remains UNKNOWN; D3 must therefore assume they may be in use.
- VERIFIED (contract on `main`): `DocumentTypeRequest` accepts `numberingPrefix`, `numberingSuffix`,
  `numberingPadding`, `numberingSequenceStart`, `resetPolicy`, `defaultTemplateId`; `DocumentTypeResponse` returns
  them plus `defaultTemplateName`. Per its Javadoc, a PUT that omits `numberingPrefix`, `numberingSuffix` or
  `defaultTemplateId` clears them; padding, start and reset policy keep their value when omitted.
- VERIFIED: before the merge (`c7d8125`) the document-type API had only `code`, `name`, `description` (response:
  plus id, active, audit fields). The numbering fields and `defaultTemplateId` arrived with remote commit `61ae588`,
  made on `integration-with-front-end`. INFERENCE: they were added for the frontend integration, so a client may
  depend on them.
- VERIFIED: `/api/v1/numbering/configurations` CRUD and `POST /api/v1/numbering/generate/{documentTypeCode}`
  still exist (`NumberingController`).
- VERIFIED: `defaultTemplateId` is used by `GeneratedDocumentService` (document format fallback, line ~184, and
  template-version choice, `defaultTemplateVersion` ~593), set by `DocumentTypeService` (~131–141), mapped by
  `DocumentTypeMapper`.
- VERIFIED: shipment–document endpoints `POST`/`DELETE /api/v1/shipments/{id}/documents/{documentId}`
  (`ShipmentController` ~92/99) and `ShipmentRequest.documentIds` exist.
- Test coverage: the document-type numbering fields and `defaultTemplateId` are covered only by `DocumentTypeIT`,
  `ShipmentDocumentIT`, `TemplateUploadIT` — all passed 2026-10-09 (R2). **No test** covers the shipment-document
  add/remove endpoints or `documentIds`.

## R6 — Numbering isolation audit and concurrency (2026-10-09)

**Application-level isolation (done in code, uncommitted)** — separate from physical column removal (V24, blocked
on T003/R1). References to the V22 `document_types` numbering columns, VERIFIED by search of `src/`:
- Runtime code: none. `DocumentType` no longer maps them; nothing reads or writes them; inserts rely on V22's
  column defaults.
- Migration history: `V22__document_type_numbering_scheme.sql` only (unchanged, never edited).
- Tests: `DocumentTypeIT` reads `numbering_prefix` once to assert it stays `NULL` (isolation check).
- Documentation: spec 009 `data-model.md`/`tasks.md`, this spec's `data-model.md` and `research.md`.
- Physical removal (decided 2026-10-10, spec.md Clarifications): V24 drops the columns and the `chk_document_types_*`
  checks with `IF EXISTS`; V22 unchanged; `default_template_id` kept.

**Counter write-back race — REPRODUCED** (`NumberingCounterRacePostgresTest`, PostgreSQL 16 Testcontainers, two
real transactions; test only, no production change):
- Cause (VERIFIED): `BaseEntity` has `@Version`; `NumberingConfiguration` maps `current_sequence` as an updatable
  column without `@DynamicUpdate`, so every JPA save writes the loaded counter back; `NEXT_SEQUENCE_SQL` does not
  bump `version`, so the optimistic check cannot see a concurrent allocation.
- Scheme change racing the first allocation: number `…000001` issued, then the racing save rewinds the counter
  to 0 (the issued-series guard also passed on the stale counter).
- Soft delete racing an allocation: `…000006` issued, the next allocation issues `…000006` again (for document
  creation the unique `document_number` then fails, and keeps failing while the counter stays behind).
- Affected save paths: `applyDocumentTypeNumbering`, `updateConfiguration`, `deleteConfiguration`. Pre-existing:
  before T017 every allocation also saved the configuration (`adoptScheme`), a wider version of the same race.
- Fix (approved and implemented 2026-10-10, task T034; verification in tasks.md): map `current_sequence` with `updatable = false` (counter written
  only by `NEXT_SEQUENCE_SQL` and the insert), and take a pessimistic write lock on the configuration row before the
  issued-series guard reads it in the scheme-change paths. Allocation SQL unchanged.

**Allocation from a soft-deleted configuration — current behavior (VERIFIED), no change made:**
- `generateNextNumber` uses `findByDocumentTypeCode` and `NEXT_SEQUENCE_SQL`, neither filters `is_active`, so a
  soft-deleted configuration keeps issuing numbers while the document type shows no numbering.
- Callers: `GeneratedDocumentService.create` (when no `documentNumber` is given) and
  `POST /api/v1/numbering/generate/{documentTypeCode}`. Same behavior on HEAD.
- Isolation scope item 3 ("allocation must use the active configuration") is not met until this changes.
  Compatibility impact of refusing (e.g. 409): document creation without an explicit number fails for types whose
  configuration was soft-deleted; there is no restore endpoint, so recovery is purge and recreate. Decision pending.
