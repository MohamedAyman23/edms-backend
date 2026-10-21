# Spec 011 — Final consolidated plan (2026-10-15)

> **2026-10-18:** `execution-plan.md` (proposed) takes over task order, status and gates from §8 and §13.2/13.3 once the owner
> accepts it. Contracts (§13.1) stay authoritative here. Nothing below is changed.

**Status: PLAN FOR OWNER APPROVAL. Nothing here authorizes implementation, test runs, database access, Docker actions or Git
mutation.** `GATE-T030-IMPL` and `GATE-V33-APPLY` stay CLOSED. This file is the single source for task order and gates;
`tasks.md` and `plan.md` are kept for reference only (banner added); `spec.md` is **not edited** (section 2 holds the
proposed wording and its change record).
Labels: VERIFIED = read in the repository on 2026-10-15; INFERENCE = derived, not proven; UNKNOWN = not established.

## 1. Decision register

| ID | Decision | Source | State |
|---|---|---|---|
| A1–A6, P-1..P-3 | as in decisions.md section 1 | owner | DECIDED |
| DEC-01 | Best-effort duplicate prevention; no durable ledger, no `requestId` in v1 | owner 2026-10-15 | DECIDED |
| DEC-02 | 202 only if at least one item is `QUEUED`/`REQUEUED`, else 200 (AC4); no 207 | owner | DECIDED |
| DEC-03 | After an uncertain commit acknowledgement, re-read persisted state; if it cannot establish the outcome, do not guess | owner | DECIDED (wording in DEC-14) |
| DEC-05 | Accept seed-grant behavior (strict bulk POST is ADMINISTRATOR-only); no grant change in this feature | owner | DECIDED |
| DEC-08 | Measure first (task M-01); no numeric timeout or concurrency limit until accepted | owner | DECIDED (numbers OPEN) |
| DEC-09 | Path-specific change separation plan before implementation (section 3); no staging | owner | DECIDED (plan awaits approval) |
| DEC-10 | V33 and the ledger stay parked; not deleted, moved or overwritten; document dependencies and test impact (sections 5, 6) | owner | DECIDED |
| DEC-11 | F-01..F-04 accepted only after reproducible evidence and explicit owner acceptance | owner | DECIDED |
| DEC-12 | Add a requirement: retry all eligible failed bulk-generated documents of a shipment; contract in section 7 | owner | DECIDED (contract text awaits approval) |
| DB-1 | Development data may be lost; a fresh rebuild may be planned; no destructive command until approved | owner | DECIDED (planning only) |
| DEC-13 | Carve `BulkTransactionRunner` out of the parked set and reuse it as the per-item transaction mechanism | proposed | **OPEN, recommended** |
| DEC-14 | Result for an item whose commit stays uncertain after the re-read: `FAILED_TO_QUEUE`, `retryable=true`, reason `COMMIT_OUTCOME_UNCERTAIN` (new reason code; the outcome list stays the six agreed values) | proposed | **OPEN, recommended** |
| DEC-04, 06, 07 | unknown type = per-item `REJECTED`/`TYPE_NOT_FOUND` (no ledger, no schema change); DEC-06 moot; DEC-07 (bulk unique index) deferred, optional | derived | closed by DEC-01 / deferred |

DEC-13 rationale (VERIFIED): `BulkTransactionRunner` imports only Spring; its header classifies each transaction as
`COMMITTED`, `CONFIRMED_ROLLBACK` or `UNCERTAIN` by observing `commit()`, `rollback()` and `afterCompletion`, forces rollback
when the transaction is rollback-only, and must not run inside an active transaction. A `TransactionTemplate` cannot
distinguish a body failure from a commit-time failure, which DEC-03 needs. Its tests `BulkTransactionRunnerTest` (3) and
`BulkTransactionRunnerPostgresTest` (11) state "no application schema, no V33". It is not the ledger. Moving it out of the
`ledger` package is a later refactor, not part of this decision.

## 2. Spec conflicts and proposed final wording (spec.md NOT edited)

Change record rule: when approved (task D-01) each edit is applied as a separate hunk, lines below are the 2026-10-15
`spec.md` line numbers, and a "Change record" table is added at the end of `spec.md`.

| # | Lines | Conflict | Proposed final wording |
|---|---|---|---|
| S1 | 1–7 | "PLANNED — not started … No code exists … plan and tasks still need approval (T001) … U1 stays open" is stale | "Status: planning closed 2026-10-15; decisions in `decisions.md` and `final-plan.md`. Code exists in the working tree and is unproven. Implementation is gated." |
| S2 | 8–12 | T030.0 says Amendment A/B (ledger, V33, programmatic runner, `requestId`, `UNKNOWN`/`UNRESOLVED`) supersede this file | "Decisions DEC-01..DEC-12 of 2026-10-15 are normative. The durable request ledger, V33, `requestId` and the states `PENDING`/`UNKNOWN`/`UNRESOLVED` are not part of v1 and supersede nothing in this file." |
| S3 | 572–574 | "Superseded by plan: 'adds no … table' no longer holds; the ledger adds V33 …; `requestId` …" | Delete the parenthetical. Add: "v1 adds no table beyond V30, no idempotency key and no request identity. Recovery of a lost response is the reconciliation GET plus a safe resubmission." |
| S4 | 588 (tail), table OUT-R | `FAILED_TO_QUEUE` row ends with "(superseded by plan …)"; no code for an unresolved commit | Remove the supersession. Add reason `COMMIT_OUTCOME_UNCERTAIN` (`FAILED_TO_QUEUE`, `retryable=true`): "the commit acknowledgement was lost and the re-read of the shipment's documents could not establish the outcome; read the reconciliation GET before resubmitting" (needs DEC-14). If the re-read finds a blocking document, the item reports that document's state (`IN_PROGRESS` or `ALREADY_EXISTS`), never `QUEUED`. |
| S5 | 622–626 | Parenthetical "Superseded by plan: `gateWait`, finalizer lock timeout; 202 when `QUEUED`, `REQUEUED`, `PENDING` or `UNKNOWN`" contradicts DEC-02 and DEC-01 | Remove it. Keep: "HTTP status: 202 when at least one item is `QUEUED` or `REQUEUED`; otherwise 200 (no 207). No numeric lock, request or concurrency limit is fixed until the measurement task M-01 is accepted." |
| S6 | 718–727 | U1 says the remaining decision is whether to open a grant decision | "DEC-05: v1 accepts the verified seed-grant behavior (strict bulk generation is ADMINISTRATOR-only). Any grant change is a separate task." |
| S7 | 756–768 | Clarifications 5a and 5b "Open" | 5a: "Resolved: the uncached reconciliation GET plus resubmission (A5)." 5b: "Resolved (DEC-01): best-effort duplicate prevention; no durable identity." |
| S8 | new section after the REC contract | no requirement for retrying all failed documents | Add requirement RETRY-ALL with the contract of section 7 of `final-plan.md` and acceptance criterion AC14. |
| S9 | new paragraph under OUT/REL | no rule for an uncertain commit | Add the DEC-03/DEC-14 rule: a lost commit acknowledgement is resolved only by re-reading the shipment's live documents; absent proof, the item says so. |
| S10 | 718–731 | U2/U3 "resolved" mixed with open text | keep; no change |

