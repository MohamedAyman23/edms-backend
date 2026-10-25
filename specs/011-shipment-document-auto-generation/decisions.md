# Spec 011 — Decision register (rebuilt 2026-10-15)

Status: **PLAN ONLY. No decision below is made unless its row says DECIDED with a source.** Nothing here authorizes
implementation. `GATE-T030-IMPL` and `GATE-V33-APPLY` are **CLOSED** (see plan.md section 11).
Originals of the previous planning files: `archive/2026-10-15-pre-rebuild/` (SHA256SUMS.txt inside).

## 1. Decided (source recorded)

| ID | Decision | Source | Note |
|---|---|---|---|
| A1 | Per-shipment selections persisted in `shipment_document_selections` | owner, 2026-10-11 (spec.md "Approved decisions") | |
| A2 | Shipment custom values shared across the shipment's documents; item `runtimeValues` override | same | |
| A3 | Automatic retries reuse the snapshot; an explicit bulk retry of a FAILED unsynced bulk document refreshes it, keeping number, template version, runtime values | same | |
| A4 | Strict read authorization on shipment-derived tables with actionable feedback; no implicit grant broadening | same | |
| A5 | Uncached GET endpoint for reconciliation | same | answers clarification 5a |
| A6 | At most 50 items per bulk request | same | |
| P-1 | Policy S: ledger-style records store plain values and snapshots, not foreign keys to business tables | plan.md (archive) status block: "OWNER-APPROVED, architectural policy only" | Applies only if a ledger is ever built |
| P-2 | Planning may be rebuilt; the old plan, task graph and decision structure are not required destinations | owner message, 2026-10-15 | Authorizes planning-file edits only |
| P-3 | Create lock order stays **numbering counter, then shipment** | verified in code (plan.md section 6); required by owner message | Not a product decision; a constraint |

Not decided by any source found: that the durable ledger (Amendment A/B, V33) is required. The archived spec.md text that
says the plan amendments "supersede" the spec is documentation alignment (T030.0), never accepted by the owner
(`archive/.../decisions.md` section 8 lists T030.0 as awaiting confirmation).

## 2. Owner decisions required

Each decision lists what it blocks. Nothing outside the "Blocks" column waits for it.

### DEC-01 — Best-effort duplicate prevention versus durable request identity (spec clarification 5b)
- **Options.** (BE) Best-effort: duplicate prevention by the shipment-row lock and re-check; the shipment GET (A5) is the
  recovery read; a resubmission is safe. (DR) Durable request identity: a server-issued `requestId` with a ledger
  (V33 or a successor) giving exact per-request outcomes.
- **Evidence.** plan.md section 3 (ADR). Neither option is required by A1–A6 or AC1–AC13; 5b is open in spec.md.
- **Recommendation (not a decision): BE.** DR only if the owner wants exact per-request outcome discovery, a request
  history, or request-id reconciliation.
- **Blocks.** Track S implementation (tasks S-*) if BE; track L (re-plan from archive) if DR. All of phases B and C
  (baseline, foundation acceptance, contract decisions) proceed regardless.
- **State: OPEN.**

### DEC-02 — HTTP status semantics
- Current written rule (spec AC4): 202 if any item is `QUEUED`/`REQUEUED`, otherwise 200. Archived T031 and T032 disagree
  with each other; T032 also mentions `PENDING`/`UNKNOWN`, states that exist only in the ledger design.
- **Options.** (a) Keep AC4: mixed and any-queued give 202; rejected-only and duplicate-only give 200. (b) 202 always
  when the request was accepted for processing. (c) 207 multi-status for mixed. (b) and (c) change the written criterion.
- **Blocks.** S-03 (controller contract) and the API tests only.
- **State: OPEN.** Recommendation: (a), because it is the written criterion and the existing manual endpoint returns 202 for queued work.

### DEC-03 — Outcome for an item whose commit acknowledgement was lost (track S only)
- **Facts.** The orchestrator maps every exception to `FAILED_TO_QUEUE` today (ShipmentBulkGenerationService.java:161-163).
  After a lost acknowledgement the item may exist.
- **Options.** (a) Re-read the shipment's live documents after the exception; if one now blocks, report it as
  `IN_PROGRESS`/`ALREADY_EXISTS`; otherwise `FAILED_TO_QUEUE` with `retryable=true` (a resubmission is safe because of the duplicate guard). No contract change. (b) Add a new item outcome (for example `UNKNOWN`) — a contract change.
- **Blocks.** S-02 and the response DTO only.
- **State: OPEN.** Recommendation: (a).

### DEC-04 — Unknown document type (only relevant to the chosen design)
- Under BE there is no ledger snapshot, so a per-item `REJECTED` with reason `TYPE_NOT_FOUND` is possible and needs no
  schema change. Under DR, V33's NOT NULL `type_code`/`type_name` conflict with `TYPE_NOT_FOUND`; the archived options were
  A (leave), B (nullable snapshots by a forward migration), C (reject the whole request with 400).
- **Blocks.** Nothing under BE except the confirmation of the per-item contract; the DR options only if DEC-01 = DR.
- **State: OPEN, conditional.**

### DEC-05 — Access grants (U1)
- Verified seed grants (spec.md "Verified facts"): the strict bulk endpoint is ADMINISTRATOR-only. Effective grants of
  running databases are UNKNOWN. Spec 011 changes no grant.
- **Options.** (a) Accept ADMINISTRATOR-only for v1. (b) Open a separate grant decision (new migration or administration step, own tests).
- **Blocks.** Deployment usability only; no code task. **State: OPEN.**

### DEC-06 — Retention and purge for request history
- Relevant **only** if DR. V33 forbids delete and truncate and defines no purge path.
- **State: OPEN, conditional on DEC-01 = DR.**

### DEC-07 — Optional bulk-only unique index (formerly V34)
- Defense in depth for the application-level duplicate guard. Needs a data-risk check of existing rows and owner approval.
  **Optional; blocks nothing.** **State: OPEN, deferred.**

### DEC-08 — Bounds and timeouts
- No request deadline, statement timeout or per-item database timeout is configured for this path (VERIFIED: none in
  application*.properties; `lock_timeout` is set only inside the archived ledger gate). Production gateway timeout: UNKNOWN.
- The owner supplies (or authorizes measuring) the values; the plan invents none. **Blocks.** S-05 timeout test thresholds and S-09 only. **State: OPEN.**

### DEC-09 — Commit strategy
- All Spec 011 work is uncommitted and shares the working tree with other work (plan.md section 1). The owner chooses how
  to split it into commits. **Blocks.** The commit gate task (S-15) and, in practice, a safe baseline for any implementation.
  **State: OPEN.**

### DEC-10 — Disposition of planning artifacts and parked code
- Approve: (i) the archive mapping in plan.md section 10; (ii) removal of `architecture.md` and `session-handoff.md` from the
  live folder (they are archived; they are left in place for now); (iii) V33 and the ledger classes stay **parked**, not
  retired, until a separate decision after release.
  **State: OPEN.**

### DEC-11 — Foundation acceptance
- Acceptance of tasks old T001–T029 (V29–V32, defaults, selections, custom values, `bulk_generated`, resolver, snapshot
  methods) requires fresh evidence (task B-03) and an owner acceptance row in evidence.md. **State: OPEN.**

## 3. Stale statements in the archived files that this register supersedes

| Archived statement | Where | Disposition |
|---|---|---|
| T034 checked while T033 unchecked; T030.6 checked while T030.5 unchecked | archive tasks.md | Obsolete. The new tasks.md has no checked box; every task starts unchecked and is accepted only by an evidence row. |
| "Create path takes the shipment lock first" (earlier audit wording) | audit reports, this session | Wrong. Actual order is counter then shipment (plan.md section 6). |
| Gates G-A to G-D, `GATE-T030-IMPL` definition | archive decisions.md | Retained only as the two closed gates in plan.md section 11. |

## 4. Owner decisions recorded 2026-10-15 (appended; sections 1–3 above are unchanged)

| ID | Decision | State |
|---|---|---|
| DEC-01 | Best-effort duplicate prevention for v1; no durable request ledger, no `requestId` | DECIDED |
| DEC-02 | HTTP 202 only when at least one item is `QUEUED` or `REQUEUED`; otherwise 200 (AC4); no 207 | DECIDED |
| DEC-03 | Re-read persisted state after an uncertain commit acknowledgement; do not guess if it cannot establish the outcome | DECIDED (result wording: DEC-14, open) |
| DEC-05 | Accept seed-grant behavior for v1 (strict bulk POST is ADMINISTRATOR-only); no grant change in this feature | DECIDED |
| DEC-08 | Measure before choosing numeric timeouts and concurrency limits (task M-01); none invented | DECIDED (numbers open) |
| DEC-09 | Path-specific change separation plan, including mixed-file hunks, before implementation; no staging | DECIDED; plan in `final-plan.md` section 3 awaits approval |
| DEC-10 | V33 and the ledger stay parked; not deleted or moved; dependencies and test impact documented (`final-plan.md` section 5). The proposal to remove `architecture.md` and `session-handoff.md` (plan.md section 10) is withdrawn | DECIDED |
| DEC-11 | F-01..F-04 accepted only after reproducible evidence and explicit owner acceptance | DECIDED |
| DEC-12 | Requirement to retry all eligible failed bulk-generated documents of a shipment; contract in `final-plan.md` section 7 | DECIDED; contract text awaits approval |
| DB-1 | Development database data may be lost; a fresh rebuild may be planned; no destructive command before approval | DECIDED (planning only) |
| DEC-04, 06, 07 | closed or deferred by DEC-01 (unknown type = per-item `REJECTED`/`TYPE_NOT_FOUND`; no retention policy needed; bulk unique index deferred) | CLOSED / DEFERRED |
| DEC-13 | Reuse `BulkTransactionRunner` (no V33 dependency) as the per-item transaction mechanism | OPEN, recommended |
| DEC-14 | Uncertain commit after the re-read: `FAILED_TO_QUEUE`, `retryable=true`, reason `COMMIT_OUTCOME_UNCERTAIN` | OPEN, recommended |

## 5. Owner decisions recorded 2026-10-15 (second round; appended)

| ID | Decision | State |
|---|---|---|
| DEC-13 | Reuse `BulkTransactionRunner` for per-item transactions. Before implementation (S-01) verify independence from V33 and the ledger and the correctness and test adequacy of its COMMITTED / CONFIRMED_ROLLBACK / UNCERTAIN classification | APPROVED. Read-only verification done in B-04 (see `final-plan.md` section 12) |
| DEC-14 | Add reason `COMMIT_OUTCOME_UNCERTAIN`: if the outcome stays uncertain after re-reading persisted state, return `FAILED_TO_QUEUE`, `retryable=true`. Never infer a confirmed rollback because the expected document is missing. If a blocking document is found, report its actual state, never `QUEUED` | APPROVED |
| DEC-15 | Retry-all takes an optional body `{ "wantsPdf": boolean, "signatureId": UUID }`. Omitted options mean `wantsPdf=false` and no signature. The supplied options apply to every eligible retried document. Per-item `SIGNATURE_NOT_OWNED` is kept. The original PDF/signature options are not persisted (VERIFIED: no such field on `GeneratedDocument`), so omitted options do not reproduce them; this must be stated in the contract and the API documentation. No V34. 50-document bound and ordering by type code, then document id, unchanged | APPROVED |
| DEC-12 | Retry-all contract (`final-plan.md` section 7 as amended by DEC-15) | APPROVED in principle; eligibility, per-item isolation, authorization, retry safety, snapshot refresh, outbox and the 50 bound are to be verified in the task plan (done in `final-plan.md` section 12) |
| B-03 | Foundation evidence run | APPROVED IN PRINCIPLE; the exact run plan must be approved before anything is run |

## 6. S-07 contract decisions (2026-10-18; owner-authorized test authoring; runs are recorded in EV-S07-R1, EV-S07-R2 and EV-S07-R3)

Source of truth for S-07: `final-plan.md` §8 (task graph) and §13, `spec.md` RETRY and AC7/AC8. On 2026-10-18 the owner accepted S07-D7, S07-D8 and S07-D9 and the EV-S07-R1, EV-S07-R2 and EV-S07-R3 evidence package with its documented limitations (see the owner acceptance record at the end of `evidence.md`).

| ID | Decision | Rationale and source |
|---|---|---|
| S07-D1 | Prerequisite is **S-05 (RUN)**, as in `final-plan.md` §8; the `tasks.md` S-07 line and dependency entry are corrected from S-01. S-01 is reached through S-05. No completion status changed | `final-plan.md` §8 supersedes `tasks.md` (`tasks.md` header); S-05 accepted 2026-10-15 (EV-S05-R2) |
| S07-D2 | The loser of two concurrent bulk retries is compared with the **winner's committed state**, not the pre-race snapshot: each request resolves its own marked shipment tables, the final snapshot must carry the winner's mark and not the loser's, differ from the pre-race snapshot, and attempts, status and outbox rows must show exactly one requeue | Spec AC7 ("queue it once, report the loser `IN_PROGRESS`"); `spec.md` RETRY (refresh at the request's start) |
| S07-D3 | Bulk against bulk is serialized by the shipment row lock; the loser re-reads the document under the lock, finds it `PROCESSING`, and reports `IN_PROGRESS` through the ordinary branch (`ShipmentBulkItemExecutor.retry`). The `LOST_RACE`/`mustRollBack` branch (optimistic loss in `requeueForGeneration`) needs a writer that does not take the shipment lock (manual `/requeue`, already covered by S-06 D5) and is **out of scope** for S-07; no such path is forced | Source read of `retry`; `final-plan.md` §4 (R2), §10 I8 |
| S07-D4 | Atomicity fault: a test trigger on `outbox_messages` raises SQLSTATE 40001 for a marked document. `requeueForGeneration` uses `saveAndFlush`, so the document UPDATE (snapshot and status in one statement; `replaceBulkSnapshot` only calls `save`) is already executed when the outbox row is written; the fault therefore lands after the snapshot write and before commit. A second trigger bumps a non-transactional sequence when that UPDATE runs, to prove the write reached the database before the rollback. The S-05 trigger pattern is reused | `GeneratedDocumentService.replaceBulkSnapshot` and `requeueForGeneration`; `ShipmentBulkGenerationPostgresTest.installFaultTrigger` |
| S07-D5 | Refresh eligibility is `!synced && bulkGenerated` (unchanged). A FAILED synced document and a FAILED non-bulk document are requeued with the snapshot untouched and `refreshed=false`; number, template version and runtime values are kept in every case | `spec.md` RETRY; executor `retry` |
| S07-D6 | Out of scope: S-09 (outbox consumer, later-edit consistency), RA-03 (retry-all), the HTTP layer, the generic document PUT contract (which still clears `runtimeValues` when omitted; separate finding, unchanged). No production code change is needed: the contract is already implemented (executor, service, runner) | Source read; `evidence.md` EV-S06 limits |

