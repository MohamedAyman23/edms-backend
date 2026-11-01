# Spec 011 — Tasks (rebuilt 2026-10-15)

> **2026-10-18:** the proposed execution order, status and gates are in `execution-plan.md` (pending owner review).
> S-07 note: commit identity for the S-07 evidence is owed by PC-VERIFY (decisions PC-D2); EV-S07-F2 and EV-S07-R4 establish working-tree source identity only.

> **2026-10-20 (twelfth session):** current completion, traceability (mandatory requirements 1-8 and AC1-AC14) and gate state are in `execution-plan.md` section 22. No box is changed by this banner (decisions 23.2 AP-2).
>
> **2026-10-19 (seventh session):** current completion, engineering verdicts and gate state are in `execution-plan.md` section 18 (AUD-27 fixed, S-16 implemented, S-13 re-run, S-15 written). No box is changed by this banner.
>
> **2026-10-19:** FX-01 and FX-05 are tracked in `execution-plan.md` sections 6 and 15 (implemented, not accepted); D-A status is in `decisions.md` section 14. The note below ("2026-10-15 update ... no box was changed") is no longer accurate: the S-05, S-06 and S-07 boxes are checked (see AUD-26). It is not corrected here. No box is changed by this banner.

> **2026-10-15 update:** superseded by the final task graph in `final-plan.md` section 8 (adds B-04, B-05, D-01, DB-00..DB-03, S-00,
> M-01, S-16, RA-01..RA-03, P-01 and the retry guards R1/R2). Kept for reference; no box was changed.

**PLAN ONLY — nothing here is authorized for execution.** All boxes are unchecked on purpose: a box is changed only by the
owner after an evidence row exists in `evidence.md`. The previous task list (with its checked boxes) is archived in
`archive/2026-10-15-pre-rebuild/tasks.md` and carries no weight.
Requirements: `spec.md`. Design and matrix: `plan.md`. Decisions: `decisions.md` (DEC-nn).

## Rules for every task
- Needs: all prerequisites **accepted** (evidence row + owner acceptance), every named decision answered, and for implementation
  tasks an owner authorization that names the task. Test runs need a separate authorization where marked `RUN`.
- Tests first: failing test, then code. A skipped or zero-test PostgreSQL class is not a pass. PostgreSQL tests use
  `@Testcontainers(disabledWithoutDocker = true)` or `EDMS_TEST_JDBC_URL` against a **disposable** database per the README; never
  the development database.
- Scope is limited to the listed files. Create path keeps **counter → shipment** lock order (plan.md section 6).
- No new permission or grant. No edit to V29–V33 once applied anywhere. Git safety per `CLAUDE.md`: explicit paths, no commit
  unless asked. Files of other specs are never staged.
- A defect found while verifying is fixed inside the same task only if it lies in the task's scope; otherwise it becomes a new task.
- Commands use `mvn -q test -Dtest=ClassA,ClassB`, `mvn -DskipTests compile`, `git diff --check`.

## Phase B — Baseline (read-only unless marked)

- [ ] **B-01** Refresh the baseline. *Prereq:* none. *Scope:* read-only Git status, HEAD, migration list (local files only,
  no fetch), file ownership of modified files. *Accept:* evidence row with date, HEAD, counts, collision check of V29–V33
  against local files. *Complete:* owner reads the row.
- [ ] **B-02** Commit split plan. *Prereq:* B-01, DEC-09. *Scope:* a written list of proposed commits with explicit paths and
  hunk notes for mixed files; no staging. *Accept:* owner approves the list. *Complete:* list recorded in decisions.md.
- [ ] **B-03 (RUN)** Fresh foundation evidence. *Prereq:* B-01, authorization to run tests on a disposable PostgreSQL/Redis.
  *Scope:* run the existing test classes of F-01..F-04 and record per class: command, count, failures, skips, input file hashes.
  *Accept:* every listed class has a non-zero, non-skipped count and no failure. *Complete:* rows in evidence.md.

## Phase F — Foundation (implemented work awaiting evidence; no new code)

- [ ] **F-01** Defaults + strict-access helper + DTO bounds. *Prereq:* B-03. *Components:* V29, `ShipmentDefaultsService`,
  `DocumentTypeController` defaults handlers, `ShipmentGenerationAccess`, bulk DTOs. *Tests:* `DocumentTypeShipmentDefaultMigrationPostgresTest`,
  `ShipmentDefaultsServiceTest`, `ShipmentDefaultsAuthorizationTest`, `ShipmentDefaultsRepositoryIT`, `ShipmentGenerationAccessTest`,
  `ShipmentBulkGenerationDtoValidationTest`, `ControllerAuthorizationGuardTest`. *Accept:* AC1, AC6 (access helper), A6.