Passages checked and kept as they are (consistent with DEC-01): lines 47–49, 83–92, 100–134, 304, 573 (first sentence), 637–640.
Not read line by line (INFERENCE only): lines 31–46, 136–560, 660–716, 790–end; task D-01 starts with a full read of these
for any further `ledger`/`requestId`/`PENDING`/`UNKNOWN` mention (a grep found only the lines above).

## 3. B-02 — path-specific change-separation plan (no staging, nothing committed)

**Never touched by this feature (protected, other work):** `EDMS-BUG-AUDIT.md`; `specs/004-document-engine-hardening/`,
`specs/006-email-delivery-hardening/`, `specs/009-remote-main-integration/`, `specs/010-post-merge-integration-hardening/commit-plan/`
and `specs/010-.../session-handoff.md`; ignored files (`target/`, `logs/`, `*.log`, `hs_err_pid*.log`, `*.rar`, `full_log.txt`).

**Other work that shares tracked files with each other (hunk split inside each file, not with Spec 011):**

| File | Hunk | Belongs to |
|---|---|---|
| `BUG-REGISTRY.md` | @56 (BR-033 row) | BR-033 (user) |
| `BUG-REGISTRY.md` | @68 (BR-015 row) | BR-015 policy note (user) |
| `SECURITY-HANDOFF.md` | @127 (BR-015 update) | BR-015 (user) |
| `SECURITY-HANDOFF.md` | @215 (BR-033 Option B note) | BR-033 (user) |
| `pom.xml` | whole file (Boot 4.1.1, lombok 1.18.48, `tomcat.version`) | BR-033 (user) |

Spec 011 has not yet touched `BUG-REGISTRY.md` or `SECURITY-HANDOFF.md` (no BR-042 text); task S-15 will, as a separate later hunk.

**Spec 011 tracked-file hunks (every tracked source diff is Spec 011; mixing is between Spec 011 sub-features):**

| File | Hunks | Group |
|---|---|---|
| `document/type/entity/DocumentType.java` | `shipmentDefault` field | C-1 |
| `document/type/DocumentTypeMapper.java` | 2 ignores | C-1 |
| `document/type/DocumentTypeController.java` | defaults GET/PUT | C-1 |
| `document/type/DocumentTypeRepository.java` | @25 `findByShipmentDefaultTrue…` | C-1 |
| `document/type/DocumentTypeRepository.java` | @15 `findAllById` entity graph | C-6 (hunk split) |
| `document/template/repository/TemplateVersionRepository.java` | published-formats query | C-1 |
| `shipment/repository/ShipmentRepository.java` | `findPlainById` | C-2 (used by resolver `shipmentTableNames`) |
| `document/engine/service/DocumentDataResolver.java` | @139–175 `shipmentTableNames`, `contributedTableNames` | C-2 (hunk split) |
| `document/engine/service/DocumentDataResolver.java` | @56–94 `resolveShipmentTables`, `composeWithShipmentTables`, `merge` | C-6 (hunk split) |
| `shipment/entity/Shipment.java`, `shipment/mapper/ShipmentMapper.java` | `customValues` field, 2 ignores | C-3 |
| `document/generated/DocumentDataAuditSummary.java` | 2 visibility changes | C-3 |
| `document/generated/entity/GeneratedDocument.java`, `GeneratedDocumentMapper.java` | `bulkGenerated`, 2 ignores | C-4 |
| `document/generated/GeneratedDocumentRepository.java` | duplicate-guard finder | C-4 |
| `document/generated/GeneratedDocumentService.java` | @646 `freezeWithSnapshot`, `replaceBulkSnapshot` | C-4 (hunk split) |
| `document/generated/GeneratedDocumentService.java` | @198 `NoPublishedTemplateException`; @540 `ConflictException(…, e)` | C-5 (hunk split) |
| `document/numbering/NumberingService.java` | typed `NumberingInactiveException` | C-5 |
| `document/selection/DocumentSelectionService.java` | `requireSelectionsUsableForGeneration` | C-6 |
| `GeneratedDocumentRequeueTest`, `NumberingServiceTest` | assertions for the C-5 changes | C-5 |
| `specs/011-…/spec.md` | 789 added lines, 20 removed | C-8 (after D-01) |

**Proposed commit groups (order = compile order; each group must compile alone):**