### Amendments to section 6 (2026-10-18; appended; the S07-D3 row above is kept as written)

| ID | Decision | Rationale and source |
|---|---|---|
| S07-D3a | **Corrects S07-D3.** The part of S07-D3 that holds: bulk against bulk is serialized by the shipment row lock, so the loser takes the `PROCESSING` to `IN_PROGRESS` branch of `ShipmentBulkItemExecutor.retry` and does not reach the optimistic path. The part withdrawn: S07-D3 called the `LOST_RACE` / `mustRollBack` path "out of scope" and cited `final-plan.md` section 4 (R2) and section 10 (I8) for it. Those lines say the opposite: R2 (`final-plan.md`, originally lines 134 to 136, now 134 to 138) ends "S-07 proves it" and I8 routes the missing rollback-only mechanism to R2. The `LOST_RACE` rollback proof is **required by S-07**. It needs a writer that does not take the shipment lock, so it is a separate scenario against a service-level requeue: `ShipmentBulkRetryLostRacePostgresTest` (EV-S07-R2). The earlier S-06 D5 evidence (`BulkManualLockOrderPostgresTest`, EV-S06-R3b and R9b) is kept as partial: it raced the executor against a manual requeue and observed `LOST_RACE`, but it accepted `COMMITTED` or `CONFIRMED_ROLLBACK`, did not read the loser's snapshot, status or version, and did not go through the full service, so it did not replace the S-07 proof | `final-plan.md` R2 (lines 134 to 138) and I8 (line 338, originally 334); `ShipmentBulkItemExecutor.retry`; EV-S06-R3b, R9b; EV-S07-R2 |
| S07-D7 | `final-plan.md finding R3` (request-start snapshot boundary; not the evidence entry EV-S07-R3) is met by source and unit-test evidence, with no PostgreSQL run required: the service resolves the shipment tables once, before the items (`ShipmentBulkGenerationService.java` line 137); the retry command carries that same instance and the tables are resolved once per request (`ShipmentBulkGenerationRetryTest.java` lines 205 to 206 and 480); the executor composes the refresh only from `command.shipmentTables()` (`ShipmentBulkItemExecutor.java` line 256) and the executor unit tests pin that (`ShipmentBulkItemExecutorTest.java` lines 239 and 261). The `spec.md` RETRY text is clarified accordingly. The race test of EV-S07-R1 does not distinguish request-start from lock-time resolution and is not cited for `final-plan.md finding R3`. Accepted by the owner on 2026-10-18 | `final-plan.md finding R3` (lines 139 to 143, originally 137 to 138); `spec.md` lines 516 and 547 to 549 |
| S07-D8 | "Automatic retry keeps the snapshot" is the unchanged consumer path (`final-plan.md` contract 5, `spec.md` RETRY and AC8). It is assigned to **S-09** (snapshot consistency, the consumer's attempt checks), with **S-12** as regression coverage, and removed from the S-07 evidence column. S-07 is not expanded. No existing test was found that asserts it; that gap belongs to S-09. Accepted by the owner on 2026-10-18 | `final-plan.md` section 8 rows S-07 and S-09 (lines 250 and 252, originally 246 and 248) and contract 5 (line 396, originally 392); `tasks.md` S-09 and S-12 |
| S07-D9 (accepted by the owner on 2026-10-18) | The runtime-values gap named in the EV-S07-R1 review (the refresh path had never been tested with non-empty stored runtime values, which `spec.md` RETRY and AC8 require to be preserved) is addressed by one added test in `ShipmentBulkRetryAtomicityPostgresTest`, run as EV-S07-R3. Because the class source changed after EV-S07-R1, EV-S07-R1 stays the record of the four-test source and the five-test run is a separate entry. No production code changed. On 2026-10-18 the owner accepted the evidence entries EV-S07-R1, EV-S07-R2 and EV-S07-R3 with their documented limitations, S07-D7, S07-D8, and this reading of "ineligible not refreshed" (the PostgreSQL cases required by that criterion are a FAILED synced document and a FAILED non-bulk document; other states are covered at unit level only and are not required on PostgreSQL) | `spec.md` RETRY and AC8; `tasks.md` S-07; EV-S07-R1 limits; EV-S07-R3 |
| S07-D10 (owner-approved 2026-10-18) | Fixes the stale lost-race payload (F1 / M-1): after a lost optimistic race (a `LOST_RACE` decision or an `OptimisticLockingFailureException` body failure) the service reported the pre-lock entity, so its status and attempt could be stale. It now re-reads the document by id (plain `findById`) and maps it four ways. (1) Missing, or not linked to this shipment: `REJECTED` / `DOCUMENT_NO_LONGER_RETRYABLE` with no document fields. (2) Inactive or `CANCELLED`: `REJECTED` / `DOCUMENT_NO_LONGER_RETRYABLE` with the current document fields. (3) Otherwise: `IN_PROGRESS` with the current status and attempt. (4) The re-read fails: `IN_PROGRESS` with the document id only. R1 is preserved (an unlinked document is never reported). R2 is unchanged (the outcome stays `IN_PROGRESS`; the persisted state is the winner's). The re-read happens only after a `CONFIRMED_ROLLBACK`; an `UNCERTAIN` classification keeps its earlier branch. No new enum value or reason code. EV-S07-R2 and the 2026-10-18 S-07 acceptance stay historical (FG-01-1). Verification is pending and needs separate owner authorization | `ShipmentBulkGenerationService.afterLostRace`; `ShipmentBulkItemExecutor.retry` under-lock checks; `spec.md` RETRY and the `TRANSIENT_DATABASE_CONFLICT` row; `ShipmentBulkGenerationRetryTest`; `ShipmentBulkRetryLostRacePostgresTest` |
| S07-D11 (owner-authorized 2026-10-18; clarifies S07-D10, which is kept as written) | Wording only, no behavior change. (a) Case (4) of S07-D10 also covers a failure of the shipment-linkage check that follows the re-read (the check reads the document's lazy shipment association): any `RuntimeException` from the re-read or the check gives `IN_PROGRESS` with the document id only. (b) Per-document audit rows (`AuditLogService.logAction`) join the item transaction, so the loser's audit rows roll back with it; the request-level `BULK_DOCUMENT_GENERATION` entry is still written. (c) An `UNCERTAIN` rollback of a lost race is not re-read by id; it follows the uncertain-commit rule. Unit tests pin (a) and (c) | `ShipmentBulkGenerationService.afterLostRace` and `afterRetry`; `AuditLogService.logAction`; EV-S07-R2e; `ShipmentBulkGenerationRetryTest`; `spec.md` `TRANSIENT_DATABASE_CONFLICT` row and REL |

## 7. FG-01: foundation-gap ruling (2026-10-18; appended)

Owner ruling on the dependency of S-05..S-10 and RA-03 on G-FOUND. This section adds a
ruling. No existing entry, acceptance record, evidence entry or limit is changed.
The authoritative graph remains `final-plan.md` section 8.

| ID | Ruling |
|---|---|
| FG-01-1 | The owner acceptances of S-05 (2026-10-15), S-06 (2026-10-16) and S-07 (2026-10-18) stand. They are not reopened or retested. Their evidence entries and every documented limit (including the chain V1 to V33, not pinned to V32) keep their historical meaning. |
| FG-01-2 | Narrow exception. For S-09, S-10 and RA-03 only, the absence of an accepted G-FOUND (reached through S-05 to S-01 and S-05 to S-00) is not a blocker to starting the task, provided the task's other prerequisites in `final-plan.md` section 8 are met. The exception is used only if the owner names it when authorizing the task. It does not mark G-FOUND, F-01..F-04, S-00 or S-01 as accepted. It applies to no other task, including S-11, M-01, S-12, S-13, S-14 and S-16. |
| FG-01-3 | G-FOUND stays a hard gate for S-08 and for G-RELEASE. S-08 must not start before G-FOUND is accepted. G-RELEASE additionally requires every required task's evidence under its own rule. |
| FG-01-4 | DEC-11 is unchanged. F-01..F-04 and G-FOUND are accepted only after reproducible evidence and an explicit owner acceptance row. Evidence from S-09, S-10 and RA-03, and from S-05..S-07, is not B-03 evidence and is not acceptance evidence for F-01..F-04. |
| FG-01-5 | The intended order is B-03 first: B-03 is completed and G-FOUND accepted before S-09, S-10 and RA-03 proceed. In every case B-03 must be completed and G-FOUND accepted before S-08 starts. B-03 still requires its prerequisites in `final-plan.md` section 8 (B-02, B-04, AUTH-RUN) and an exact run plan approved by the owner (section 5, row B-03). Completion of B-03 is not acceptance: F-01..F-04 and G-FOUND need their own acceptance rows. If foundation source changes after B-03, the affected classes are re-run so that evidence postdates the last source change. |
| FG-01-6 | If B-03 or a later run shows a defect in the foundation, evidence recorded under FG-01-2 is reassessed by the owner, and nothing recorded under the exception counts as accepted until that reassessment. Evidence rows of exception tasks are labelled "recorded under FG-01-2". |
| FG-01-7 | S-00 (the V32-pinned chain) remains an open, separate owner decision: done, waived or deferred. FG-01 neither decides nor implies it. The S-05 acceptance already records that S-00 was not done. |
| FG-01-8 | RA-03 additionally requires RA-02, and therefore RA-01, S-01 and D-01, to have their own acceptance rows, as the task rules require. FG-01 supplies none of them. |
| FG-01-9 | No authorization is given by this section. Each implementation or RUN task (S-09, S-10, RA-03, B-03 and any other) needs its own named authorization and, for RUN tasks, its own AUTH-RUN. No file is edited, no status or checkbox changed and no test run by this ruling. |

Owner approved this wording in the working conversation on 2026-10-18.

## 8. S-00: chain pinning decision (2026-10-18; appended)

Owner decision on S-00 (a test helper that migrates a disposable database to target 32 and
asserts max(version)=32), which FG-01-7 left open. This section adds a decision. No
existing entry, acceptance record, evidence entry or limit is changed.

| ID | Decision |
|---|---|
| S00-D1 | S-00 is **deferred, not waived and not done**. It stays a required task on the path to G-RELEASE. |
| S00-D2 | Scheduling: S-00 is done after G-FOUND is accepted (graph edge `S-00: G-FOUND`, `final-plan.md` section 8) and before the first new PostgreSQL test of S-09, S-10 or RA-03 is written. It is not done before B-03, and no exception to G-FOUND is made for it. |
| S00-D3 | Scope when it is authorized: one shared test-support helper (test code only) that applies Flyway to target 32 on a disposable database and asserts `max(version)=32`, used by the new v1 PostgreSQL tests. No production code, no application configuration, no migration file, and no deployment-level Flyway target is changed. |
| S00-D4 | Existing PostgreSQL tests are not retrofitted onto the helper. The one planned retarget stays as written in `final-plan.md` section 12.5 (`BulkManualLockOrderPostgresTest`) and needs its own authorization. |
| S00-D5 | Until S-00 is done, evidence that ran on a chain from `classpath:db/migration` without a target stays labelled V1 to V33, as in `final-plan.md` section 13.1 row 11. The S-05, S-06 and S-07 records and their limits are unchanged. |
| S00-D6 | The fate of V33 and the ledger is not decided here. It stays with P-01 and O-02 and DEC-10 (parked, not deleted or moved). |
| S00-D7 | The B-03 run plan records, per class, which chain the class applies (its own target, or no target). That table is made by a read-only look at the classes and is part of the run plan the owner approves. |
| S00-D8 | No authorization is given by this section. S-00 itself needs a named authorization when its time comes. |

Owner approved this wording in the working conversation on 2026-10-18.

## 9. B-02: commit-split plan approval with amendments (2026-10-18; appended)

Owner decision on B-02 (`final-plan.md` section 3). The plan was checked read-only against the
working tree on 2026-10-18 (HEAD cc32464, 135 status entries, 22 modified tracked files, nothing
staged). This section adds a decision. `final-plan.md` section 3 and all existing entries are
unchanged.

| ID | Decision |
|---|---|
| B02-D1 | `final-plan.md` section 3 is approved as the commit-split plan, with amendments B02-D2 to B02-D5. Approval of the list stages nothing, commits nothing, and authorizes no Git operation. |
| B02-D2 | New group **C-4b** (runtime values update fix): the third hunk of `GeneratedDocumentMapper.java` (the `runtimeValues` expression, EV-S06-R5a and R6) and the new test `GeneratedDocumentMapperRuntimeValuesTest`. The fix repairs code already committed (`7e4a587`) and does not depend on V32; it is ordered before C-4. The two `bulkGenerated` ignore hunks of the same file stay in C-4. |
| B02-D3 | `GeneratedDocumentRepository.java`: the duplicate-guard finder stays in C-4; `findRetryFailedCandidates` (retry-all) belongs to C-6. The two methods are adjacent (one hunk in git), so they are split with an edited hunk or a prepared patch. |
| B02-D4 | Files created after the plan are assigned as follows. C-6: `BulkFailureClassifier` (and its test), `ShipmentBulkRetryFailedController` and its tests, the bulk DTOs, `BulkTransactionRunner` (DEC-13), the S-05, S-06 and S-07 PostgreSQL test classes, `BulkTestSupport`, `RecordingTransactionManager`, `BulkManualLockOrderPostgresTest`, `AppDatasourceLockEvidencePostgresTest`, and `DocumentTypeDefaultTemplateLoadingPostgresTest` together with the `findAllById` entity-graph hunk of `DocumentTypeRepository`. C-7 (parked): `BulkGenerationLedger`, V33 and the ledger tests of `final-plan.md` section 5. Files in the shared `ledger/` folders are staged by explicit file path, never by folder. The `java.util.List` import of `DocumentTypeRepository` serves C-1 and C-6 and is handled so that each group compiles alone. |
| B02-D5 | Not yet done and required before COMMIT-GATE, each under its own authorization: (a) the compile-alone check of every group on a scratchpad copy; (b) the final hunk check of the BR-033 and BR-015 hunks (`BUG-REGISTRY.md`, `SECURITY-HANDOFF.md`, `pom.xml`), which was read on 2026-10-18 and matched the plan, repeated at commit time. C-6 stays empty until S-01..S-04 have acceptance rows. C-8 (docs) follows D-01 and S-15. |
| B02-D6 | The files that are not Spec 011 stay untouched and unstaged: `EDMS-BUG-AUDIT.md`, specs 004, 006, 009, the 010 `commit-plan/` and `session-handoff.md`, and the BR-033 / BR-015 hunks (groups C-A and C-B are the owner's own work). |
| B02-D7 | No commit message is decided here. Any future commit uses the owner's exact message. |

Owner approved this wording in the working conversation on 2026-10-18.

## 10. Post-commit verification and the S-07 F2 exception (2026-10-18; appended)

Owner approval in the working conversation on 2026-10-18 (Option A with conditions (a) and (b)). Earlier sections are unchanged.

| ID | Decision |
|---|---|
| PC-D1 | **Gap closed.** Before this decision no gate tied a test run to a commit: S-13 and G-RELEASE run on the working tree before any commit, the evidence-row `git rev-parse HEAD` stays `cc32464` while Spec 011 is uncommitted, and B02-D5(a) checks compilation only, on a scratchpad copy. New task **PC-VERIFY** (`tasks.md`, `final-plan.md` section 8) runs after COMMIT-GATE in a separate `git worktree` at the commit SHA. It requires that each group commit compiles and that the final SHA passes S-13's commands (including `*IT` on throwaway containers per the README, never the dev database) and the S-07 PostgreSQL classes on Testcontainers. The worktree must be clean and at the intended SHA, and its `src/` + `pom.xml` manifest must equal the G-RELEASE manifest. A failure or any difference, including build inputs left uncommitted (BR-033 `pom.xml` hunks, parked C-7 files), blocks release until the owner resolves it and PC-VERIFY passes on a new SHA. G-RELEASE is still checked before COMMIT-GATE; release itself now also requires PC-VERIFY. The commit groups (B-02, B02-D1..D7) and every other acceptance criterion are unchanged. |
| PC-D2 | **S-07 F2 exception.** F2 as originally defined (the S-07 tests re-run at a commit, with that commit's SHA and file hashes) is **not met** and is not recorded as passed. A commit holding only the F1 files cannot compile at HEAD (they depend on uncommitted Spec 011 classes, modified tracked files and V29-V33), and committing Spec 011 now would pre-empt DEC-09 and COMMIT-GATE. For S-07, F2 is replaced by working-tree source identity: a SHA-256 manifest of every file under `src/` plus `pom.xml`, equal before and after the S-07 runs (EV-S07-F2a..F2e). Commit identity for this source is deferred to PC-VERIFY (PC-D1), which is release-blocking. No "six required files" list exists in the repository; the manifest covers the whole build input set instead. |

## 11. PC-VERIFY correction: proposed decisions (2026-10-19; appended)

Status: **PROPOSED**. The owner gave these design directions in the working conversation on 2026-10-19 after the review APPROVE WITH CHANGES (EV-PCV-REV1). They become decisions only after the corrected design (`execution-plan.md` section 13) passes its Opus design review and the owner accepts it. Nothing here authorizes a commit, a push, staging, a worktree operation, or a test run.

| ID | Proposed decision |
|---|---|
| PC-D3 | Full `mvn test` with the README throwaway-container variables; a frozen required-class inventory per gate phase; exactly one report per class; missing report, `tests=0` or an unlisted skip fails the gate. |
| PC-D4 | Option (a) sequencing: the BR-033 `pom.xml` pins (the whole current diff, three dependency-version hunks) are committed by the owner before the Spec 011 groups; BR-015 is a prerequisite only if it has `src/` hunks. Manifest identity is Git blob IDs. Required build inputs are never excluded to force equality. BR-033 and BR-015 remain protected. |
| PC-D5 | The C-7 exclusion manifest (exact paths and blob IDs) is frozen at G-RELEASE and owner-reviewed. Any unapproved addition or removal, and any required v1 failure, blocks release. Parked checks are listed explicitly as in or out of v1 scope. |
| PC-D6 | On failure: block release, diagnose, correct in a new controlled change group, rerun the complete applicable gate on the new target SHA. A pass is never reused across SHAs; history is never rewritten. |
| PC-D7 | D-K does not authorize `git worktree add/remove`. Each such operation states the exact path and effect first and respects the Git safety rules. |
| PC-D8 | A full-suite dry run on an isolated scratch copy of the planned commit content (no C-7) precedes COMMIT-GATE, on `127.0.0.1` throwaway infrastructure only, never `almanara_edms_dev`, with cleanup limited to what the run created. |
| PC-D9 | `LibreOfficeExternalImageContainerTest` is required (not waived or deleted) with an explicitly identified image; the `BulkGenerationReconciliationTest` pair is classified by its dependency (S-08 / AC10), with zero expected skips once the component exists. |

## 12. S07-CLOSE acceptance and FX-05 authorization (2026-10-19; appended)

Owner ruling in the working conversation on 2026-10-19.

| ID | Decision |
|---|---|
| S07-CLOSE | **Accepted** under PC-D2, using EV-S07-R4 (127 unit + 6 PostgreSQL tests on working-tree source, manifest `ad9e908e…a645` unchanged). The original F2 (tests re-run at a commit, with that commit's SHA) is **NOT MET** and is not recorded as passed. Commit-bound verification is still owed by PC-VERIFY, which stays release-blocking until its corrected gate (`execution-plan.md` section 13) is independently reviewed and passes. This is not release approval. |
| D-A..D-K | **Not accepted as a batch; all remain PROPOSED.** D-E2 as proposed is not approved: BR-033/BR-015 are not committed by this work and required build inputs are not excluded to force manifest equality. D-A (profile-wide `spring.flyway.target=32`) is not approved pending migration-safety review. |
| FX-05 | **Authorized** (only): serialize `ShipmentDefaultsService.replace` (AUD-05). Opus pre-review, Sonnet implementation, Opus post-review, targeted tests on isolated Testcontainers bound to 127.0.0.1 only. FX-01/02/04/06/07 are not authorized. |

## 12. PC-VERIFY design: owner decisions O1-O6 (2026-10-19; appended)

Owner decisions in the working conversation on 2026-10-19, following EV-PCV-REV2 (APPROVE WITH CHANGES). Only O1-O5 are decided; O6 is explicitly **not approved**. PC-D3..PC-D9 of section 11 stay PROPOSED as a whole; PC-VERIFY is NOT PASSED. D-A..D-K (execution-plan section 5) are unaffected and unresolved. No commit, push, worktree operation or run is authorized.

| ID | Decision |
|---|---|
| O1 | Parked classes run in a separate named invocation; the main required suite must be green; no silent waiver or deletion. |
| O2 | The manifest adds the three `docker-compose*.yml` files; other required build inputs are identified, not assumed. |
| O3 | Record the exact LibreOffice image ID, `soffice --version` and Dockerfile/build-context provenance where available; no rebuild claimed unless performed. |
| O4 | B02-D5(a) uses `test-compile`. |
| O5 | Dry run on the exact proposed inputs; no commit without the owner's explicit approval after reviewing the exact file list and contents; the gate is rerun on the actual SHA; B02-D5(b) as defined in `execution-plan.md` 13.11; pre-commit evidence does not prove commit identity. |
| O6 | Not approved: the `0.0.0.0` listener needs an inspection of the actual listener and exposure first; loopback or bridge-gateway binding preferred (a separate, owner-authorized test change). |

## 13. AUD-01 / D-A: owner decisions (2026-10-19; appended)

Recorded in `execution-plan.md` 14.1: D-A approved as the minimal change in `application.properties` only (not the dev/prod files by default; stop and report if the tests show it is insufficient); any migration above V32 must fail the build or gate until reviewed; fresh disposable databases with identity and empty-history checks, max version exactly 32, plus a separate already-at-V33 test; a non-disposable database found at V33 is unresolved and release-blocking. Supersedes the S00-D3 "no deployment-level Flyway target" wording and the DB-01 compose-override plan for the deployed chain only. D-B..D-K remain unresolved; PC-VERIFY is NOT PASSED. No commit, push or database access beyond disposable Testcontainers is authorized.

## 14. D-A owner confirmation and FX-01 / FX-05 status (2026-10-19; appended)

Owner confirmation in the working conversation on 2026-10-19, as recorded by the main session. Nothing above is edited or removed. For D-A only, this section supersedes (i) the D-A sentence of the section titled "S07-CLOSE acceptance and FX-05 authorization" (line 245: "not approved pending migration-safety review") and (ii) the statement in the section titled "PC-VERIFY design: owner decisions O1-O6" (line 250) that D-A is unresolved. Both are kept as the earlier state. There are two headings numbered 12; they are not renumbered.

| ID | Decision |
|---|---|
| D-A | **APPROVED, minimal scope only.** (1) Add `spring.flyway.target=32` in `src/main/resources/application.properties` only. (2) V33 stays parked. (3) The target is not removed until Spec 011 is complete and migration and release safety have been verified; item (3) is added by this confirmation. (4) This is not release approval and authorizes no migration against any non-disposable database. (5) It does not approve D-B..D-K, D-E2, O6, PC-D3..PC-D9 or any other unapproved decision. Section 13 and `execution-plan.md` 14.1 are consistent with this entry and stay in force. |
| D-A open items | (a) V33-future migration behavior and the eventual removal of the target stay subject to migration-safety verification (P-01). (b) V33 status of every non-disposable database: UNKNOWN. Release-blocking if any target environment is found at V33 (`execution-plan.md` 14.1); because it is unknown, release safety cannot be shown until it is determined. (c) The four `execution-plan.md` 14.3 consequences are NOT decided and remain open: (1) adding `FlywayTargetAlreadyAtV33ParkedPostgresTest` to exclusion set X; (2) the Dockerfiles entering the O2 manifest; (3) the `.env.prod` and deploy-time-override residual risk; (4) the guard running only in `mvn test` gates. Consequence (2) conflicts with decided O2 (Dockerfiles as provenance only, because no test read them); the conflict is unresolved and needs an owner decision. The 14.3 phrase "accepted by the owner's ... wording" is the implementer's reading, not an owner decision. |
| FX-01 | **Explicitly AUTHORIZED as a task** (owner, 2026-10-19). Implemented in the uncommitted working tree. The authorization does not accept or close FX-01 and does not approve the 14.3 consequences. A fresh Opus review of the FX-01 changes made after EV-FX01-POST is required and none is recorded. **Not accepted, not closed.** See `execution-plan.md` section 15. |
| FX-05 | Authorized by the section titled "S07-CLOSE acceptance and FX-05 authorization". Implemented in the uncommitted working tree. **Not accepted, not closed.** Unbounded lock wait: open; needs an explicit owner disposition (the reviewer's "accepted" in EV-FX05-REV2 is not owner acceptance). See `execution-plan.md` section 15. |
| PC-VERIFY | Unchanged: NOT PASSED, release-blocking. |

## 15. Owner decisions, 2026-10-19 (second session round; appended)

Owner answers in the working conversation on 2026-10-19 to options presented by the main session, with the recommendation marked. Nothing above is edited. These are decisions, not acceptances: no task is accepted or closed by this section, and PC-VERIFY stays NOT PASSED.

| ID | Decision |
|---|---|
| FX-05 lock wait | **Accepted as-is.** No timeout, try-lock or new 409 contract. Basis (CONFIRMED by reading): `AuditLogService.logAction` joins the caller's transaction (it is not `REQUIRES_NEW`), so the lock holder needs no second pool connection; the starvation HYPOTHESIS in `execution-plan.md` 15 and EV-FX05-REV2 is false. Residual cost: each waiting admin PUT holds one pool connection while it queues behind one short `replace` transaction. DEC-08 numbers stay open. |
| D-B | **Exclude** `Shipment.customValues` from shipment basic fields; values reach documents only as runtime values (CV). FX-02 authorized. |
| D-C | **try/finally, rethrow:** the request audit is written with the results collected so far, then the `Error` propagates (500); `Error` is never swallowed. Includes AUD-23 (narrow the post-commit `try`, walk the cause chain for optimistic-lock exceptions). FX-04 authorized. |
| D-D | **(a)+(b):** report the candidate's own id as `REJECTED`/`DOCUMENT_NO_LONGER_RETRYABLE` and amend spec RETRY-ALL; exclude blocked candidates in the candidate query so they cannot exhaust the 50 bound. FX-06 authorized. |
| D-F | **As recommended:** keep per-outcome lists, add the type id when the code is null, audit write stays fail-open after items committed; shipment deactivated mid-request maps to 404; custom-values PUT evicts the shipment caches. FX-07 authorized. |
| D-K | **Standing AUTH-RUN granted** for this plan's RUN tasks: Testcontainers (`postgres:16-alpine`, 127.0.0.1 only) and the README throwaway containers `edms-it-postgres`/`edms-it-redis` (127.0.0.1:55432/56379, fresh `edms_it`, removed by recorded ID). Never `almanara_edms_dev`, `docker-compose*.yml` or a non-disposable database. PC-DRY/PC-VERIFY worktree operations and any image rebuild remain separately authorized. |
| O2 amendment | `Dockerfile.dev` and `Dockerfile.prod` **join the manifest** (a test reads them). The Dockerfile checks and the root compose/Dockerfile file-set pin in `ComposeFlywayOverridesTest` stay. Resolves 14.3 consequence 2. |
| 14.3 (1), (3), (4) | **Accepted:** (1) `FlywayTargetAlreadyAtV33ParkedPostgresTest` joins exclusion set X and runs in the O1 parked invocation; (3) `.env.prod` contents and deploy-time overrides are an accepted untestable residual risk, with a key-only deploy checklist item in S-15; (4) the guard runs in `mvn test` gates, not in image builds. |

Still open: D-G, D-H, D-I, D-J, D-E2, O6, PC-D3..PC-D9, owner acceptance rows for every task, V33 status of non-disposable databases (UNKNOWN, release-blocking if any is at V33).

## 16. Owner items raised 2026-10-19 (second session; not decided)

| ID | Question | Options and consequence | Recommendation |
|---|---|---|---|
| Q-LR | After a lost optimistic race the re-read document is still FAILED (S07-D10 case 3 reports `IN_PROGRESS` with status FAILED). Since AUD-23 the lost-race path is also reached by an optimistic-lock exception anywhere in the cause chain. | (a) keep S07-D10 as is: the client sees IN_PROGRESS/FAILED and must retry by itself; (b) amend S07-D10: a re-read still FAILED with an unchanged attempt count is `FAILED_TO_QUEUE`, retryable, `TRANSIENT_DATABASE_CONFLICT` (a winner that failed again has a higher attempt count and stays IN_PROGRESS). | (b) |
| Q-UC | Retry-all under an uncertain commit outcome: the uncertain-commit rule (DEC-03/14, S07-D11(c)) reports the live blocking document, which may be a sibling, while D-D reports blocked candidates as themselves. | (a) uncertain-commit rule wins (current code); (b) retry-all re-reads the named document and reports it as itself, else `FAILED_TO_QUEUE`/`COMMIT_OUTCOME_UNCERTAIN`. | (b) |
| Q-CV | `custom_values` (V31) deployment status of non-disposable databases (same unknown as V33): if any database has saved template mappings naming `shipments.customValues`, they now fail with "Unknown field" (FX-02). | confirm the column is unreleased (no action), or plan a mapping cleanup before release. | confirm unreleased |

## 17. Owner decisions on section 16 and G-FOUND (2026-10-19; appended)

| ID | Decision |
|---|---|
| G-FOUND | **Accepted** (F-01..F-04) on EV-B03-1. Owner answer in the working conversation, 2026-10-19. |
| S-00 and successors | **Authorized:** S-00, RA-03, S-02b, S-08, S-09, S-10 (test authoring and Testcontainers runs under D-K). `BulkManualLockOrderPostgresTest` is still not retargeted (S00-D4). |
| Q-LR | **Amend S07-D10 case (3):** a re-read still FAILED whose attempt count equals the pre-lock count is `FAILED_TO_QUEUE`, retryable, `TRANSIENT_DATABASE_CONFLICT`; a FAILED document with a higher attempt count (the winner failed again) stays `IN_PROGRESS`. |
| Q-UC | **Retry-all reports the named document itself under an uncertain outcome:** PROCESSING -> `IN_PROGRESS`, any other live non-FAILED status -> `ALREADY_EXISTS` (own id); otherwise `FAILED_TO_QUEUE`/`COMMIT_OUTCOME_UNCERTAIN`, retryable. The bulk generate path keeps the uncertain-commit rule. |
| Q-CV | V31 `custom_values` is unreleased; no mapping cleanup needed. |

## 18. AUD-22 ordering and row-9 owner items (2026-10-19, third session; appended)

| ID | Decision / item |
|---|---|
| AUD-22 | **Owner decision (relayed in the session-resume brief of 2026-10-19):** deterministic selection order in `DocumentDataResolver.merge`: trimmed, `Locale.ROOT` lower-case table name, then selection id (Java `UUID` order), nulls last; `resolve()` and the bulk snapshot list the same tables in the same order whatever the input order. Implemented (EV-R9-1). |
| R9-Q1 (open) | Consequence of AUD-22 for the owner to accept: with two selections of the same table, the renderer keeps the last one per name, which is now the one with the larger id (Java signed UUID order, not PostgreSQL's), on the manual path as well. Before, it was the repository's unordered read. |
| R9-Q2 (open) | RA-03 "retry-all vs unlink/PUTs": (a) waive, citing the bulk-retry races in `ShipmentBulkConcurrencyPostgresTest` (same locked `retry()` body); (b) add retry-all variants to that class (it runs V1-V33, not loopback-bound); (c) authorize retargeting the S-06/S-07 PG classes to `V1ChainPostgres` (test-only), then add (b). Recommendation: (c). |
| R9-Q3 (open) | Whether the S00-D4 exemption covers the uncommitted S-06/S-07 classes `ShipmentBulkConcurrencyPostgresTest`, `ShipmentBulkRetryAtomicityPostgresTest`, `ShipmentBulkRetryLostRacePostgresTest`, `ShipmentBulkGenerationPostgresTest` (V33, ports on all interfaces). Same choice as R9-Q2 (c). |

## 19. Owner decisions on section 18 and row 10 (2026-10-19, fourth session; appended)

Owner decisions in the session-resume brief of 2026-10-19 (fourth session). Nothing above is edited. These are decisions and authorizations, not acceptances: no task is accepted or closed by this section, and PC-VERIFY stays NOT PASSED.

| ID | Decision |
|---|---|
| R9-Q1 | **Accepted:** with several selections of one table, the deterministic order (AUD-22) puts the larger id (Java `UUID` order) last, so it is the one the renderer keeps; the same on the manual path and the bulk snapshot. Implementation and tests unchanged (EV-R9-1, EV-R9-3 item 8). |
| R9-Q2 / R9-Q3 | **Option (c), narrow scope:** only `ShipmentBulkConcurrencyPostgresTest`, `ShipmentBulkRetryAtomicityPostgresTest`, `ShipmentBulkRetryLostRacePostgresTest` and `ShipmentBulkGenerationPostgresTest` move to `V1ChainPostgres` (loopback binding, target 32, `assertAtV32`), then direct retry-all versus unlink/PUT races are added with deterministic coordination. V33 stays parked; no migration file changes; `BulkManualLockOrderPostgresTest` and other V33-dependent tests are not retargeted (S00-D4 still applies to them). Done: EV-R10-2, EV-R10-3. |
| Row 10 | **Execution authorized:** S-11, S-14, S-12, S-13 including the `*IT` scenarios and full regression, under D-K infrastructure only (Testcontainers and `edms-it-*` on 127.0.0.1, never `almanara_edms_dev`). |
| Row 9 NITs | **Inspect first, then fix if justified and test-only.** Dispositions: EV-R10-1. |

## 20. Master execution directive, 2026-10-19 (sixth session; appended)

Source: the owner's "Master execution directive — Spec 011" given to the main session on 2026-10-19. Rows marked OWNER STATEMENT restate what the directive itself says. Rows marked DELEGATED apply the directive's instruction to "use the existing recommended direction where it is consistent with the architecture and business contract" (directive section 14); the owner may overturn any of them. Nothing here accepts a task, passes a gate, or authorizes a commit, push, staging, worktree operation, image rebuild, or access to a non-disposable database.

| ID | Decision | Kind |
|---|---|---|
| D-J | **RA-03 is release-blocking** (directive section 5: "RA-03 is release-blocking"; retry-all remains the v1 policy under DEC-12). | OWNER STATEMENT |
| OPDB-1 | Before G-RELEASE, a **named authorized operator** performs read-only V31/V33 status checks on every non-disposable database and the evidence is recorded (directive section 12, "previously selected"; not found earlier in this file). The engineering session never connects to those databases. Procedure: `operator-handoff-db-status.md`. | OWNER STATEMENT |
| M01-AUTH | M-01 measurements are authorized on disposable Testcontainers databases only (directive section 11). Selecting the numbers (DEC-08b) stays with the owner. | OWNER STATEMENT |
| O6-AUTH | A repository-level fix of the `0.0.0.0` listener is authorized (directive section 10), with no host firewall or network change. This supplies the "own task and owner authorization" that O6 (iii) required. | OWNER STATEMENT |
| D-I | **Spec wording only, no behaviour change:** `TYPE_NOT_FOUND` found inside the item transaction carries the type code read at validation; a create item whose shipment was deactivated after table resolution is `UNEXPECTED_ERROR` (a shipment inactive before resolution is a 404 for the whole request). Applied to `spec.md` (OUT-R rows `TYPE_NOT_FOUND`, `UNEXPECTED_ERROR`). | DELEGATED |
| D-G | **Accepted and recorded as a known limitation (AUD-18):** the strict check (`ShipmentGenerationAccess.missingReadAuthorities`) and the table resolution (`DocumentDataResolver.resolveShipmentTables`) are two reads; a party or port linked to the shipment between them enters the snapshot without the requester's read authority for that table having been checked. Narrow (read authority only; needs a concurrent shipment update by another user within milliseconds; item-level checks still apply). Closing option if the owner overturns this: derive the check from the resolved tables inside the orchestrator (adds a dependency to `ShipmentBulkGenerationService` and touches its unit tests; new task). Recorded in S-15. | DELEGATED |
| D-H | **Not decided (kept open, non-blocking):** allowing an already-saved inactive type to be re-saved changes the SEL/DEF validation contract ("1-50 distinct active types"), which the directive reserves to the owner. | OPEN |
| D-E2, PC-D3..PC-D9 | **Not decided:** PC-D4 option (a) needs the owner to commit BR-033 first; the corrected PC-VERIFY design needs the owner's acceptance as a whole. | OPEN |
| DEC-08b | **Not decided:** M-01 evidence and a recommendation are in `execution-plan.md` section 17; the owner selects. S-16 waits for it. | OPEN |
| AUD-27 | **New owner item** (found by M-01; see `execution-plan.md` section 17): the after-commit immediate publish needs a second pool connection while the committing item still holds its first, and waits up to the broker confirm timeout holding both. Pre-existing shared design (`OutboxMessagePublisher.publishAfterCommit`), also on the manual path; bulk lengthens the exposure. Scope and fix need an owner decision (new task under the tasks.md rule for defects outside the task's scope). | OPEN |

## 21. Seventh session, 2026-10-19: delegated technical decisions (appended)

Source: the owner's "Master directive — Spec 011: complete all work through final regression and verified closure" (seventh session, 2026-10-19), which delegates every ordinary technical decision inside Spec 011 to the engineering session, explicitly including DEC-08b (concurrency limit, overload response, transaction lock timeout, statement timeout, immediate-publish confirmation wait, request deadline) and AUD-27. Rows marked DELEGATED were decided under that authority; the owner may overturn any of them. Nothing here accepts a task for the owner, passes a gate, authorizes a commit, push, staging, worktree operation or image rebuild, or touches a non-disposable database. Design and review: `execution-plan.md` section 18; evidence `evidence.md` EV-R13-*.

| ID | Decision | Kind |
|---|---|---|
| AUD-27 | **Opened as its own task and fixed:** the after-commit fast path of `OutboxMessagePublisher` is handed to a bounded pool of its own (`app.outbox.fast-path.threads` 2, `app.outbox.fast-path.queue-capacity` 500, daemon threads, `AbortPolicy`); the commit callback only submits and never throws; a hand-off that does not fit is dropped (throttled WARN) and the committed PENDING row is delivered by the existing poller. Applies to every caller (bulk, manual generate/requeue, email). Rejected: shorter confirm wait alone (keeps the double hold, more late-confirm duplicates); bulk-only deferral (partial, more invasive in the v1 core, still 50 x confirm on the request thread); larger pool (does not remove the hold); poller-only (latency change). The 6-argument constructor used by tests that build the publisher directly keeps the synchronous behaviour; Spring uses the single `@Autowired` constructor. | DELEGATED |
| DEC-08b-1 | **Concurrent bulk requests per instance: 4** (`app.bulk.max-concurrent-requests`, >= 1), one shared count over `POST .../bulk-document-generation` and `POST .../retry-failed`; fail fast (no waiting thread). Budget (pool 10, the Hikari default the prod profile inherits): 4 bulk request connections (one at a time each after AUD-27) + 2 fast-path + 1 poller during a broker outage = 7 of 10, leaving 3 for all other HTTP traffic and the message consumers, which can need more (generation listener containers up to 4 and 8 consumers, email worker up to 4, `RabbitMQConfig.java:199-200,222-223,265-266`): under a full load those wait in Hikari's queue (no deadlock now that AUD-27 is fixed); the headroom is not guaranteed and the pool must be sized against this when production numbers are known (DEC-08b-R). The limit is per instance. The earlier recommendation of 3 assumed AUD-27 open (2 connections per committing item). | DELEGATED |
| DEC-08b-2 | **Overload response: 503 Service Unavailable**, `Retry-After: 5`, `ApiError` body without details, answered by the two controllers after method security and the strict table check (401, body-validation 400, 403 and 404 keep precedence, in that order); nothing is written for a refused request and the orchestrator does not run (the strict check before it has read the shipment's tables); `GlobalExceptionHandler` unchanged. 503 rather than 429: the bound is server capacity shared by all clients, not a per-client rate. | DELEGATED |
| DEC-08b-3 | **Item `lock_timeout` 5000 ms** (`SET LOCAL` through `set_config(..., true)`, first statement of every bulk item transaction; `app.bulk.item-lock-timeout-ms` >= 1). Max lock wait observed in M-01 was 520 ms (local DB): about 10x headroom. Outcome unchanged from the existing classifier: `FAILED_TO_QUEUE`/`TRANSIENT_DATABASE_CONFLICT`, retryable, confirmed rollback. Supersedes spec "No lock timeout is added" **for bulk item transactions only**; BR-040(b) (production-wide `lock_timeout`) stays deferred. | DELEGATED |
| DEC-08b-4 | **Item `statement_timeout` 15000 ms**, same mechanism (`app.bulk.item-statement-timeout-ms` >= 1, and the lock bound must be below it: startup refuses `lock >= statement`, so a lock wait always ends as the retryable 55P03, never as 57014; added after the closure review, EV-R13-14); a safety net (an item takes 40-55 ms locally). 57014 stays **not retryable** (`UNEXPECTED_ERROR`): lock waits end at the lower lock bound first, so a statement that exceeds 15 s is a slow statement, which a resubmission would likely repeat; the classifier is unchanged. | DELEGATED |
| DEC-08b-5 | **Flush before reporting a queued item:** both item bodies flush the persistence context before returning `QUEUED`/`REQUEUED`, so a lock or statement timeout (or constraint failure) on a deferred write surfaces inside the body (classified, confirmed rollback) instead of from `commit()` (uncertain). Found by the Opus pre-review (EV-R13-1). | DELEGATED |
| DEC-08b-6 | **Immediate-publish confirm wait unchanged at 5000 ms:** after AUD-27 it no longer runs on the request thread; shortening it would only raise the late-confirm duplicate probability. | DELEGATED |
| DEC-08b-7 | **No request deadline in v1:** no gateway timeout is known and a deadline needs a new outcome reason (a contract change). The bounds are per statement, not per item or request: an item runs several lock-taking statements (numbering counter, then shipment), each up to 5 s, and any statement up to 15 s; the orchestrator's reads outside item transactions and Hikari connection waits are not bounded by them. A request's duration is therefore not bounded by a fixed figure; the concurrency limit bounds how many such requests hold connections. | DELEGATED |
| DEC-08b-R | **Revisit criteria:** pool size or instance count changes; production latency or lock-wait measurements; a known gateway timeout G (then require 50 x p99(item) < G); observed 503 rate; fast-path drop WARNs; any `UNEXPECTED_ERROR` from 57014 in production logs. | DELEGATED |
| D-H | **No contract change (for owner confirmation; decisions 20 reserved D-H to the owner):** a saved selection or defaults set that holds a later-deactivated type still cannot be re-saved unchanged (SEL/DEF stay "1-50 distinct active types"); the client removes the inactive type. Recorded as a known limitation in S-15. Changing it would relax a published validation rule for no correctness gain. | DELEGATED |
| PC-D3..PC-D9 | **Not decided (owner):** section 11 makes them decisions only after the owner accepts the corrected design, and section 12 keeps them PROPOSED as a whole; they are gate governance (owner review of X, worktree authorization), not ordinary technical decisions. The closure review (EV-R13-15) corrected an earlier draft of this row that had adopted them. This session's runs follow them anyway, as the stricter rules. | OPEN (owner) |
| D-E2 / PC-D4 | **Not decided (owner):** the owner withheld it in section 12 ("BR-033/BR-015 are not committed by this work"); the sequencing requires the owner to commit BR-033 first. Without it PC-VERIFY's identity rule fails on `pom.xml` by design. | OPEN (owner) |
| Acceptance | Engineering verification verdicts are recorded per task in `execution-plan.md` section 18.6. They are **not** the owner acceptance rows required by DEC-11 and G-RELEASE; those stay owner actions. | — |

## 22. Eighth session, 2026-10-20: decisions under the user's explicit delegation (appended)

Source: the user's handoff of 2026-10-20 ("make the best defensible decisions yourself, explain why, document them, and
proceed"), which delegates routine technical and business-rule choices to the engineering session and keeps commits,
non-disposable databases, destructive or release actions, worktree operations and named-operator checks out of that
delegation. Rows marked **DELEGATED** were decided by the engineering session under that authority on 2026-10-20; they
are not the owner's personal decisions or signatures, and the owner may overturn any of them. Nothing here passes a
gate, stages, commits, or touches a non-disposable database. Evidence: `evidence.md` EV-R14-*; plan: `execution-plan.md`
section 19.

### 22.1 Documentation gaps (`docs/traceability/traceability-matrices.md` section 5)

| ID | Decision | Rationale, alternatives rejected | Kind |
|---|---|---|---|
| DL-01 (DOC-GAP-11) | `RoleService.NEVER_ONBOARDABLE_PERMISSIONS` becomes one public list of the 18 seeded system-level permissions: `USER_*`, `ROLE_*`, `PERMISSION_*` create/update/delete/purge, `AUDIT_READ`, `SETTINGS_CREATE/UPDATE/DELETE`, `SYSTEM_SETTING_PURGE`, `SYSTEM_METRICS_READ`; `EmployeeService` uses the same constant. The five nonexistent names are removed (no code checks them; a runtime-created permission of that name grants nothing). Implemented with tests | The list's documented intent ("system-level permission") mapped onto the real catalogue; `USER_UPDATE` changes a user's roles, so leaving it grantable through onboarding defeated the list. Verified against a V32 seed dump: no seeded role changes behaviour. Rejected: keeping the old names (untestable drift); adding read-only `USER_READ`/`ROLE_READ`/`PERMISSION_READ`/`SETTINGS_READ` (MANAGEMENT holds them; would change seeded behaviour); adding `EMPLOYEE_SENSITIVE_READ` or the `*_VIEW_DELETED` reads (a business choice about HR data, not system administration; HR can pass on only what it holds), recorded as an owner proposal | DELEGATED |
| DL-02 (DOC-GAP-01) | Document-selection deleted list/purge check the seeded `DOCUMENT_SELECTION_VIEW_DELETED`/`DOCUMENT_SELECTION_PURGE`; system-settings deleted list/purge check `SYSTEM_SETTING_VIEW_DELETED`/`SYSTEM_SETTING_PURGE`. The two generated-document endpoints keep the unseeded `DOCUMENT_VIEW_DELETED`/`DOCUMENT_PURGE` and stay closed (fail-closed). A PostgreSQL test compares every authority the code checks with the seed | The seeded names exist for exactly these resources (seed description "Can permanently purge document selections" and the like) and are ADMINISTRATOR-only, so no non-admin role gains access; purge of both resources only removes already-deactivated rows (reviewed). Generated documents: no seeded equivalent; reusing `DOCUMENT_DELETE` would widen a destructive power; seeding a new permission needs a migration above V32, which the V32 pin forbids until P-01 | DELEGATED |
| DL-03 (DOC-GAP-12, new) | Seeded MANAGEMENT is `hr_assignable` and holds `AUDIT_READ`: interim unchanged (HR cannot assign it; administrators can). Proposal for the owner: a migration above V32 sets MANAGEMENT `hr_assignable=false` (recommended: keeps its audit view and matches "read-only dashboards and reports") or removes `AUDIT_READ` from it | Changing who may read the audit trail or who may hand out MANAGEMENT is a business policy, and either change needs a migration above V32 | DELEGATED interim; OPEN (owner) |
| DL-04 (DOC-GAP-09) | Bind `app.libreoffice.timeout-seconds=${LIBREOFFICE_TIMEOUT_SECONDS:120}` in the three properties files; startup refuses a value below 1 (`DocumentConversionService.validateTimeout`) | Both compose files set 120, the default, so deployed behaviour is unchanged and the variable becomes effective; the guard came from the Opus review (a value of 0 would kill every conversion). Rejected: deleting the variable from the compose files (touches deployment files, loses the setting) | DELEGATED |
| DL-05 (DOC-GAP-03) | Resolved by existing code: template creation already refuses DESIGNER and UPLOADED_PDF (BR-030(b)). Legacy rows: read-only operator check B3 | No code change needed | DELEGATED |
| DL-06 (DOC-GAP-02, -04) | No enum removal and no new transitions; read-only data check B2 | Removing values could break reading existing rows; transitions would invent a workflow | DELEGATED interim; OPEN (product) |
| DL-07 (DOC-GAP-05, -06) | Stay deferred / out of v1 (email history and retry with BR-023; expenses and payments) | Seeded permissions without endpoints grant nothing; removing tables or permissions needs a migration and a data check | DELEGATED |
| DL-08 (DOC-GAP-07) | Seed description of SALES not changed now; documents describe the real capability | Needs a migration above V32 (blocked) or a runtime edit of a non-disposable database (operator) | DELEGATED interim |
| DL-09 (DOC-GAP-08) | Open engineering backlog; not release-blocking for Spec 011 | Adds tests to features outside Spec 011; no defect found | DELEGATED |
| DL-10 | The Opus post-review NIT (a comment that the authority-literal suffix list of `PermissionCatalogueConsistencyPostgresTest` must grow with the catalogue) is deferred | Applying it after the final regression started would change the build inputs and void that run for a comment | DELEGATED |

### 22.2 Spec 011 items reserved earlier

| ID | Decision | Rationale | Kind |
|---|---|---|---|
| D-H | **Confirmed:** no contract change (section 21 row D-H) | Relaxing "1-50 distinct active types" brings no correctness gain; the client removes the inactive type | DELEGATED (final under this delegation) |
| DEC-08b | **Confirmed** as decided in section 21 (4 concurrent bulk requests per instance; 503 with `Retry-After: 5`; item `lock_timeout` 5000 ms below `statement_timeout` 15000 ms; flush before a queued result; confirm wait 5000 ms; no request deadline), with the DEC-08b-R revisit criteria | M-01/M-01b evidence; production numbers are unknown, so the revisit criteria are the control | DELEGATED (final under this delegation) |
| PC-D3..PC-D9 | **Adopted** as the PC-DRY / PC-VERIFY gate design (`execution-plan.md` sections 13, 13.10, 13.11 with O1-O5 and the O2 amendment). The owner touchpoints they contain stay owner actions: committing C-A (PC-D4), reviewing the exact file list including the frozen exclusion set X (PC-D5, O5), and authorizing each worktree operation (PC-D7) | They only make the gates stricter; every run since 2026-10-19 already follows them | DELEGATED |
| X freeze (PC-D5) | X = the 15 C-7 paths with their blob IDs (`X.blobs`), re-checked unchanged on 2026-10-20 (EV-R14-1) | — | DELEGATED; owner review at COMMIT-GATE |
| D-E2 / PC-D4 | **Option (a):** the three BR-033 `pom.xml` pins (Boot 4.1.1, lombok 1.18.48, `tomcat.version` 11.0.25) plus the BR-033 hunks of `BUG-REGISTRY.md` and `SECURITY-HANDOFF.md` are committed first as C-A, by the owner. BR-015 has no `src/` hunk, so C-B is not a build prerequisite. Required build inputs are never excluded to force manifest equality | PC-VERIFY's identity rule needs the committed `pom.xml` to equal the tested one; the alternative (excluding `pom.xml`) would test a build that is not released | DELEGATED (the commit itself is an owner action) |
| B-02 amendment | **Approved:** the amended groups of `execution-plan.md` 18.7b, plus new group **C-11** for this session's fixes (section 19.4 there) | Keeps B02-D1's per-feature split and adds the work done since | DELEGATED |
| Acceptance | **Delegated engineering acceptance** rows are recorded in `evidence.md` (eighth-session acceptance record) for every task whose evidence passed in the eighth-session final run. They are labelled as delegated; DEC-11 and the G-RELEASE checklist ask for explicit owner acceptance, so the owner ratifies them (one statement) before G-RELEASE can pass | Honest provenance: the engineering session cannot sign for the owner | DELEGATED; owner ratification required |

Still open after this section: OPDB-1 and the section B checks (named operator), owner ratification of the delegated
acceptance rows, DL-03, DOC-GAP-02/04 and the generated-document part of DOC-GAP-01 (product), the commits (C-A first),
the PC-VERIFY worktree authorization, and P-01 (V33 disposition, which also gates any migration above V32).

## 23. Ninth session, 2026-10-20: remaining decisions and acceptance policy under the user's explicit delegation (appended)

Source: the user's ninth-session handoff of 2026-10-20, which instructs: "Take the remaining decisions that were
previously listed as owner decisions wherever they can be responsibly delegated. Choose the safest defensible option,
document the evidence and rationale, implement and test in-scope changes, and continue without asking the user to
select routine technical or business options." Its section 4 authorizes amending the acceptance rules if that can be
done validly (quoted in 23.2). Rows marked **DELEGATED** were decided by the engineering session under that authority;
they are not the owner's personal decisions or signatures. Sections 1-22 are unchanged. Evidence: `evidence.md`
EV-R15-*; plan: `execution-plan.md` section 20. An independent Opus review of this section's first draft (EV-R15-3:
APPROVE WITH CHANGES) changed DL-15, DL-11, AP-1..AP-4 and the proposal files; the dispositions are in EV-R15-3.

### 23.1 Product and security decisions

| ID | Decision | Rationale and evidence | Alternatives rejected | Kind |
|---|---|---|---|---|
| DL-11 (DOC-GAP-12, final) | **MANAGEMENT is not HR-assignable.** This is already the enforced behaviour: `EmployeeService` refuses any role holding `AUDIT_READ` (pinned by `EmployeeServiceRoleGrantTest.hrCannotGrantARoleCarryingAuditReadLikeTheSeededManagementRole`); administrators assign MANAGEMENT through user management. **No migration is required for safety.** The stale seed flag is corrected by the non-classpath proposal `proposals/post-v32-seed-corrections.sql` (only while MANAGEMENT still holds `AUDIT_READ`; validated on disposable V32 databases, EV-R15-4), adopted only with the first migration batch above V32 (after P-01). **Interim cost:** every mutation of the MANAGEMENT role (`PUT` without `hrAssignable=false`, `PATCH`/`POST`/`DELETE` of its permissions) is refused with 400 until an administrator sends `hrAssignable=false` in a `PUT` or removes `AUDIT_READ` | Audit-trail access is oversight, which HR onboarding must not hand out (the purpose of the deny-list); MANAGEMENT's documented purpose ("read-only dashboards and reports") keeps its audit view | removing `AUDIT_READ` from MANAGEMENT (takes oversight access from management); exempting `AUDIT_READ` from the deny-list (weakens separation of duties); reporting an "effective" flag in `RoleResponse` (silent API contract change); moving the V32 pin or adding a V34 file now (forbidden; fails the build by design) | DELEGATED (final) |
| DL-12 (DOC-GAP-01, generated documents, final) | **The deleted list and purge of generated documents stay closed** (no role holds the checked names; DL-15 closes the rename route that could have given them to a role) and are documented as unsupported in v1. A concrete future change is prepared as the optional, separate file `proposals/post-v32-generated-document-purge.sql` (aborts if either name already exists; ADMINISTRATOR only) | No existing permission expresses the intent: every resource here has its own `*_VIEW_DELETED`/`*_PURGE`; `DOCUMENT_READ` is held by SALES, DOCUMENTATION and others and would expose deleted export documents; `DOCUMENT_DELETE` (DOCUMENTATION holds it) is a soft delete, while purge permanently removes an export document record | reusing `DOCUMENT_READ`/`DOCUMENT_DELETE`; inventing a permission now (needs a migration above V32) | DELEGATED (final) |
| DL-13 (DOC-GAP-02, final) | **Legitimate but unreachable states; missing behaviour that belongs to a later change. DEFERRED WITH RATIONALE.** The 19 extra shipment statuses and 6 extra document statuses stay in the enums; no transition reaches them | They are domain states with documented meanings, not typos; no DB check constraint restricts the columns, so removing an enum value could make an existing row unreadable (operator check B2 shows whether any exists) | removing the values (data risk, contract change); adding transitions (invents a workflow) | DELEGATED (final) |
| DL-14 (DOC-GAP-04, final) | **Missing behaviour for a later change. DEFERRED WITH RATIONALE.** Orders stay DRAFT; no status endpoint is added | `OrderService` already guards COMPLETED/CANCELLED immutability: the workflow is intended but unspecified; inventing transitions would create an unreviewed business contract | adding a status endpoint now | DELEGATED (final) |
| DL-15 (DOC-GAP-11 follow-up, security) | **A permission held by an active role cannot be renamed, and system-level names are immutable.** `PermissionService.update` refuses (400) a rename while `PermissionRepository.hasActiveRoles(id)` is true, and any rename from or to a name in `RoleService.NEVER_ONBOARDABLE_PERMISSIONS`; descriptions can still change. ADMINISTRATOR holds every seeded permission, so seeded names (the authorities the code checks) are fixed in practice. Tests: `PermissionServiceSystemNameTest` (7) | A rename re-points an authority for every holder without any grant check (`PermissionGrantGuard`, the hr_assignable list). Found in the ninth-session review of every role- and permission-assignment path; widened after the Opus review showed that renaming any held permission (for example to `DOCUMENT_PURGE`) is an ungated grant | guarding only the 18 names (first draft; incomplete, EV-R15-3 F1); making every permission name immutable (also blocks renaming unused custom permissions); a database trigger (needs a migration above V32) | DELEGATED |
| DL-16 (DOC-GAP-07, final) | Seed text corrected in `proposals/post-v32-seed-corrections.sql` (only if still the seeded text); until then the documents describe the real capability | as DL-08 | — | DELEGATED (final) |
| DL-17 (Mermaid) | The two flowcharts of `docs/architecture/architecture-and-decisions.md` used the reserved word `graph` as a node id and did not render; renamed to `msgraph`. All four diagrams now render with `@mermaid-js/mermaid-cli` 11.4.2 (EV-R15-5) | The eighth session had checked them by eye only | — | DELEGATED |
| DL-18 | The comment deferred by DL-10 is applied (the source changes anyway for DL-15, so the final regression is rerun) | — | — | DELEGATED |
| DL-19 (DL-15 residuals, post-fix review EV-R15-13) | **Accepted residuals, DEFERRED WITH RATIONALE:** (1) the held-role check and the rename in `PermissionService.update` are not atomic: a concurrent `addPermissions` that links the permission between the check and the commit could leave a role holding the new name; (2) a permission held only by inactive roles can still be renamed. Fix later with a row lock (`SELECT ... FOR UPDATE` on the permission in `update` and in the role add paths); any future restore of a role or permission must rerun the grant checks | (1) needs a holder of `PERMISSION_UPDATE` (ADMINISTRATOR only in the seed) racing a role edit, and the result is visible in operator check B4c; (2) no restore path exists. Fixing now changes the source after the final regression (EV-R15-8) and would need it rerun for a low risk | row locking now | DELEGATED |

### 23.2 Acceptance policy (handoff section 4)

**Finding.** The rule is `tasks.md` line 19 ("accepted (evidence row + owner acceptance)") and the G-RELEASE condition
("every required task above has an evidence row in `evidence.md` dated after the last source change, with owner
acceptance"). DEC-11 itself governs F-01..F-04 and G-FOUND, which the owner accepted personally (section 17). Neither
text requires the acceptance to be given in person or forbids delegation. The owner is the user. The user's written
delegations: eighth-session handoff section 5, "For owner acceptance rows, use the explicit delegated decision-making
authority to make engineering acceptance decisions where acceptance is legitimately delegable. Record the decision's
provenance honestly. Do not forge a required owner signature or claim that a formal gate has passed merely because you
wrote an acceptance row."; ninth-session handoff section 4, "If the acceptance rules can validly be amended under the
user's explicit delegation: Record the authority and rationale for the change. Preserve prior records and their
provenance. Make the distinction between engineering verification, delegated acceptance, and personal owner acceptance
explicit. Update the acceptance procedure and gate criteria only as justified. Do not backdate or fabricate signatures
or approvals."

**Self-acceptance safeguard.** The session accepting the work also did part of it. A delegated acceptance therefore
rests only on evidence that does not depend on the session's judgement of its own work: a full regression on the exact
build-input fingerprint of the accepted source with every report checked, and an independent Opus review of the
change. The owner can revoke any delegated acceptance by a statement; revocation reopens the task.

| ID | Decision | Kind |
|---|---|---|
| AP-1 | **The acceptance named by `tasks.md` line 19 and the G-RELEASE condition may be given by the owner in person or by the engineering session acting under the written delegations quoted above.** A delegated acceptance row is labelled "DELEGATED ACCEPTANCE - not the owner's signature", names the delegation, rests on the evidence of the safeguard above, and is void if the source changes after its run. | DELEGATED (amends the reading of those two texts; their wording is unchanged) |
| AP-2 | Records keep their provenance: personal owner acceptances (S-05, S-06, S-07, B-04, B-05, G-FOUND/F-01..F-04) stay personal; the eighth-session record stays as written (it asked for ratification and is superseded, not ratified); the ninth-session record (`evidence.md`, ninth-session acceptance record) is the delegated acceptance under AP-1. Nothing is backdated. **`tasks.md` checkboxes are not changed** (`tasks.md` line 13: a box is changed only by the owner); acceptance lives in `evidence.md`, as since the 2026-10-15 rebuild. | DELEGATED |
| AP-3 | **Not delegable; stays personal or external:** the explicit commit instruction (CLAUDE.md "commit only when explicitly asked"; COMMIT-GATE, O5 file-list review), the authorization of each worktree operation (PC-D7), OPDB-1 results (a named operator on non-disposable databases), any release or deployment, and any destructive or non-disposable database action. The handoff itself says the delegation "is not a substitute for the separate commit instruction or controlled worktree-operation approval". | DELEGATED (records the limit) |
| AP-4 | Every record distinguishes three things: engineering verification (a run passed), delegated acceptance (AP-1), personal owner acceptance. A gate condition that names "owner acceptance" is met by either of the last two; a condition that names an action (commit, worktree, operator result) is met only by that action. | DELEGATED |

Consequence: the task-acceptance condition of G-RELEASE can be met by the ninth-session delegated acceptance record
once the final run on the final source passes. G-RELEASE still does **not** pass: among others, OPDB-1 (section 20,
OWNER STATEMENT: "Before G-RELEASE, a named authorized operator performs read-only V31/V33 status checks") has no
evidence, and the gate's manifest is recorded only when the gate itself is run.

### 23.3 Commit plan

| ID | Decision | Kind |
|---|---|---|
| CP-1 | The exact commit groups, file lists and hunk assignments are frozen in `commit-plan/commit-groups.md` (this folder), with the build order C-A, C-0, C-1, C-2, C-3, C-4b, C-4, C-9, C-5, C-6, C-10, C-11, then C-8 (Spec 011 records) and C-12 (`docs/`); C-7 never in v1; C-B (BR-015 hunks) is the owner's own. C-9 (`spring.flyway.target=32`) comes after C-4: with migrations ending at V28, `target=32` would fail Flyway's missing-target check (this departs from 18.7b "before or with C-1"; V33 is in no v1 commit, so nothing depends on the earlier position). B02-D5(a) (`mvn -o -q -DskipTests test-compile` of every cumulative state, assembled from HEAD via `git archive` plus the planned content, C-A's `pom.xml` simulated) runs on exactly these lists and the final source (EV-R15-7). Any change to the lists or the source before the commit reruns it | DELEGATED |

## 24. Tenth session (2026-10-20)

| ID | Decision | Rationale | Alternative | Kind |
|---|---|---|---|---|
| DL-19-A (DL-19 reassessment, EV-R16-2) | **DL-19 stays an accepted residual, DEFERRED WITH RATIONALE; not fixed.** The rationale is narrower than recorded: (a) the system-level-name refusal in `PermissionService.update` is a pure name check with no read of role state, so no race can rename to or from a `NEVER_ONBOARDABLE_PERMISSIONS` name, and `RoleService.assertHrAssignableConsistency` is name-based on the same set, so the race cannot break the hr_assignable invariant; (b) `addPermissions` runs `PermissionGrantGuard.assertCallerHolds` on the old name, and `JwtAuthenticationFilter` reloads the principal by user id per request, whose authorities come only from active roles and active permissions (`AppUserPrincipal`); the adder passing the guard therefore implies that an active role held P in committed state, which already makes `hasActiveRoles` true for the rename. The window needs a third concurrent commit that removes P from (or deactivates) the last active role holding it between the adder's authentication and the rename's check, together with `PERMISSION_UPDATE` (ADMINISTRATOR only in the seed) and `ROLE_UPDATE`. The outcome is a role holding a renamed, unique, non-system name; operator check B4c shows it | A row lock changes a build input after EV-R15-8 and requires the full regression and an independent review again, for a residual that needs three concurrent administrator-level writes and cannot reach a system-level authority | row lock now (`PESSIMISTIC_WRITE` on the permission in `update` and in the role add paths, following `RoleRepository`'s existing lock) | DELEGATED (engineering assessment; owner may override) |

## 25. Eleventh session (2026-10-20): recovery of unrecorded tenth-session work; delegated decisions (appended)

Source: the user's eleventh-session instruction of 2026-10-20 ("Resume ... from the exact point where the previous
Claude Code session stopped"; "Review DL-19 ... If a fix is justified and authorized, implement and test it; otherwise
document a defensible residual disposition"; "If new evidence justifies changing a decision, record the rationale,
provenance, impact, and required approval instead of silently replacing the earlier disposition"). Rows marked
DELEGATED are engineering decisions under that instruction and the delegations quoted in 23.2; they are not the
owner's personal decisions. Sections 1-24 are unchanged; DL-19-A stays as written and is superseded by DL-19-B.
Evidence: `evidence.md` EV-R17-*.

**Provenance finding (EV-R17-1).** After writing decisions 24 and EV-R16-1/2 (13:04), the tenth session changed 13
build inputs between 13:24 and 13:36, three files under `docs/` (13:44-13:45) and `commit-plan/commit-groups.md`
(13:39), and ran B02-D5(a) (scratch log 13:44-13:54, exit 0). It recorded none of this in `decisions.md`,
`evidence.md` or `execution-plan.md`, and ran no full regression afterwards. The changes carry the labels DL-19 (fix),
DL-20 and DL-21 in source comments and in `docs/`. This section records them; nothing in sections 1-24 is reworded.

| ID | Decision | Rationale and evidence | Alternatives rejected | Kind |
|---|---|---|---|---|
| DL-19-B (supersedes the disposition of DL-19-A; DL-19 item 1) | **DL-19 item 1 is FIXED, not a residual.** `PermissionService.update` locks the permission row (`PermissionRepository.lockForRename`, `SELECT ... FOR UPDATE`) before its held-by-an-active-role check; `RoleService.validateAndGetPermissions` share-locks the requested permission rows in id order (`lockForGrant`, `FOR SHARE`) before reading their names, on every path that writes `role_permissions` (create, update, patch, add). Under READ COMMITTED the statement after a lock wait reads the committed state, so a rename either sees the new link (refused, 400) or the grant reads the new name (its `PermissionGrantGuard` check then applies to it). Tests: `PermissionServiceSystemNameTest` (+2: lock before check; no lock without a rename), `RoleServicePermissionGrantTest` (+1: every grant path locks before reading), new `PermissionRenameGrantLockPostgresTest` (2; both directions on PostgreSQL; fails with either lock removed, EV-R17-4) | DL-19-A's reason not to fix was that a lock "changes a build input after EV-R15-8 and requires the full regression and an independent review again". The tenth session changed build inputs anyway (DL-20, DL-21), so the regression and a review were owed regardless; the fix removes the only check-then-act window in the rename guard at no further verification cost. Independent review EV-R17-3 found no defect in it (no lock-order inversion: the rename takes no role lock; grant share-locks are mutually compatible and ordered) | keeping DL-19-A's residual (its cost argument no longer holds); a database trigger (needs a migration above V32) | DELEGATED (owner may override) |
| DL-19-C (DL-19 item 2) | **Stays an accepted residual:** a permission held only by inactive roles can still be renamed. Unchanged reasoning (DL-19): no restore path for roles or permissions exists; any future restore must rerun the grant checks | — | — | DELEGATED |
| DL-20 | **A role name is never an authority.** `AppUserPrincipal` no longer adds `ROLE_<role name>`; a user's authorities are exactly the permission names of their active roles. A role named `UPDATE` or `PURGE` previously gave its members the `ROLE_UPDATE`/`ROLE_PURGE` permission authorities (checked by `RoleController` with `hasAuthority`) without any grant check. Roles are still returned at login for display. Test: `AppUserPrincipalTest` (+1; three assertions no longer expect `ROLE_*` entries) | Confirmed by the independent review (EV-R17-3) and a repository search (EV-R17-2): no `hasRole`/`hasAnyRole`/`@Secured`/`@RolesAllowed`/role hierarchy/`GrantedAuthorityDefaults` in `src/main`; every `"ROLE_..."` literal is a permission name; the JWT carries no authorities (the filter reloads the principal per request) | validating role names against permission names (keeps the prefix collision as an implicit grant channel) | DELEGATED |
| DL-21 | **The bulk endpoints re-check read access on the tables actually resolved for the snapshot.** `ShipmentBulkGenerationService.resolveShipmentTables` calls `DocumentDataAccess.requireTablesReadable` on the resolved table list (bulk generation and retry-all), before any item and before the request audit. The controller's strict check (403 with authority names, `ShipmentGenerationAccess`) is unchanged for the normal path; the re-check only fires when a contributed table was added between that check and the resolution (a concurrent shipment update, or the active `companies` profile appearing) and answers the generic 403 without details; nothing is created, requeued or audited. **Behaviour change (retry-all, race only):** the whole request is refused instead of the unreadable table entering a snapshot. Tests: `ShipmentBulkGenerationServiceTest` (+3) | Without it, a concurrently added contributed table the caller cannot read would be copied into a document snapshot (the strict-access rule of AC6). The checked list is exactly the list passed to the create/retry commands, so no window remains (EV-R17-3) | per-item `DATA_NOT_READABLE` (the table list is shared by every item, so every item would fail alike); a 403 with details (a second detail path in the service) | DELEGATED (owner may override the race-time status) |
| DL-22 (new residual, review EV-R17-3 nit) | **Accepted residual, DEFERRED WITH RATIONALE:** `PermissionService.delete` (soft delete with the `hasActiveRoles` reference guard) has the same check-then-act shape: a concurrent grant that already passed `isActive()` can commit with the delete, leaving an active role linked to an inactive permission | It grants nothing: `AppUserPrincipal.from` ignores inactive permissions, and no restore path exists (as DL-19-C). The fix (taking `lockForRename` in `delete`) would be a further build-input change for no reachable effect | lock in `delete` now | DELEGATED |
| DL-23 | Test hygiene of `PermissionRenameGrantLockPostgresTest` (review EV-R17-3 minors 1-2): worker threads come from a per-test executor drained in `@AfterEach`, each worker clears its security context in `finally`, the held transaction is always released in `finally`, and the lock-wait poll counts only backends blocked by another backend on a `permissions` statement | A failed assertion could leave a held transaction or a stale authentication on a shared common-pool thread and make the next test pass or fail for the wrong reason | — | DELEGATED |
| TC-11 | The tenth session's two additive tests are kept: `ShipmentBulkAuthorizationIT` "creating a shipment never generates a document even with a ready shipment default" (AC12, mandatory requirement 2) and `ShipmentBulkRetryAtomicityPostgresTest` "a failed document is retried after its numbering was deactivated and its template unpublished" (AC5 second clause, on PostgreSQL). They pin existing behaviour; no production change | Reviewed EV-R17-3 (no flakiness found) | — | DELEGATED |

Consequences: (1) the ninth-session delegated acceptance record is void for the changed source (AP-1: "void if the
source changes after its run"); a new record is written only if the full regression passes on the final source
(`evidence.md`, eleventh-session record). (2) B02-D5(a) is rerun on the current lists. (3) No gate changes meaning,
and none passes by this section. (4) The owner may revoke DL-19-B, DL-20, DL-21 or the race-time 403 of DL-21; DL-20
is the one with an externally visible effect if a client outside this repository relied on `ROLE_*` authorities (none
exists in this repository).

## 26. Twelfth session (2026-10-20): DL-20 compatibility, mandatory-requirement traceability (appended)

Source: the user's twelfth-session instruction of 2026-10-20 ("Investigate compatibility concerns proactively. For DL-20,
inspect the repository for affected authorization contracts, clients, tests, and documented behavior ... Make the
best-supported technical recommendation within your delegation and implement any justified, authorized correction. Do
not invent evidence about external clients you cannot inspect"; "Maintain complete traceability from every requirement
and acceptance criterion to implementation, tests, evidence"). Rows marked DELEGATED are engineering decisions under that
instruction and the delegations quoted in 23.2; they are not the owner's personal decisions. Sections 1-25 are
unchanged. Evidence: `evidence.md` EV-R18-*.

| ID | Decision | Rationale and evidence | Alternatives rejected | Kind |
|---|---|---|---|---|
| DL-20-A (extends DL-20; DL-20 itself unchanged) | **DL-20 is kept. Its only externally visible effect is bounded and is measured on live data by the new read-only operator check B7** (`operator-handoff-db-status.md`, part of OPDB-1). Repository facts (EV-R18-2, confirmed by review EV-R18-4): the login/refresh response carries `roles` and `permissions` but never authorities, so its contract is unchanged; the access token carries no authority claim and the principal is reloaded uncached on every request (no stale-principal transition, no Redis-held principal); the only `ROLE_*` authorities checked are `ROLE_READ/CREATE/UPDATE/DELETE/PURGE/VIEW_DELETED` (`RoleController`), and `PermissionGrantGuard` compares caller authorities with any permission name. No client other than this backend exists in the workspace; external clients were not inspected and nothing is claimed about them. The users affected are exactly the members (active, enabled, not locked) of an active role named like one of those six or like `X` where a permission `ROLE_X` exists, who do not also hold the permission through a grant; no seeded role is named so (B7 returns no rows on a fresh V1-V32 chain, EV-R18-3) | Restoring the prefix reopens an ungated grant channel (DL-20). A B7 result with `users_losing_it` > 0 is an owner decision before release (grant the permission explicitly, or accept); it does not reopen DL-20 by itself. B7's pre-DL-20 model is HEAD `cc32464` (active roles only); an older deployed build is not covered | restore `ROLE_<name>` (ungated grant); validate role names against permission names at create time (needs a data check of existing roles anyway, and keeps the collision channel for renamed permissions) | DELEGATED (owner may revoke DL-20) |
| TC-12 | **One real-database test for mandatory requirement 5.** The review (EV-R18-4) found that the item options `format`, `wantsPdf`, `signatureId` and item `runtimeValues` were proven only with mocks (every PostgreSQL/IT test sends them null). `ShipmentBulkGenerationIT.theItemOptionsAndTheShipmentCustomValuesReachTheStoredDocumentAndTheQueuedMessage` publishes EXCEL and WORD for the type with no default template (so an item without a format is refused), sets shipment custom values and sends all four options over HTTP, requesting WORD; it asserts the document's template version is the WORD one, the stored runtime values (shipment values overlaid, item wins), the outbox payload (`format`, `wantsPdf`, `signatureId`) and that the custom values stay out of the snapshot (AUD-02 on a real database). Mutants (EV-R18-5, EV-R18-13): `wantsPdf` dropped from the queued message, the precedence reversed and the requested format ignored each fail it. Test-only; no production change | Closes the only mandatory-requirement gap found; the full regression is owed anyway once any build input changes | record MR-5 as "unit level only" (weaker evidence for a mandatory requirement, at the cost of one test) | DELEGATED |
| REC-12 | Records: `spec.md` gets a superseding status line and its title suffix "PLANNED — not started" is **replaced** by "IMPLEMENTED, UNCOMMITTED — not released" (the old wording is quoted in the new status line); the body text "Nothing here is implemented" stays as history for its date; the mandatory requirements 1-8 get their own trace (`execution-plan.md` 22.2); the handoff SQL (blocks A, B1-B7) stays validated by a scratch test on disposable databases, as in EV-R15-4, not by a repository test, because a test reading `specs/` would make a Spec 011 record a build input | — | repository test for the handoff SQL | DELEGATED |

Consequences: (1) the build-input fingerprint changed (one test file, twice: EV-R18-6 on `717b3a56...`, final EV-R18-14 on `744da248...`), so every EV-R17 run and the eleventh-session
delegated acceptance record are void for this source (AP-1); a new record is written only if the full regression passes
on the final source. (2) B02-D5(a) is rerun; the commit lists do not change (the test is a whole file of C-6). (3) No
gate changes meaning and none passes by this section. (4) The owner may revoke DL-20, DL-20-A or TC-12.

## 27. Thirteenth session (2026-10-20): disposable Docker run and endpoint tests (appended)

Source: the user's thirteenth-session instruction ("Finish Almanara EDMS Spec 011 end to end ... After the Spec 011
closure gates are satisfied, prepare and execute an authorized Docker-based application run and comprehensive Postman
endpoint testing") and the user's answers of 2026-10-20 to three questions (verbatim option labels). Sections 1-26 are
unchanged. Evidence: `evidence.md` EV-R19-*.

| ID | Decision | Rationale and evidence | Kind |
|---|---|---|---|
| E2E-D1 | **"Run now, disposable (Recommended)"**: the Docker run and endpoint tests ran before the gates, on the working tree (fingerprint `744da248...1755`), in a disposable stack; the results are labelled working-tree evidence, not commit evidence | the gates wait on the operator and the owner; the run touches no gate input | USER |
| E2E-D2 | **"Yes, e2e project only (Recommended)"**: `docker compose -p edms-e2e down -v` may remove only that project's containers, network and volumes | EV-R19-11 | USER |
| E2E-D3 | **"newman, local to scratchpad (Recommended)"**: newman 6.2.1 installed with `npm install --prefix <scratchpad>`; no global install, no repository change | EV-R19-5 | USER |
| E2E-D4 | The repository compose files are **not** used for the test and **not** changed: a separate `e2e/e2e-compose.yml` (project `edms-e2e`) is kept as a record | EV-R19-2: the repository files reuse the dev container names and the dev volume | DELEGATED |
| E2E-D5 | Test expectations come from the contract (handler source, exception mapping, documented behaviour), never from the observed response; a request that contradicts the contract stays failing and is recorded as a finding; an expectation is changed only when the source shows the observed answer is designed (each such case cites the class: O1..O5 in EV-R19-13; O1 is current behaviour without a documented contract) | keeps the run from turning a defect into a pass | DELEGATED |
| E2E-D6 | **E2E-F1..F12 are not fixed in this session.** They exist at HEAD or in code Spec 011 did not change, they are outside the Spec 011 scope and its minimal-change rule, F2 needs `pom.xml` (the owner's protected file, C-A), and any fix changes a build input (voids EV-R18-14..21 and needs the full regression, PC-DRY rehearsal, B02-D5(a) and this Docker run again). **Owner decision requested** (`execution-plan.md` 23.5) | EV-R19-10 | OPEN (owner) |

Consequences: (1) no build input changed (fingerprint `744da248...1755` before and after); EV-R18-14..21 and the
twelfth-session delegated acceptance record stay valid. (2) No gate changes meaning and none passes by this section.
(3) `e2e/` is a new Spec 011 record folder (26 files); its 16 committable paths are added to the C-8 list in
`commit-plan/commit-groups.md` (records only; B02-D5(a) covers `src/` only and is unaffected); the 10 Python tools are
ignored by `.gitignore` (E2E-D8). (4) After the independent review (EV-R19-12) the collection was corrected and the
recorded run repeated on a fresh stack (EV-R19-13, EV-R19-14); EV-R19-14 is the current run.

| ID | Decision | Rationale and evidence | Kind |
|---|---|---|---|
| E2E-D7 | Review corrections applied without changing any build input: ranged expectations pinned to the status the source fixes, empty-body cases must be bean validation (`VALIDATION_ERROR`), endpoint IDs resolved from the inventory, script errors counted, the F1 variants recorded in the collection; the run repeated on a fresh stack | EV-R19-12..14 | DELEGATED |
| E2E-D8 | `.gitignore` is **not** changed. The 10 `e2e/tools/*.py` files stay on disk, ignored; C-8 lists the 16 committable `e2e/` files. **Owner choice:** commit the tools with `git add -f`, or keep them local. Without them only a manual run works (`newman run edms-e2e.postman_collection.json -e edms-e2e.postman_environment.template.json --working-dir e2e --env-var pw_admin=... --env-var pw_none=... --env-var pw_read=... --env-var pw_user=...`); `tools/run.sh`, regeneration, the concurrency checks and the reports need them | EV-R19-16 | OPEN (owner) |

## 28. Fourteenth and fifteenth sessions (2026-10-20/21): E2E-F1..F13 fixed, C-A committed (appended)

Source: the user's fourteenth-session instruction of 2026-10-20 ("I choose option A from the previous report: fix
F1-F12 before release, in a separate, clearly identified commit group"; commit authorization for the approved groups in
plan order; O1 and the E2E tools delegated) and the fifteenth-session instruction of 2026-10-21 (resume, finish the
review changes, investigate F13). The fourteenth session ended before writing this section; its rows (E2E-D9..D12) are
reconstructed in the fifteenth session from that session's transcript and the working tree, and say so. Sections 1-27
are unchanged; E2E-D6 is superseded by E2E-D9. Evidence: `evidence.md` EV-R20-*.

| ID | Decision | Rationale and evidence | Kind |
|---|---|---|---|
| E2E-D9 | **Option A** (23.5 item 3): F1-F12 are fixed before release in the separate group **C-13**, built after C-12 (shared `EmployeeService`). Each defect got a test that failed on a byte-exact pre-fix copy and passes on the fix (reconstructed) | user, 2026-10-20 | USER |
| E2E-D10 | **C-A committed** under the user's commit authorization: `5f54fabb69579d6892065563db7accab6618e9c7` (author: the repository's configured identity; staged by hunk; HEAD+C-A compiled from the index first; reconstructed) | `git show --stat 5f54fab` | USER |
| E2E-D11 | **F2:** the monitoring contract (FR-OPS-01, NFR-OBS-01, admin guide) names `/actuator/prometheus`, so the capability is added (`micrometer-registry-prometheus`, version from the Boot BOM; in C-13 because it is the only `pom.xml` diff left after C-A) instead of correcting the documentation. Access stays `SYSTEM_METRICS_READ` with a bearer JWT; whether a JWT-holding scraper is acceptable is an owner item (review R20, section 4) (reconstructed) | user: "Do not conceal a missing production capability" | DELEGATED |
| E2E-D12 | **O1:** an invalid, used, expired or disabled-account reset-password token answers **400** with one message (no account oracle; nothing written); not 409 (reconstructed) | contract: invalid input, not a resource conflict | DELEGATED |
| R20-1 | Review finding: error bodies are always written as JSON (`GlobalExceptionHandler.error`): a preset content type skips `Accept` negotiation. Before, a 4xx for a client accepting only XML became an empty 500 through the container error page (mutant run: observed 500). The 406 now carries the JSON body too | EV-R20-4, EV-R20-6 | DELEGATED |
| R20-2 | `R2FileStorageService.fileExists` is false only for `NoSuchKey` or a 404 status (a HEAD has no body); any other storage error propagates as a server error (500, generic body), so publish no longer answers 409 "upload it again" during an outage or with wrong credentials. 503 was not introduced (no handler maps a storage-unavailable type; a new mapping is outside the minimal change) | EV-R20-3 | DELEGATED |
| R20-3 | `resetPolicy` omitted on a numbering PUT keeps the stored policy (same class as F5); `NEVER` stays the default of a new configuration only. After review R21 finding 1, a blank or whitespace value counts as omitted too (a MapStruct condition plus IGNORE): rejecting it with 400 could break clients that send `""`, and on create a blank already means "not provided". A non-blank unknown value is still a 400 | mutant EV-R20-5; red run EV-R20-7 | DELEGATED |
| R20-4 | The F5 guard seeds non-default values (last enum constant, flipped booleans), asserts each field is unchanged, covers primitives and required associations, ignores constraints limited to a validation group, and fails on a NOT NULL type it cannot seed. Still not covered (recorded, not changed): columns NOT NULL only in the database, components named unlike their field | EV-R20-5 | DELEGATED |
| R20-5 | Accepted, not changed: `activeShipment` (upload, filtered list, generic list) loads the shipment entity graph. No correctness defect; one bounded extra load per request; changing it would make C-13 depend on C-2's `findPlainById`. The new F13 paths use the file's lazy shipment reference and add no graph load | review R20 | DELEGATED |
| E2E-D13 | **F13 fixed** (new finding of review R20): routes under `/shipments/{shipmentId}/government-files` ignored `shipmentId`, so `/shipments/A/government-files/{B's file}` read, renamed, deleted or purged B's file and the list showed every shipment's files; a soft-deleted file's download was a 500. Not a privilege escalation (the `SHIPMENT_*` permissions are global and there is no per-shipment access model), but a data-isolation and integrity defect: a stale or wrong shipment context acts on another shipment's record. Contract chosen: a file is reached only through its own active shipment; another shipment's file is the same 404 as an unknown id (no existence oracle); the deleted list and purge need only the file to belong to the shipment (the deleted list is 404 for a nonexistent shipment); a deleted file's download is 404. `GovernmentFileController` keeps every path, method name and permission but no longer extends `AbstractCrudController`, whose `/{id}` handlers cannot take the shipment (an overload would leave the base `denyAll()` mappings registered: ambiguous mapping). Added to C-13 | EV-R20-4, EV-R20-6 | DELEGATED |
| R21 | Review R21 of the final F1-F13 state (EV-R20-8): APPROVE WITH CHANGES, no blocker. Finding 1 (blank `resetPolicy`) fixed (R20-3). Finding 3 (graph load in `activeShipment`) is R20-5. Finding 4 (`handleResponseStatus` drops `ResponseStatusException.getHeaders()`) is HEAD code, recorded under E2E-D14. The deleted-list/purge asymmetry of E2E-D13 is intended (an administrator purges files of a deleted shipment) | EV-R20-8 | DELEGATED |
| E2E-D15 | **E2E tools committed** (supersedes the open owner choice of E2E-D8, now delegated by the user: "If they are necessary to reproduce and regenerate the evidence, include the exact reviewed files"): `tools/run.sh` and the regeneration, concurrency and report steps need all 10 `e2e/tools/*.py` files, so they join C-8, each staged by an explicit `git add -f <path>`. Reviewed: only fixture literals (deliberately wrong passwords, `.invalid` addresses); real passwords come from `newman --env-var` at run time; no generated output. `.gitignore` unchanged | EV-R20-9 | DELEGATED |
| E2E-D14 | Recorded, not changed (pre-existing, outside the minimal change): `handleResponseStatus` does not copy the exception's headers; government-file upload and delete write to and delete from storage inside the database transaction (a rollback after the storage call leaves an orphan object or a row without an object); `PasswordResetService.resetPassword` uses `Instant.now()` instead of a `Clock`; `DocumentEngineService` keeps a dead "signature missing" branch; `supplierCode` is ignore-null rather than `ignore = true` (owner choice); `userStatus` is settable by PUT on 17 of the 19 fixed mappers (`NumberingConfigurationMapper` and `EmployeeMapper` ignore it) but ignored on Bank, Customer, Country and others (owner choice; review R22 finding 5) | review R20 | OPEN (owner) |

Consequences: (1) the build-input fingerprint changed (fourteenth session, then again in the fifteenth); every EV-R18
and EV-R19 run is void for the new source (AP-1), and the F-group runs of the fourteenth session (`run20`) are void for
the final source. (2) C-13 gains `GovernmentFileController.java` and `ShipmentChildWriteCacheEvictionTest.java`
(`commit-plan/commit-groups.md`). (3) No gate changes meaning and none passes by this section.

## 29. Development database work (2026-10-21): owner authorization, V32 applied, V33 stopped (appended)

Source: the owner's 2026-10-21 instruction ("authorized you to work actively on the real local Docker development
database ... including running database migrations and continuing the V33 work"; "If the existing V33 migration and
prerequisites pass review, apply ..."; "If unexpected state or potentially destructive effects are found, stop and
report"). Sections 1-28 unchanged. Evidence: `evidence.md` EV-DEV-*.

| ID | Decision | Rationale and evidence | Kind |
|---|---|---|---|
| DEV-D1 | OPDB-1 for DEV was run by the engineering session under the owner's explicit dev authorization (EV-DEV-2) and is recorded as the DEV row of OPDB-1, labelled with that provenance. Production and any staging/UAT stay with the named operator | the instruction: "Run the OPDB-1 read-only inspection on this development database first" | USER |
| DEV-D2 | The dev database was found at **V25** and was migrated to **V32**, the approved, pinned v1 chain (`spring.flyway.target=32` unchanged, no configuration change), after duplicate pre-checks and a verified backup; data unchanged; the dev app starts and validates the schema | V26-V32 are additive and are exactly what a normal dev start applies; EV-DEV-3..6 | DELEGATED |
| DEV-D3 | **V33 is not applied and `spring.flyway.target` is not changed.** The review condition of the instruction is not met: V33 is technically additive but contradicts DEC-01 (no durable ledger in v1), DEC-10 (parked) and the closures of DEC-04/DEC-06, and no v1 code uses it; applying it would create a dev state that only DDL can undo. **Owner decision requested:** (a) keep V33 parked as decided (recommended; nothing in v1 needs it), or (b) reopen DEC-01 for a durable ledger (DR): a product decision that also needs DEC-04 (unknown type versus NOT NULL snapshots), DEC-06 (retention and purge), wiring and testing of the parked ledger classes, P-01, and a new review before any target change | EV-DEV-7 | OPEN (owner) |

## 30. Seventeenth session (2026-10-21): environment inventory, V33 confirmation, OPDB-1 scope (appended)

Source: the owner's seventeenth-session handoff of 2026-10-21 ("There is NO staging environment. There is NO UAT
environment. There is NO production server or production database. The only existing database environment is the local
Docker development database: `almanara_edms_dev`"; "V33 remains parked and Spec 011 must continue without applying
V33"). Sections 1-29 unchanged. Evidence: `evidence.md` EV-R21-*.

| ID | Decision | Rationale and evidence | Kind |
|---|---|---|---|
| ENV-D1 | **Environment inventory (owner statement, not an inspection):** PROD = no; STAGING/UAT = none exists; DEV = yes (`almanara_edms_dev`). Recorded in the form of `opdb1/RUN-SHEET.md` section 1 ("An environment that does not exist is recorded as 'none exists' by the operator; it needs no run"). The owner is the operator (`release-readiness.md`). No database other than DEV was inspected, and none is claimed to have been | owner, 2026-10-21; EV-R21-2 | USER |
| ENV-D2 | **OPDB-1 scope = {DEV}.** RUN-SHEET section 5: "OPDB-1 passes only when every in-scope database has a returned file"; DEV has two (EV-DEV-2 before, EV-DEV-5 after V32), reconciled CLEAR with B2 read (all statuses reachable, SRS 6.2/6.3), no OWNER item. This is the written rule applied to the inventory, not a waiver. It does not cover any database created later: a production, staging or UAT database that a v1 build will start against must have its own OPDB-1 run before that first start (`release-readiness.md` section 4, future prerequisite) | RUN-SHEET sections 1 and 5; EV-R21-3 | DELEGATED |
| DEV-D3a | DEV-D3 answered: **(a) V33 stays parked**; `spring.flyway.target=32` unchanged; DEC-01 and DEC-10 stand. DEV-D3 is closed | owner, 2026-10-21 | USER |
| ENV-D3 | `execution-plan.md` section 10's last line (COMMIT-GATE approved; PC-VERIFY passed) is the end state of the release, carried by those two gates; G-RELEASE before PC-DRY is the eight criteria of `release-readiness.md` section 2, as the gate order there requires | `release-readiness.md` section 2 | DELEGATED |
| ENV-D4 | Production readiness cannot be verified while no production infrastructure exists. The rows of `release-readiness.md` section 4 stay UNVERIFIED and are classified there (local, mandatory, future external prerequisite, optional hardening); none is passed by this section | owner inventory | DELEGATED |
| CP-1a | **CP-1 amended (owner approval, 2026-10-21, Option C):** C-8 loses the eight `archive/2026-10-15-pre-rebuild/` paths, which join the never-commit list of `commit-plan/commit-groups.md` under execution-plan section 11; no `src/` or `pom.xml` entry changes; B02-D5(a) is not required, because the amendment changes only plan and record membership and none of its inputs (`src/` and `pom.xml` entries). CP-1's original record is unchanged | owner, 2026-10-21; EV-R21-6 | USER |

## 31. Baseline closure (2026-10-25): Ledger out of scope, C-7 parked under specs, Flyway target pin removed (appended)

Source: owner instructions and decisions in the engineering session of 2026-10-25, quoted per row. Sections 1-30 are
unchanged; where a row below departs from an earlier decision it says so, and the earlier text stays as written.
Evidence: `evidence.md` EV-BC-1..EV-BC-14. Status: the Step C change described in BC-D3 is in the working tree and
**uncommitted** as of 2026-10-25.

| ID | Decision | Rationale and evidence | Kind |
|---|---|---|---|
| BC-D1 | **The Ledger (C-7) is out of scope for the current system version.** Its 15 parked files were moved unchanged from `src/` to `specs/012-bulk-generation-ledger/parked-c7/` (relative paths kept; `SHA256SUMS.txt` added) and **stay there: they are not deleted or relocated again.** The Ledger is not implemented. **This is an explicit departure from DEC-10's wording "not deleted or moved":** the files were moved, not deleted. DEC-10 stays as written. DEC-01 (no durable ledger in v1) is unchanged | Owner, 2026-10-25: "Move the 15 identified untracked C-7/V33 files into `specs/012-bulk-generation-ledger/parked-c7/`, preserving their relative paths and exact contents"; "Ledger is out of scope for the current system version…"; "Keep the existing 15 parked C-7/Ledger files and their checksum manifest under `specs/012-bulk-generation-ledger/parked-c7/`. Do not delete or relocate them." EV-BC-2 | USER |
| BC-D2 | **O-02 remains open.** BC-D1 relocated the parked files; it did not remove them. O-02 (retirement; "a separate, approved removal task", `tasks.md`) is not carried out | Owner, 2026-10-25 | USER |
| BC-D3 | **`spring.flyway.target=32` and its comment are removed from `application.properties` by owner decision; this supersedes D-A item (3). Uncommitted as of 2026-10-25.** Flyway discovers migrations at `classpath:db/migration`; when Flyway is enabled and application startup reaches the migration step, pending migrations on the runtime classpath may be applied to the connected database without a target (today the chain is V1-V32). With `validate-on-migrate=true` and `ignore-migration-patterns=*:future` (FlywayValidationPolicyConfigTest), a validation error that is not ignored, or a failed migration, is expected to make startup fail; applied migrations newer than any discovered migration ("future") are ignored by validation rather than reported (INFERENCE from Flyway's and Spring Boot's documented behaviour). `FlywayTargetGuardTest` asserts that no properties file or profile sets a target and that every migration file is a plain `V<version>__<name>.sql`; `FlywayTargetPostgresTest` asserts no target and applied versions 1..32. **P-01 is not formally closed by this row.** Observed: EV-BC-1, EV-BC-2/3, EV-BC-5..9; residuals EV-BC-10..12 | Owner, 2026-10-25: "Remove `spring.flyway.target=32` and its associated comment from `application.properties`"; "Remove `spring.flyway.target=32` from the approved baseline configuration… Describe this as uncommitted until verified otherwise." | USER |
| BC-D4 | **V33 stays outside the active migration classpath** (`classpath:db/migration`) and is not restored to `src/main/resources/db/migration`. **V33 is not applied, and no database migration is run under this decision.** When Ledger work begins later, its design is reviewed and its migrations are recreated or revised under a separately approved scope | Owner, 2026-10-25: "Keep V33 outside the active Flyway migration classpath. Do not restore it under `src/main/resources/db/migration`"; "Do not apply V33 or run any database migrations. When Ledger implementation begins later, review the design and recreate or revise migrations under a separately approved scope." | USER |
| BC-D5 | **Consequence, not a release approval:** without a target, when Flyway is enabled and startup reaches the migration step, any pending migration discovered at `classpath:db/migration` may be applied to the connected database, so **starting the application against a non-disposable database can be a database-changing action**. Files under `specs/`, including `parked-c7/`, are not at that location. Removing the pin does not make the system deploy-ready; no deployment target exists (ENV-D1; ENV-D4 unchanged) | follows from BC-D3 and BC-D4 | RECORD |
| BC-D6 | **D-A open items, status only.** (b) DEV `almanara_edms_dev`: no V33 row and no `bulk_generation_*` table at the read-only check of 2026-10-25 (EV-BC-1; valid for that check only). No other database exists (ENV-D1, owner statement of 2026-10-21; not re-checked). (c) The four `execution-plan.md` 14.3 consequences are not re-decided; item (1) concerned `FlywayTargetAlreadyAtV33ParkedPostgresTest`, now parked with C-7 | EV-BC-1; ENV-D1 | RECORD |
| BC-D7 | **Proposed baseline scope** (not staged or committed): Step C (the target removal and the two test updates), the records of this section, the developer handoff, the deferred plans of Specs 012, 013 and 014, and `parked-c7/`. **Excluded:** C-0 (`OutboxFastPathAsyncTest`; deferred; roadmap 0.2 and `execution-plan.md` §24.9 stay open), D1 (`GlobalExceptionHandler` and 20 tests), the Monitoring implementation (Spec 013), and the never-commit paths. No Ledger, Monitoring or Notification Center implementation. The 11 full-stack integration test classes are **UNVERIFIED / NOT RUN** (EV-BC-10) | Owner, 2026-10-25 scope decisions ("Include the deferred planning documents for Specs 012, 013, and 014…"; "Include `specs/012-bulk-generation-ledger/parked-c7/` and its `SHA256SUMS.txt`"; "Do not run the 11 full-stack integration test classes. Document them explicitly as UNVERIFIED / NOT RUN"; "Exclude C-0…"; "Exclude D1…") | USER |
| BC-D8 | **Java 21 setup unchanged.** The patch-level gap (EV-BC-12) is recorded and **not fixed** | Owner, 2026-10-25: "leave the current Java 21 setup unchanged. Do not install Oracle JDK or modify Java/Docker files for the security update." | USER |
| BC-D9 | **Not decided or authorized by this section; each needs separate explicit owner approval:** preservation of test evidence and of the uncommitted Monitoring implementation; line-ending handling of this record set (D2); staging; commits; fetch; push and target branch; release; deployment; any application start against a non-disposable database. Also open: P-01 closure; O-02; whether and how roadmap Phase 4 can be unblocked (it stays BLOCKED as recorded) | Owner, 2026-10-25: "This agreement does not authorize file edits, evidence preservation, staging, commits, fetch, push, release, or deployment." | OPEN |