- [ ] **F-02** Saved selection. *Prereq:* B-03. *Components:* V30, selection service/controller/entity/repository. *Tests:*
  `ShipmentDocumentSelectionMigrationPostgresTest`, `ShipmentDocumentSelectionRepositoryIT`, `ShipmentDocumentSelectionAuthorizationTest`
  and the service test. *Accept:* AC2.
- [ ] **F-03** Custom values. *Prereq:* B-03. *Components:* V31, `ShipmentCustomValuesService/Controller`, `Shipment.customValues`, precedence helper.
  *Tests:* `ShipmentCustomValuesMigrationPostgresTest`, `ShipmentCustomValuesConcurrencyPostgresTest`, `ShipmentCustomValuesAuthorizationTest`,
  `ShipmentCustomValuesDataLossGuardTest`, `ShipmentDtosCustomValuesContractTest`, `RuntimeValues*` tests. *Accept:* AC3.
- [ ] **F-04** `bulk_generated`, resolver, snapshot methods. *Prereq:* B-03. *Components:* V32, `GeneratedDocument.bulkGenerated`,
  `DocumentDataResolver` shipment-table methods, `GeneratedDocumentService.freezeWithSnapshot/replaceBulkSnapshot`. *Tests:*
  `GeneratedDocumentBulkGeneratedMigrationPostgresTest`, `GeneratedDocumentBulkGeneratedProtectionTest`, `GeneratedDocumentBulkSnapshotTest`,
  `DocumentDataResolverShipmentTableNamesByIdTest`, `DocumentDataResolverSharedTablesTest`. *Accept:* AC9 (snapshot parity), M5.
- [ ] **G-FOUND** Foundation accepted. *Prereq:* F-01, F-02, F-03, F-04, DEC-11. *Complete:* owner acceptance rows for F-01..F-04.

## Phase S — Bulk generation, track S (best-effort duplicate prevention; applies only if DEC-01 = BE)

- [ ] **S-01** Transactional item processing. *Prereq:* G-FOUND, DEC-01, owner authorization naming S-01.
  *Scope:* the orchestrator runs each item in one `TransactionTemplate` transaction; use the executor's `decideCreate`/`decideRetry`;
  remove the fail-closed legacy adapters (`createDocument`, `retryDocument`) once unused; typed exception classification;
  `mustRollBack` forces rollback; no ledger classes used. *Files:* `ShipmentBulkGenerationService`, `ShipmentBulkItemExecutor`,
  tests of both. *Accept:* each outcome of plan.md section 4 has a unit test; AC4, AC5, A3. *Verify:* `mvn -q test -Dtest=ShipmentBulkGenerationServiceTest,ShipmentBulkGenerationRetryTest,ShipmentBulkItemExecutorTest,ShipmentBulkItemExecutorCreateTest` + compile.
- [ ] **S-02** Uncertain-commit handling. *Prereq:* S-01, DEC-03. *Scope:* a new read after any exception; report per DEC-03.
  *Accept:* a test with an injected commit failure reports a committed document as existing and a rolled-back item as retryable; no duplicate on resubmission. *Verify:* PG test.
- [ ] **S-03** Controller and response contract. *Prereq:* S-01, DEC-02, DEC-04. *Files:* `ShipmentBulkGenerationController` and its test.
  *Accept:* plan.md section 5 table; mixed, rejected-only, duplicate-only each tested. *Verify:* `ShipmentBulkGenerationControllerTest`.