- **C-1 defaults:** V29; `ShipmentDefaultsService`, `DocumentTypeReadiness`, `PublishedFormat`, `ShipmentDefault*` DTOs; defaults tests (4 classes + `DocumentTypeShipmentDefaultMigrationPostgresTest`).
- **C-2 selection and strict access:** V30; `ShipmentDocumentSelection` entity/repository/service/controller/DTOs, `EffectiveSelection`, `ShipmentGenerationAccess`; their tests and `DocumentDataResolverShipmentTableNamesByIdTest`.
- **C-3 custom values:** V31; `ShipmentCustomValuesService/Controller`, `RuntimeValuesPrecedence`; `RuntimeValuesConverterTest`, custom-values and precedence tests.
- **C-4 bulk marker and snapshot methods:** V32; tests `GeneratedDocumentBulkGenerated*`, `GeneratedDocumentBulkSnapshotTest`.
- **C-5 error classification:** `NoPublishedTemplateException`, `NumberingInactiveException`, `LockNotAvailableClassifier`; `LockNotAvailableClassifierTest`, `LockNotAvailablePostgresTest`, `GeneratedDocumentCreateReadinessTest`.
- **C-6 bulk core (only after S-01..S-04 are accepted):** orchestrator, executor, `ItemDecision`, `BulkDuplicates`, reconciliation service, both controllers, bulk DTOs, `DistinctDocumentTypes`; the C-6 hunks above; `BulkTransactionRunner` if DEC-13 is accepted; bulk tests; `AuditLogServiceSerializationFailureTest`.
- **C-7 parked (committed only on a separate decision, never as v1):** V33, `ledger/BulkGenerationLedger`, `BulkAcceptanceService`, `BulkItemProtocol` and the tests of section 5; `GateProtocolScratchPostgresTest`.
- **C-8 docs:** `specs/011-…/` files after D-01; BR-042 updates (S-15).
- **C-A / C-B (the owner's other work):** BR-033 (`pom.xml` + the two BR-033 hunks), BR-015 (the two BR-015 hunks). Not part of Spec 011.

Rules: explicit paths only; mixed files by hunk with `git add -p` or a prepared patch, reviewed with `git diff --cached` before any
commit; no commit without the owner's message and no trailer. Compile-per-group check is made on a scratchpad copy (no Git
mutation). Group C-6 stays empty until its tasks are accepted. Unclassified until B-04: any test not named above.

## 4. Retry/requeue lock trace (VERIFIED by reading source; no runtime evidence)