- [ ] **S-04** Request-level audit entry. *Prereq:* S-01. *Scope:* one entry per request (AC13); an audit failure must not discard item results (design stated in the task's test before code).
  *Accept:* test for success, audit failure, partial results.
- [x] **S-05** PostgreSQL: partial failure and rollback. *Prereq:* S-01 (RUN). *Accept:* two rejected + others created; fault after number allocation
  rolls back document, selection, outbox row and counter increment; earlier and later items intact; 50 accepted, 51 rejected. *Test class:* new `ShipmentBulkGenerationPostgresTest` (full context, real transaction manager). *Evidence:* EV-S05-R2, R2a, R2b (7 tests passed, run 2; owner accepted 2026-10-15). Not covered: in-body `TRANSIENT_DATABASE_CONFLICT` branch, a fault injected after the outbox write (the trigger fires on the outbox insert), chain pinned to V32 (S-00; the container ran V1-V33).
- [x] **S-06** PostgreSQL: concurrency and lock order. *Prereq:* S-01, DEC-08 (RUN). *Accept:* latch-driven (no sleeps): concurrent identical bulk requests create ≤ 1
  document per type; manual↔bulk in both orders; bulk↔`/requeue`; bulk retry↔shipment update/link/selection/custom-values PUT; two bulk requests with different type
  orders; no deadlock error and no 500 in any; lock failure → `FAILED_TO_QUEUE` retryable with no residue. The existing evidence classes are reused or rewritten.
  *Evidence:* EV-S06-R1 through EV-S06-R9c (owner accepted 2026-10-16): `ShipmentBulkConcurrencyPostgresTest` 16/16, `BulkManualLockOrderPostgresTest` D1–D7 7/7, unit/regression 77/77, PostgreSQL 16.15 disposable container, chain V1–V33. A `runtimeValues` update defect found by D7 was fixed in `GeneratedDocumentMapper` (EV-S06-R5a, R6). *Not covered / limits:* races are finite runs (no claim of general deadlock freedom); D7 covers one dirty field, one attach and one blocking point, and `update()` against `addDocument`/`removeDocument` is untested; SQLSTATE `40P01`/`40001` not exercised end to end on PostgreSQL (55P03 only); bulk-against-bulk concurrent retry stays with S-07; chain V1–V33, not pinned to V32 (S-00); no HTTP layer in these tests.
- [x] **S-07** PostgreSQL: retry atomicity. *Prereq:* S-05 (RUN) (was S-01; `final-plan.md` §8, decisions S07-D1). *Accept:* snapshot refresh + requeue commit or roll back together; losing concurrent retry reports `IN_PROGRESS` with unchanged snapshot/attempt/status; a FAILED non-bulk or synced document is requeued without refresh; a lost optimistic race rolls back (`CONFIRMED_ROLLBACK`, rollback-only) and reports `IN_PROGRESS` with the winner's state untouched (`final-plan.md finding R2`); a refreshing retry keeps number, template version and runtime values (`spec.md` RETRY and AC8). *Evidence (runs passed; owner accepted 2026-10-18; the atomicity criteria are supported by EV-S07-R1, EV-S07-R2 and EV-S07-R3 together):* EV-S07-R1 (four-test source, historical), EV-S07-R2, EV-S07-R3 (five-test class). Automatic retry keeping its snapshot is assigned to S-09 (decisions S07-D8); the request-start snapshot boundary (`final-plan.md finding R3`, not the evidence entry EV-S07-R3) is met by source and unit tests (S07-D7).
- [ ] **S-08** Reconciliation GET. *Prereq:* G-FOUND (RUN for PG part). *Scope:* run `BulkGenerationReconciliationTest` (mocked), add a PG test: warm shipment cache, requeue, complete, GET is current; no lazy-loading error; statement count does not grow linearly; database unchanged after GET. *Accept:* AC10, A5.
- [ ] **S-09** Outbox and snapshot consistency. *Prereq:* S-05 (RUN). *Accept:* exactly one outbox row per committed item, none for rolled back; shipment or master-data edits after commit do not change documents; saved selections survive a change of defaults; the consumer's attempt checks still hold; automatic retry keeps the snapshot (moved from S-07, decisions S07-D8).
- [ ] **S-10** Query count and bounded resources. *Prereq:* S-01, DEC-08 (RUN). *Accept:* shipment-derived table reads do not grow with N (1, 5, 10, 50); statements grow linearly with a constant per-item cost; thresholds only from DEC-08.
- [ ] **S-11** Authorization matrix. *Prereq:* S-03. *Accept:* AC6: seed role sets SALES, DOCUMENTATION, LOGISTICS, MANAGEMENT refused; ADMINISTRATOR-equivalent accepted; names-only 403; `ControllerAuthorizationGuardTest` green.
- [ ] **S-12 (RUN)** Manual-path regression. *Prereq:* S-02, S-03, S-04, S-06, S-07, S-09, S-11. *Accept:* the unchanged set — `DocumentGenerationController*Test`, `DocumentGenerationConsumerTest`,
  `DocumentGenerationRetryFlowTest`, `DocumentGenerationCompletionGuardTest`, `GeneratedDocumentSync*`, `ShipmentDocumentLink*`, `DocumentDataAccess*`, `DocumentDataResolver*`, `CrudEndpointAuthorizationTest`, `ControllerAuthorizationGuardTest`, `NumberingDeactivatedIT`; each count and skip reported (AC12). Also the regression coverage for automatic retry keeping the snapshot (decisions S07-D8).
- [ ] **S-14** API-level end-to-end scenarios. *Prereq:* S-03, S-08, S-09 (RUN). *Scope:* a small set taken from the archived scenario table (valid request, partial failure, duplicates, lost response then GET and resubmission, retry, access refusal). Needs a harness decision only if the full Spring context cannot reuse existing PG tests (record in decisions.md). *Accept:* each scenario passes against a disposable database.
- [ ] **S-13 (RUN)** Full verification. *Prereq:* S-12, S-14, S-08, S-10. *Accept:* `mvn -DskipTests compile`, `git diff --check`, full `mvn test`, then `mvn test "-Dtest=*IT"` per the README; exact commands and results recorded; nothing claimed that was not run.
- [ ] **S-15** Evidence review and documentation. *Prereq:* S-13, DEC-05. *Scope:* update `BUG-REGISTRY.md` (BR-042) and `SECURITY-HANDOFF.md` with what was done and verified, including the access limit (DEC-05 outcome); record separate findings (manual `generateUnified` checks only the `shipments` read authority; shipment cache not evicted on requeue or completion) as candidates for the owner. *Accept:* owner reads the statements against the evidence rows.
- [ ] **G-RELEASE** Release gate. *Prereq:* S-15. *Condition (script-checkable, not a checkbox):* every required task above has an evidence row in `evidence.md` dated after the last source change, with owner acceptance; no `SKIPPED`/zero-test row counts; regression and full-suite rows exist; the open-decision list contains no item marked required for release.
- [ ] **COMMIT-GATE** Final diff review and commit. *Prereq:* G-RELEASE, DEC-09, B-02. *Scope:* review the diff, stage explicit paths, commit only on the owner's instruction with the owner's message. Never push. Release also requires PC-VERIFY (decisions PC-D1).
- [ ] **PC-VERIFY (RUN)** Post-commit verification (added 2026-10-18, decisions PC-D1). **[2026-10-19, PROPOSED, not yet accepted: the review result is APPROVE WITH CHANGES (EV-PCV-REV1) and the corrected design is `execution-plan.md` section 13. Where the scope text below conflicts with it (compile only; separate `*IT` command; strict byte-manifest equality; no class inventory), section 13 is the proposal and this text is superseded once the owner accepts it.]** *Prereq:* COMMIT-GATE. *Scope:* in a separate worktree (`git worktree add --detach <scratch dir> <sha>`; the main working tree is not touched): each group commit SHA compiles (`mvn -DskipTests compile`); at the final SHA, S-13's commands (`mvn -DskipTests compile`, full `mvn test`, `mvn test "-Dtest=*IT"` per the README on throwaway containers only, never the dev database) and `mvn test -Dtest=ShipmentBulkRetryLostRacePostgresTest,ShipmentBulkRetryAtomicityPostgresTest` on Testcontainers. *Accept:* worktree `git rev-parse HEAD` equals the intended SHA and `git status --porcelain` is empty before and after the runs; every command exits 0 with no skipped or zero-test PostgreSQL or `*IT` class; evidence records SHA, commands, exit codes, counts and the SHA-256 manifest (every file under `src/` plus `pom.xml`) of the worktree. *Release-blocking:* any failure, or any manifest difference from the G-RELEASE working-tree manifest (including build inputs left uncommitted, such as BR-033 `pom.xml` hunks or parked C-7 files), blocks release until the owner resolves it and PC-VERIFY passes on a new SHA.

## Optional work (never on the required path; not part of G-RELEASE unless the owner promotes it)

- [ ] **O-01** Bulk-only partial unique index (successor migration, was "V34"). *Prereq:* DEC-07, G-FOUND. Needs a data-risk check of existing rows and a migration/rollback test. Not authorized.
- [ ] **O-02** Retire the parked ledger (V33 and ledger classes). *Prereq:* G-RELEASE, DEC-10. A separate, approved removal task; never combined with another task.
- [ ] **O-03** Grant change for non-administrator roles. *Prereq:* DEC-05 = open a grant decision. Own migration or administration step and tests; outside Spec 011.
- [ ] **L-00** Re-plan track L. *Prereq:* DEC-01 = durable identity. Produces a new plan revision from the archived Amendment A/B, with DEC-04 and DEC-06 answered. Replaces S-01..S-02 if chosen.

## Dependencies (machine-checked; one line per node: `ID: prerequisites`)

```deps
B-01:
B-02: B-01, DEC-09
B-03: B-01, AUTH-RUN
F-01: B-03
F-02: B-03
F-03: B-03
F-04: B-03
G-FOUND: F-01, F-02, F-03, F-04, DEC-11
S-01: G-FOUND, DEC-01
S-02: S-01, DEC-03
S-03: S-01, DEC-02, DEC-04
S-04: S-01
S-05: S-01, AUTH-RUN
S-06: S-01, DEC-08, AUTH-RUN
S-07: S-05, AUTH-RUN
S-08: G-FOUND, AUTH-RUN
S-09: S-05, AUTH-RUN
S-10: S-01, DEC-08, AUTH-RUN
S-11: S-03
S-12: S-02, S-03, S-04, S-06, S-07, S-09, S-11, AUTH-RUN
S-14: S-03, S-08, S-09, AUTH-RUN
S-13: S-12, S-14, S-08, S-10, AUTH-RUN
S-15: S-13, DEC-05
G-RELEASE: S-15
COMMIT-GATE: G-RELEASE, DEC-09, B-02
PC-VERIFY: COMMIT-GATE, AUTH-RUN
O-01: DEC-07, G-FOUND
O-02: G-RELEASE, DEC-10
O-03: DEC-05
L-00: DEC-01
DEC-01:
DEC-02:
DEC-03:
DEC-04:
DEC-05:
DEC-07:
DEC-08:
DEC-09:
DEC-10:
DEC-11:
AUTH-RUN:
```

External nodes: `DEC-nn` are owner decisions in `decisions.md`; `AUTH-RUN` is the owner's authorization to run tests on a
disposable database (recorded in decisions.md). They have no prerequisites and block only the tasks that list them.
DEC-06 is not a node: it matters only inside L-00.

## Status of old numbering
Old T001–T049 are not carried forward as tasks; their mapping is in plan.md section 10. Old checked boxes are not evidence.

## Reconciliation note (2026-10-31, appended; no box changed)

Dispositions of the optional and conditional tasks (decisions §32; nothing above is edited, and the `deps` block is
unchanged). None of these is on the required path, and none is done or decided by this note:

| Task | Disposition | Record |
|---|---|---|
| O-01 | OPEN / DEFERRED; receiving spec **pending owner confirmation** (instruction says Spec 013; its prerequisite DEC-07 goes to Spec 012) | decisions REC-D4 |
| O-02 | DEFERRED / OPEN, transferred to Spec 012 | decisions REC-D2; Spec 012 `decisions.md` §6 |
| O-03 | OPEN; grant question for non-administrator roles, deployment usability only | decisions REC-D14 |
| L-00 | DEFERRED / OPEN, transferred to Spec 012 (with DEC-04, DEC-06) | decisions REC-D2 |
| P-01 (`final-plan.md` §8) | Ledger disposition DEFERRED / OPEN, transferred to Spec 012; no longer a Spec 011 closure dependency | decisions REC-D5; `evidence.md` EV-REC-3 |

Release state since 2026-10-21: G-RELEASE, PC-DRY, COMMIT-GATE and PC-VERIFY passed (`execution-plan.md` §24.9;
roadmap F4: the boxes above stay as they are). Closure recommendation: decisions REC-D17.

**Clarification (2026-10-31, owner decisions; decisions §33):** O-01 stays assigned to Spec 013 (DEFERRED / OPEN) and
depends on DEC-07 in Spec 012 (REC-D18); the "pending owner confirmation" entry above is answered. Closure
recommendation: REC-D23 (replaces REC-D17).

**Clarification (2026-10-31, later owner decisions; decisions §34):** C-0 / §24.9 and EV-BC-13 are closed (REC-D24..
REC-D26). Closure recommendation: REC-D27 (replaces REC-D23); Spec 011 is not declared closed. The boxes above stay as
they are (roadmap F4).