| Path | Order of lock acquisition |
|---|---|
| Create (manual and bulk), `GeneratedDocumentService.create` | (1) numbering counter row: `generateNextNumber` → `findByDocumentTypeIdForUpdate` (`NumberingService.java:154`, joins the caller's transaction); (2) `existsByDocumentNumber` read; (3) shipment row: `resolveShipment` → `findByIdForUpdate` (`GeneratedDocumentService.java:620`); (4) document insert and link; then selections, audit and outbox inserts |
| Bulk retry, `ShipmentBulkItemExecutor.retry` | (1) shipment row `findByIdForUpdate`; (2) document read (no lock); (3) selection reads and table resolution (no lock); (4) `replaceBulkSnapshot` then `requeueForGeneration`: two `UPDATE`s of the same document row, guarded by the version column (optimistic); (5) audit and outbox inserts. **No numbering call anywhere on this path** (the retry keeps its number) |
| Manual `requeueForGeneration` (standalone) | document row only, then audit/outbox |
| Selection and custom-values `PUT`/`DELETE` | shipment row only |
| Link/unlink (`ShipmentService`) | shipment row, then document |

Result: a single total order counter < shipment < document row < audit/outbox is consistent with every traced path; the bulk
retry takes the shipment lock without a later counter lock, as the brief allows. Not exhaustively traced (INFERENCE):
`ShipmentService` link/unlink bodies, `GeneratedDocumentService.update/changeStatus`, the manual `generateUnified` controller
(task B-05).

Findings that tasks must close:
- **R1.** `retry` locks the shipment with `findByIdForUpdate` but does not check `isActive()` and does not check that the document is
  still linked to `command.shipmentId()` after the lock. A concurrent unlink, or a wrong document id, would be retried and requeued.
  S-01 adds both checks (`DOCUMENT_NO_LONGER_RETRYABLE`) with a test.
- **R2.** A lost optimistic race inside `requeueForGeneration` passes through a `@Transactional` proxy, which marks the item
  transaction rollback-only; the item must roll back and report `IN_PROGRESS` (the executor already returns `LOST_RACE` with
  `mustRollBack=true`; S-01 must honor it, S-07 proves it). Acceptance criterion (wording approved by the owner 2026-10-18; S-07 accepted by the owner 2026-10-18): on PostgreSQL, through the full
  service, the item transaction is observed `CONFIRMED_ROLLBACK` with a rollback-only mark and completion ROLLED_BACK, the item reports
  `IN_PROGRESS`, and the persisted snapshot, status, attempts, version and outbox rows are the winner's (EV-S07-R2; decisions S07-D3a).
- **R3.** The retry composes the refreshed snapshot from shipment tables resolved at the start of the request, not at the item's
  lock time. Accepted: the snapshot boundary is the request start; the spec sentence in RETRY says so. Evidence (source and unit tests, no PostgreSQL
  run required; decisions S07-D7): `ShipmentBulkGenerationService.java:137` (tables resolved once, before the items),
  `ShipmentBulkGenerationRetryTest.java:205-206, 480`, `ShipmentBulkItemExecutor.java:256` and `ShipmentBulkItemExecutorTest.java:239, 261`.
- **R4.** The orchestrator still calls the legacy adapters `createDocument`/`retryDocument`, which refuse to run without a
  transaction, so as wired the POST queues nothing (VERIFIED by reading). S-01 removes this.

## 5. Parked code and the tests that reference it (counts from `@Test`/`@ParameterizedTest` annotations)

Main code: V33; `ledger/BulkGenerationLedger` (JDBC; **no `@Entity`**, so Hibernate `validate` is unaffected by V33's absence);
`BulkAcceptanceService`; `BulkItemProtocol`. `ShipmentBulkGenerationService` and `ShipmentBulkItemExecutor` mention them only in comments.
`BulkTransactionRunner` is carved out by DEC-13 (recommended). `ItemDecision` and `BulkDuplicates` are v1.

| Class | Tests | v1 disposition |
|---|---|---|
| `ledger/BulkGenerationLedgerPostgresTest` | 17 | PARKED (runs V33 by reading the file) |
| `ledger/BulkGenerationLedgerSchemaPostgresTest` | 35 | PARKED (pins Flyway target to V33 files) |
| `service/BulkAcceptanceServiceTest` / `…PostgresTest` / `…UncertainOutcomeTest` | 9 / 5 / 4 | PARKED |
| `service/BulkItemProtocolTest` / `…PostgresTest` | 16 / 14 | PARKED |
| `evidence/BulkItemProtocolApplicationPathPostgresTest` | 8 | PARKED; superseded by S-05/S-06 |
| `evidence/BulkItemProtocolGateLockOrderPostgresTest` | 3 | PARKED; superseded by S-06 |
| `evidence/GateProtocolScratchPostgresTest` | not counted | PARKED (request-gate semantics, scratch schema) |
| `ledger/BulkTransactionRunnerTest` / `…PostgresTest` | 3 / 11 | **KEEP for v1** if DEC-13 |
| `evidence/BulkManualLockOrderPostgresTest` | 7 | **ADAPT**: references the real runner and "V1–V33"; retarget the chain to V32 and the executor decisions (S-06) |
| `evidence/AppDatasourceLockEvidencePostgresTest` | not counted | KEEP (no ledger reference found) |
| `ShipmentBulkGenerationServiceTest`, `ShipmentBulkGenerationRetryTest`, `ShipmentBulkItemExecutorTest`, `ShipmentBulkItemExecutorCreateTest`, `ShipmentBulkGenerationControllerTest`, `BulkGenerationReconciliationTest`, `ShipmentBulkGenerationDtoValidationTest` | n/a | KEEP and update in S-01/S-03; B-04 reads them for ledger-era assertions |

Parked-test policy: they remain in the tree and in the full suite; their results are reported separately and are not v1 acceptance
evidence; a failure in them is reported, not hidden. No tag, move or deletion until a later decision (P-01). Unverified: the
dispositions rest on grep and file headers; B-04 reads each class before the table is final.
Impact on the chain: parked PostgreSQL tests apply V33 only inside their own Testcontainers databases (they pin targets or execute the SQL file).

## 6. Fresh PostgreSQL / Docker verification strategy

**VERIFIED facts.** Flyway locations are `classpath:db/migration`, `validate-on-migrate=true`, `out-of-order=false`, `baseline-on-migrate=false`
in all profiles, so **every migration file present on the classpath is applied**, including V33. `ddl-auto=validate` (dev), `none` (prod).
Test classes build their own Flyway: 9 call sites pin `config.target(...)`, and several others call `migrate()` without a target (a grep count, not a
per-class audit; B-04 lists them). Those apply V33 only inside their own Testcontainers database, which is not a violation of `GATE-V33-APPLY`. Dev compose: base `docker-compose.yml` (container `edms-postgres`,
volume `postgres_data`, DB `almanara_edms`, port 5432) and `docker-compose.dev.yml` (volume `postgres_data_dev`, DB `almanara_edms_dev`, app
container `edms-app` mounts `./src` and runs `mvn spring-boot:run`). **Consequence:** rebuilding the image does not control the chain; the mounted
`./src` contains V33 and a dev start would apply it. `docker-compose.prod.yml` is never used. The compose files do not pass `SPRING_FLYWAY_TARGET`.
UNKNOWN: which volumes and containers currently exist, and whether the `*IT` harness lets a `spring.flyway.target` override through.

**Levels (disposable first):**
- **L1 per-class Testcontainers** (default evidence for v1): a shared test helper (task S-00, test code only) migrates to **target 32** and asserts
  `max(version)=32`; used by every new v1 PostgreSQL test. Pre-existing tests keep their own targets.
- **L2 `*IT` classes** on the README disposable containers (`edms-it-postgres` on `127.0.0.1:55432`, `edms-it-redis`), with the chain pinned by
  `SPRING_FLYWAY_TARGET=32` if the harness honors it (check read-only in B-05); otherwise record that they run V1–V33.
- **L3 development environment** (optional, only if the owner wants it): below.

**Destructive actions — all awaiting separate owner approval; none run:**
1. **DB-00 (read-only Docker inspection):** `docker compose -f docker-compose.yml -f docker-compose.dev.yml config`, `docker ps -a`, `docker volume ls`.
   Purpose: confirm project name, container names, volumes and the target DB. Needs approval because it contacts the Docker daemon.
2. **DB-01 (new, uncommitted override file `docker-compose.v1chain.yml`, not committed):** sets `SPRING_FLYWAY_TARGET: "32"` on `app`. Needs approval (file creation).
3. **DB-02 (DESTRUCTIVE):** `docker compose -f docker-compose.yml -f docker-compose.dev.yml -f docker-compose.v1chain.yml down -v` then
   `up --build`. Removes the dev volumes (PostgreSQL, Redis, RabbitMQ) and rebuilds the image. Pre-conditions: DB-00 reviewed, the volume list shown
   to the owner, no `docker-compose.prod.yml` involved, no `-v` against any other project.
4. **DB-03 (verification):** `SELECT version, success FROM edms.flyway_schema_history ORDER BY installed_rank` shows 1..32 all `success`, no 33;
   the app starts with `validate` and no migration error. Needs approval for the database connection.
V33 is never applied by any of these steps. Parked tests never touch the dev database.

## 7. DEC-12 — retry all eligible failed documents of a shipment (requirement RETRY-ALL, AC14)

**Existing contract to document (VERIFIED):** retry of one file = `POST …/bulk-document-generation` with that document type in `items`; an existing FAILED
document of the type is retried (`REQUEUED`); an explicit retry of a FAILED, unsynced, bulk-generated document refreshes the snapshot, keeps number,
template version and runtime values. The manual `…/requeue` of a single document requeues without a refresh. The orchestrator has no
"all failed" mode today.

**Smallest safe API:** `POST /api/v1/shipments/{shipmentId}/bulk-document-generation/retry-failed`, no request body, returns `ShipmentBulkGenerationResponse`
(the same shape; one item per retried document, in order of document-type code then document id). A separate resource, because it never creates a
document and never takes a numbering counter lock.
- **Authorization:** identical to the bulk POST: `DOCUMENT_GENERATE` and `SHIPMENT_READ` by method security (before the shipment is looked up), plus the
  strict shipment-derived table-read check (`ShipmentGenerationAccess`) because the snapshot is re-resolved; generic 403 / 403 with authority names;
  404 for a missing or inactive shipment. Under DEC-05 this is ADMINISTRATOR-only.
- **Eligible:** active, linked to this shipment, `status = FAILED`, `bulk_generated`, not `synced`. Everything else is not listed and not touched
  (a FAILED manual or synced document is requeued only by the manual endpoint).
- **Bound:** at most 50 documents per call (ordered as above); a call returns at most 50 items; a client calls again for any remainder (idempotent: documents
  already requeued are no longer FAILED). No new response field.
- **Transactions:** candidate ids are read once outside any item transaction; shipment tables are resolved once per request; each document is its own transaction
  (runner): lock shipment → re-read document and re-check eligibility, linkage and shipment activity → refresh snapshot → requeue → outbox row → commit. Lock order
  shipment → document → outbox, no counter lock. A document no longer eligible under the lock reports `REJECTED`/`DOCUMENT_NO_LONGER_RETRYABLE`, or `IN_PROGRESS` (a
  concurrent retry won), or `ALREADY_EXISTS` (it is no longer FAILED). A failed item never affects the others.
- **HTTP:** 202 if any item is `REQUEUED`, else 200 (including "nothing eligible", which returns an empty `items` list).
- **Tests (before code):** eligibility matrix (non-bulk, synced, CANCELLED, inactive, other shipment, PROCESSING, COMPLETED); 0, 1, 50 and 51 eligible; mixed success and
  failure; refresh happens once per document and number, template version and runtime values are preserved; atomicity of snapshot + requeue + outbox with an injected failure;
  two concurrent retry-alls and retry-all versus manual `/requeue` (one wins, the loser leaves snapshot, status and attempt unchanged); retry-all versus unlink, shipment
  update, selection and custom-values `PUT`; no counter lock acquired (lock-wait probe); authorization matrix; 404; status codes; one outbox row per requeued document.

## 8. Final task graph

Rules for all tasks: tests first; one task at a time; the owner names the task before work starts and accepts it after reading its evidence row; a checkbox is changed only
by the owner; no grant, no new migration, no edit of V29–V32 once applied anywhere; create-path order counter → shipment is not changed.

| ID | Task | Needs | Evidence required (row in `evidence.md`) |
|---|---|---|---|
| B-01 | Baseline (done 2026-10-15) | — | rows EV-B1.. and EV-B8..B12 |
| B-02 | Owner approves the section 3 plan | B-01 | owner acceptance row |
| B-04 | Read-only: read every parked-reference and bulk test class; confirm dispositions, find ledger-era assertions | B-01 | table of class, tests, disposition, assertions |
| B-05 | Read-only: trace remaining paths (link/unlink, `update`/`changeStatus`, `generateUnified`); read the `*IT` harness for `spring.flyway.target` | B-01 | trace table with file:line |
| D-01 | Apply spec wording S1–S9 to `spec.md` with a change record | owner approval of section 2 | diff of `spec.md` reviewed |
| DB-00..DB-03 | Section 6 items 1–4 (optional L3) | owner approval each | command, output, history table |
| B-03 | RUN: fresh foundation evidence on disposable PostgreSQL at target 32 | B-02, B-04, AUTH-RUN | per class: command, count, failures, skips, input hashes |
| F-01..F-04 | Accept foundation (defaults, selection, custom values, marker/resolver/snapshot) | B-03, DEC-11 | owner acceptance row per task |
| G-FOUND | Foundation accepted | F-01..F-04 | |
| S-00 | Test helper: chain pinned to target 32 with an assertion | G-FOUND | helper test passes, non-zero |
| S-01 | Per-item transactions via the runner (DEC-13); typed classification; remove legacy adapters; retry guards R1/R2 | G-FOUND, DEC-13, B-04, B-05 | unit tests per outcome; every outcome of the spec table |
| S-02 | Uncertain commit: re-read state; `COMMIT_OUTCOME_UNCERTAIN` (DEC-14) | S-01, DEC-14 | tests: confirmed rollback, successful commit with lost acknowledgement, still uncertain; no duplicate on resubmit |
| S-03 | Controller contract: 202/200, 400, 403, 404 | S-01, D-01 | controller tests including rejected-only, duplicate-only, mixed |
| S-04 | One request-level audit entry; audit failure never discards results | S-01 | success, audit failure, partial results |
| S-05 | PostgreSQL: partial failure, numbering rollback, one outbox row per committed item, atomicity | S-00, S-01 (RUN) | counter value, rows, outbox before/after; faults after number allocation and after outbox write |
| S-06 | PostgreSQL: concurrency and lock order, latch driven (no sleeps) | S-05, B-05 (RUN) | two identical bulks, manual versus bulk both orders, different type orders, numbering update versus create, no deadlock, no 500 |
| S-07 | PostgreSQL: bulk retry atomicity and snapshot rules | S-05 (RUN) | one winner; loser leaves snapshot/status/attempt unchanged; a lost optimistic race rolls back (`CONFIRMED_ROLLBACK`, rollback-only) and reports `IN_PROGRESS` (`final-plan.md finding R2`); synced and non-bulk documents requeued without refresh (the PostgreSQL cases of "ineligible"; other states are unit-level); a refresh keeps number, template version and runtime values |
| S-08 | Reconciliation GET: freshness, read-only, table-read counts | G-FOUND, S-05 (RUN) | warm cache then requeue/complete, GET current; statement count; DB unchanged |
| S-09 | Snapshot and selection consistency | S-05 (RUN) | later shipment/master-data edits do not change a committed snapshot; saved selection survives default change; automatic retry keeps the snapshot (consumer path unchanged; S-12 regression; decisions S07-D8) |
| S-10 | Query counts for 1, 5, 10, 50 items | S-05 (RUN) | shipment-table reads constant; statements linear |
| M-01 | Measurement exercise (DEC-08): per-item latency, lock waits, pool use, concurrent requests | S-10 (RUN) | raw measurements, environment, method; no targets invented |
| DEC-08b | Owner selects numeric limits from M-01 | M-01 | owner decision |
| S-16 | Apply the approved limits (request deadline, lock/statement timeout, concurrent bulk requests) and test them | DEC-08b | timeout and rejection tests |
| S-11 | Authorization matrix (seed roles refused, administrator accepted, names-only 403, guard test) | S-03 | per-role results |
| RA-01 | Tests for RETRY-ALL (section 7) | S-01, D-01 | failing tests for the right reason |
| RA-02 | Implement RETRY-ALL | RA-01 | tests green |
| RA-03 | PostgreSQL: retry-all concurrency, atomicity, lock order | RA-02, S-06 (RUN) | as section 7 |
| S-12 | Regression (RUN): manual generation, consumer, retry flow, completion guard, sync, link, data access, resolver, CRUD authorization, numbering | S-02..S-09, S-11, RA-03 | each class count and skip |
| S-14 | API end-to-end on a disposable database (valid, partial failure, duplicates, lost response then GET and resubmit, retry, retry-all, refusal) | S-03, S-08, RA-03 (RUN) | scenario table |
| S-13 | Full verification: compile, `git diff --check`, full `mvn test`, `*IT` per README | S-12, S-14, S-16 (RUN) | commands, counts, parked results reported separately |
| S-15 | Evidence review; BR-042 and SECURITY-HANDOFF updates; record separate findings (manual `generateUnified` checks only the `shipments` read authority; shipment cache not evicted on requeue or completion) | S-13, DEC-05 | owner reads statements against rows |
| G-RELEASE | Every required task has an evidence row dated after the last source change; no skipped or zero-count PostgreSQL row; no open required decision | S-15 | script-checkable |
| COMMIT-GATE | Review diff, stage explicit paths by group C-1..C-8, commit only on the owner's instruction and message | G-RELEASE, B-02 | |
| PC-VERIFY | Post-commit verification in a separate worktree at the commit SHA (decisions PC-D1; `tasks.md` PC-VERIFY): each group SHA compiles; the final SHA passes S-13's commands and the S-07 PostgreSQL classes; worktree clean and at the intended SHA; manifest equal to G-RELEASE's. Failure or difference blocks release | COMMIT-GATE (RUN) | SHA, commands, exit codes, counts, `src/` + `pom.xml` manifest |
| P-01 | Parked disposition (tag, relocate, retire V33 and ledger) | G-RELEASE | separate decision |

```deps
B-01:
B-02: B-01
B-04: B-01
B-05: B-01
D-01: B-02
DB-00:
DB-01: DB-00
DB-02: DB-01
DB-03: DB-02
B-03: B-02, B-04, AUTH-RUN
F-01: B-03
F-02: B-03
F-03: B-03
F-04: B-03
G-FOUND: F-01, F-02, F-03, F-04
S-00: G-FOUND
S-01: G-FOUND, DEC-13, B-04, B-05
S-02: S-01, DEC-14
S-03: S-01, D-01
S-04: S-01
S-05: S-00, S-01
S-06: S-05, B-05
S-07: S-05
S-08: G-FOUND, S-05
S-09: S-05
S-10: S-05
M-01: S-10
DEC-08b: M-01
S-16: DEC-08b
S-11: S-03
RA-01: S-01, D-01
RA-02: RA-01
RA-03: RA-02, S-06
S-12: S-02, S-03, S-04, S-06, S-07, S-08, S-09, S-11, RA-03
S-14: S-03, S-08, RA-03
S-13: S-12, S-14, S-16
S-15: S-13
G-RELEASE: S-15
COMMIT-GATE: G-RELEASE, B-02
PC-VERIFY: COMMIT-GATE
P-01: G-RELEASE
DEC-13:
DEC-14:
AUTH-RUN:
```

Test tasks marked RUN also need an owner authorization to run on a disposable database. DB-00..DB-03 are optional and block nothing else.

## 9. Evidence and stop conditions

Each evidence row records: task, exact command, date, `git rev-parse HEAD`, per class run/failed/skipped, SHA-256 of the touched source and test files,
migration chain (`max(version)`), and the owner's acceptance (name, date). A skipped or zero-test PostgreSQL class is a FAIL. Historical counts are never reused.

**Stop conditions (stop, report, wait):** a test fails or errors; a PostgreSQL class skips or reports zero tests; a build or compile error outside the task's files; a path
outside the task's scope changed (`git status` differs from the last recorded state); a lock-order contradiction or a deadlock appears; a change to an applied V29–V32
file or a new migration seems needed; a grant or permission change seems needed; a destructive or database command has no approval; the chain is not 1..32; the retry
path acquires a numbering counter lock; a decision listed as OPEN is needed.

## 10. Inconsistencies resolved among the planning files

| # | Inconsistency | Resolution |
|---|---|---|
| I1 | `tasks.md` S-01 "no ledger classes used" versus the runner's role | DEC-13 (carve-out, recommended) |
| I2 | `decisions.md`, `plan.md`, `tasks.md` list DEC-01..DEC-11 as open | decided; recorded in `decisions.md` section 4 |
| I3 | `plan.md` section 10 proposes removing `architecture.md` and `session-handoff.md` | withdrawn (DEC-10): they stay, marked historical here |
| I4 | `evidence.md` EV-B2 says 96 untracked; now 97 entries | recorded as drift (row EV-B8); the extra path is UNKNOWN |
| I5 | `session-handoff.md` (V30 highest, T018 not started) | HISTORICAL; state in this file and `evidence.md` |
| I6 | `tasks.md` lacks retry-all, measurement, spec wording, parked disposition, fresh database | added in section 8 |
| I7 | `spec.md` supersession notes and `PENDING`/`UNKNOWN` | section 2 |
| I8 | `tasks.md` says "S-07 … LOST_RACE reports IN_PROGRESS" without the rollback-only mechanism | R2 (acceptance wording made explicit 2026-10-18; EV-S07-R2) |
| I9 | `tasks.md` has no gate for the retry-linkage gap | R1 in S-01 |

## 11. Remaining items that genuinely need the owner

1. Approve this plan (sections 2–8) and B-02.
2. DEC-13 (runner carve-out) and DEC-14 (uncertain-commit reason code): recommended answers are given; needed before S-01 and S-02 respectively, not before approval.
3. Per-run authorization (AUTH-RUN) for B-03 and each RUN task; separate approval for DB-00..DB-03.
4. Numeric limits only after M-01 (DEC-08b).

## 12. B-04 and B-05 findings, DEC-13..DEC-15 (appended 2026-10-15; sections 1–11 unchanged)

Read-only; nothing was run. Where this section differs from section 7 or 8, this section wins.

### 12.1 DEC-13 verification (VERIFIED by reading; never run)
- `BulkTransactionRunner` imports only Spring and Lombok; no V33 or ledger reference; `BulkTransactionRunnerTest` (3) and `BulkTransactionRunnerPostgresTest` (11) use no Flyway and no application schema.
- Classification: refuses to run inside a transaction; REQUIRES_NEW; `afterCompletion` observed. `COMMITTED` = `commit()` returned and completion `COMMITTED`. `CONFIRMED_ROLLBACK` = runner rolled back, completion `ROLLED_BACK`, no thread-bound resource left. Everything else, including any `commit()` exception, is `UNCERTAIN`. It never claims a rollback it did not observe.
- Test gaps to close in S-01: the `rollbackRequested` predicate path has no direct test (only `BulkManualLockOrderPostgresTest` uses it); the rollback-then-rethrow of an `Error` is untested.

### 12.2 B-04 test classification (read)
- Parked and confirmed: `ledger/BulkGenerationLedgerPostgresTest` (17), `ledger/BulkGenerationLedgerSchemaPostgresTest` (35), `BulkAcceptance*` (9, 5, 4), `BulkItemProtocol*` (16, 14), `evidence/BulkItemProtocolApplicationPathPostgresTest` (8), `evidence/BulkItemProtocolGateLockOrderPostgresTest` (3), `evidence/GateProtocolScratchPostgresTest`.
- Keep: runner tests, `LockNotAvailableClassifierTest` (30), `LockNotAvailablePostgresTest` (6), `AppDatasourceLockEvidencePostgresTest` (6).
- v1 bulk tests (service 46, retry 29, executor 25, create 25, controller 22, reconciliation 25, DTO validation 20): no ledger-era contract; grep hits were "unknown" ids and `PENDING` statuses.
- Adapt: `BulkManualLockOrderPostgresTest` (7) builds a Spring context with Flyway auto-configuration and no target, so it migrates V1–V33; add `spring.flyway.target=32`. Its scenarios d1–d6 are the S-06 lock-order cases.
- S-01 impact: 82 references to the legacy adapters `createDocument`/`retryDocument` in four test classes (19 + 26 + 22 + 15) must be rewritten against `decideCreate`/`decideRetry` and the runner.

### 12.3 B-05 remaining lock paths (read)
- `generateNextNumber` callers: `GeneratedDocumentService.create:207` and the standalone `NumberingController:40` (own transaction, counter only). Config update and delete (`NumberingService:363`, `:420`) lock only the counter row.
- Shipment-lock sites: `create` and `update` (`resolveShipment`), `ShipmentService.addDocument`/`removeDocument`/replace-all update (`lockOrThrow`), selection and custom-values writes, the executor retry. None calls a counter lock afterwards.
- Manual `generateUnified`: one controller transaction, create (counter then shipment), status change, outbox. Manual `/requeue`: document row only.
- INFERENCE, to be tested in S-06: in `GeneratedDocumentService.update` a dirty document could be flushed before the shipment lock query; the query reads only `shipments`, so no flush is expected.
- `EdmsApiIntegrationTest` sets no Flyway target; `SPRING_FLYWAY_TARGET=32` should pin its chain (not run). Open-in-view is off and the bulk controllers are not transactional.

### 12.4 Retry-all contract as amended by DEC-15
Section 7 stands with these changes:
- Request body is optional: `{ "wantsPdf": boolean, "signatureId": UUID }`. Omitted means `wantsPdf=false`, no signature. The options apply to every retried document in the call.
- A `signatureId` the requester does not own gives `REJECTED`/`SIGNATURE_NOT_OWNED` per item (as on the bulk POST).
- Documentation sentence (normative for the API docs and D-01): "The original PDF and signature options of a document are not stored. A retry or retry-all that omits them does not reproduce them."
- No V34. Bound 50, order by document-type code then document id (unchanged).
- Verified against code: eligibility needs one new repository query (index `idx_generated_documents_shipment` exists); isolation is given by the runner plus `decideRetry` once guards R1 and R2 exist; authorization reuses `ShipmentGenerationAccess`, and the `DATA_NOT_READABLE` check, now inside the orchestrator's retry path, must be factored out for reuse; `replaceBulkSnapshot` enforces failed, unsynced and bulk; the retry writes one outbox row and one event per document.

### 12.5 Task-plan adjustments
S-01 adds the two runner tests and the R1/R2 guards; S-06 adds the `update()` attach scenario and retargets `BulkManualLockOrderPostgresTest` to target 32; RA-01/RA-02 include the DEC-15 body and its tests (omitted options, supplied options applied to every document, unowned signature per item, documentation sentence present). No plan-level blocker was found.

## 13. Consolidated implementation contract (authoritative; written 2026-10-15 after the working tree was re-read)

This section is the one authoritative statement of the implementation contracts and the remaining tasks. Where sections 1–12
differ, this section wins; `spec.md` carries the same wording (D-01 applied 2026-10-15). Authorization now covers
implementation and test-source edits for Spec 011 and non-destructive verification that needs no Docker and no database;
`GATE-V33-APPLY` and every Docker or database action stay closed.

### 13.1 Contracts
| # | Contract | Where it lives |
|---|---|---|
| 1 | Each bulk item is one transaction run by `BulkTransactionRunner` (REQUIRES_NEW, observed as `COMMITTED`, `CONFIRMED_ROLLBACK`, `UNCERTAIN`). The body is `ShipmentBulkItemExecutor.decideCreate` or `decideRetry`; `ItemDecision.mustRollBack` is the runner's rollback predicate. The orchestrator and the controllers are not transactional. | `ShipmentBulkGenerationService`, `BulkTransactionRunner` |
| 2 | Create locks the numbering counter, then the shipment, then writes. Retry locks the shipment, then updates the document row (optimistic), then writes audit and outbox; it never calls numbering. Retry re-checks, under the lock, that the shipment is active and the document is still linked to it. | executor `retry`, `GeneratedDocumentService.create` |
| 3 | Failures are classified by type: `AccessDeniedException` and `MissingSelectedRowsException` give `REJECTED` (selection codes); SQLSTATE `55P03`, `40P01`, `40001` and Spring or JPA locking exceptions give `FAILED_TO_QUEUE`/`TRANSIENT_DATABASE_CONFLICT` (`retryable=true`); anything else is `UNEXPECTED_ERROR` (not retryable). No message text is returned or logged. | `BulkFailureClassifier` |
| 4 | `UNCERTAIN` is settled by re-reading the shipment's live documents of the type: a blocking one is reported as it is (`IN_PROGRESS`/`ALREADY_EXISTS`), never `QUEUED`; otherwise `FAILED_TO_QUEUE`/`COMMIT_OUTCOME_UNCERTAIN`/`retryable=true`. A rollback is never inferred. A rollback the body did not ask for is `UNEXPECTED_ERROR`. | orchestrator `uncertain`, `rolledBackUnasked` |
| 5 | Automatic retry reuses the frozen snapshot (unchanged consumer path). An explicit bulk retry of a FAILED, unsynced, bulk document refreshes the snapshot (`replaceBulkSnapshot`) and requeues in the same transaction, keeping number, template version and runtime values; any other document is requeued without refresh by the manual endpoint only. Tables are resolved once per request (the snapshot boundary is the request start). | executor, `GeneratedDocumentService` |
| 6 | Retry-all: `POST …/bulk-document-generation/retry-failed`, optional body `{wantsPdf, signatureId}`, strict authorization as the bulk POST, eligibility and 50 bound as in spec RETRY-ALL, one transaction per document, 202 only if an item is `REQUEUED`. | spec RETRY-ALL, tasks RA-* |
| 7 | PDF and signature options are not persisted; omitted means `wantsPdf=false`, no signature; a signature not owned gives `SIGNATURE_NOT_OWNED` per item; the API documentation says so. No V34. | spec RETRY-ALL |
| 8 | Exactly one outbox row and one `DocumentGenerationMessageEvent` per queued or requeued item, written inside the item transaction; none for a rolled-back item. | executor |
| 9 | Reconciliation: `GET …/bulk-document-generation`, `SHIPMENT_READ` and `DOCUMENT_READ`, `Cache-Control: no-store`, direct repository read, no write, the same 403 for an existing and an unknown shipment, 404 for missing or inactive; documents are the shipment's active, non-cancelled, linked documents. | `ShipmentBulkReconciliationService` |
| 10 | No request ledger, no `requestId`, no idempotency key in v1 (DEC-01); the reconciliation GET plus the duplicate rule is the recovery path. | spec |
| 11 | Chain boundary: v1 needs V29–V32. V33 stays parked and untouched. Tests that migrate without a target apply V33 only inside their own disposable container and are labelled V1–V33-chain tests. | section 6 |
| 12 | Whole-request errors 400/403/404, at most 50 distinct items, 202 if any `QUEUED` or `REQUEUED` else 200, no 207. | controller |

### 13.2 Task status (evidence in `evidence.md`; no checkbox was changed)
| Task | State | Evidence |
|---|---|---|
| S-01 per-item transactions, typed classification, retry guard R1, legacy adapters removed | **DONE** (source and tests) | EV-S01 |
| S-02 uncertain commit and `COMMIT_OUTCOME_UNCERTAIN` | **DONE** (unit level; on PostgreSQL the rolled-back, retryable branch was observed in S-05, EV-S05-R2b; the lost-acknowledgement-after-commit branch has not run on PostgreSQL) | EV-S01 |
| S-03 controller contract (202/200) | unchanged code; 22 controller tests pass | EV-S01 |
| S-04 request audit entry | present; failure-tolerant; unit-tested | EV-S01 |
| D-01 spec wording | **DONE** | spec.md diff |
| RA-01/RA-02 retry-all | **DONE at unit level** (PostgreSQL proof deferred) | EV-RA |
| S-05 PostgreSQL partial failure, rollback, numbering, outbox | **DONE** (7 tests passed on PostgreSQL, run 2; owner accepted 2026-10-15; limits in the evidence note) | EV-S05-R2, R2a, R2b |
| S-06 PostgreSQL concurrency and lock order | **DONE** (`ShipmentBulkConcurrencyPostgresTest` 16/16, `BulkManualLockOrderPostgresTest` D1–D7 7/7, unit/regression 77/77; PostgreSQL 16.15, chain V1–V33; owner accepted 2026-10-16). Limits: finite race runs, no general deadlock-freedom claim; D7 covers one dirty field (`runtimeValues`), and `update()` against `addDocument`/`removeDocument` is untested; `40P01`/`40001` not exercised end to end on PostgreSQL; bulk-against-bulk concurrent retry stays with S-07; not pinned to V32. D7 exposed a `runtimeValues` update defect, fixed in `GeneratedDocumentMapper` (EV-S06-R5a, R6) | EV-S06-R1 through EV-S06-R9c |
| S-07 PostgreSQL retry atomicity and lost race | **DONE** (`ShipmentBulkRetryAtomicityPostgresTest` 5/5 in EV-S07-R3, the earlier four-test source having passed in EV-S07-R1; `ShipmentBulkRetryLostRacePostgresTest` 1/1 in EV-S07-R2; PostgreSQL 16.15, chain V1–V33; owner accepted 2026-10-18, with decisions S07-D7, S07-D8 and S07-D9). Limits: service-level winner, no HTTP layer, no retry-all, no `40P01`/`55P03` classification, not pinned to V32 | EV-S07-R1, EV-S07-R2, EV-S07-R3 |
| S-08 (PG), S-09, S-10, M-01, S-13 | **DEFERRED: need a disposable PostgreSQL container** | — |

### 13.3 Remaining v1 tasks (scope, acceptance, verification)
- **RA-02 retry-all** — scope: `ShipmentBulkRetryFailedController` (new), `ShipmentBulkGenerationService.retryFailed`, `GeneratedDocumentRepository` candidate query, `RetryFailedRequest` DTO. Acceptance: spec RETRY-ALL. Risks: reusing the retry path must not change the bulk POST (existing tests stay green); authorization before lookup (`ControllerAuthorizationGuardTest`). Verification: unit tests for eligibility, ordering, 50 bound, options applied to each document, `SIGNATURE_NOT_OWNED`, per-item isolation, 202/200, uncertain commit, authorization matrix; `ControllerAuthorizationGuardTest`; non-Docker suite.
- **S-05..S-10, M-01** (deferred): disposable PostgreSQL; commands and impact are given when authorization is requested: `mvn -o test -Dtest=<new PostgresTest classes>` on Testcontainers `postgres:16-alpine`, chain pinned to V32 by a helper, no dev database.
- **S-11 authorization matrix, S-12 regression:** the non-Docker suite (2062 tests on 2026-10-15) covers them at unit level; PostgreSQL regression deferred.
