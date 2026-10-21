# Spec 011 — Plan (rebuilt 2026-10-15)

> **2026-10-15 update:** the owner decided DEC-01..DEC-03, DEC-05, DEC-08..DEC-12. The consolidated plan, final task graph and
> gates are in `final-plan.md`, which supersedes the task order and open-decision wording below. This file is otherwise unchanged.

**PLAN ONLY.** This file authorizes no implementation, migration, test run, commit or checkbox change. Product
requirements: `spec.md` (unchanged; decisions A1–A6 and acceptance criteria AC1–AC13 are the written authority).
Decisions awaiting the owner: `decisions.md`. Task graph: `tasks.md`. Evidence ledger: `evidence.md`.
The previous plan (1,968 lines), tasks, decisions, architecture, evidence and handoff are preserved unchanged in
`archive/2026-10-15-pre-rebuild/` (hashes in `SHA256SUMS.txt`; second copy outside the repository).

Labels: **VERIFIED** = read in the repository on 2026-10-15; **INFERENCE**; **UNKNOWN**; **HISTORICAL** = reported earlier, not re-run.

## 1. Baseline and evidence freshness

| Fact | Label |
|---|---|
| Branch `main`, HEAD `cc324647e346674919fdfbc75c88321fd477bd60` | VERIFIED |
| 118 changed paths: 22 modified tracked, 96 untracked | VERIFIED |
| Flyway: V1–V28 tracked; V29–V33 untracked, proposed; applied state on every database | VERIFIED present / UNKNOWN applied |
| Nothing from the Spec 011 feature is committed (about 55 main and test classes, V29–V33, planning files) | VERIFIED |
| No test or build was run in this planning effort; every test count in the archived evidence is | HISTORICAL |
| The bulk endpoint is not functional: the orchestrator is non-transactional and the executor's legacy adapters refuse to run outside a transaction (`requireActiveTransaction`, ShipmentBulkItemExecutor.java:114, 215, 304) | VERIFIED by reading |

**Ownership of the 22 modified tracked files** (by diff content; filenames alone were not trusted):

| Group | Files | Label |
|---|---|---|
| Spec 011 (diff adds `shipmentDefault`, `customValues`, `bulkGenerated`, selection or snapshot code) | spec.md, DocumentTypeController, DocumentType, DocumentTypeMapper, DocumentTypeRepository, GeneratedDocumentService, GeneratedDocument, GeneratedDocumentMapper, GeneratedDocumentRepository, ShipmentMapper, Shipment, ShipmentRepository, DocumentDataResolver, DocumentSelectionService, TemplateVersionRepository | INFERENCE (keyword hits in the diff) |
| Probably other work (no Spec 011 keyword; `NumberingService` also has spec-010 patches in `specs/010-…/commit-plan/`) | NumberingService, NumberingServiceTest, GeneratedDocumentRequeueTest, DocumentDataAuditSummary, pom.xml, BUG-REGISTRY.md, SECURITY-HANDOFF.md | INFERENCE |
| Untracked, other specs (do not touch or stage) | `EDMS-BUG-AUDIT.md`, `specs/004-…`, `006-…`, `009-…`, `010-…/commit-plan/`, `010-…/session-handoff.md` | VERIFIED listed |

Hunks inside shared files (for example `GeneratedDocumentService`) may mix Spec 011 and other changes: commit splitting (DEC-09) must be done by hunk, with the user.

## 2. Requirements traceability

Owning components are existing classes unless marked *new*. "Gate" is the evidence required before a task may be accepted. Test types: U unit, PG real PostgreSQL (Testcontainers; a skipped class is not a pass), S Spring MVC/security, E API-level end to end. Task IDs are in `tasks.md`.

| Req | Intended behavior | Component | Transaction / authorization | Task | Verification | Gate |
|---|---|---|---|---|---|---|
| **A1 / AC2** | Per-shipment selection saved; defaults change leaves it unchanged; DELETE reverts; rejects empty, over-50, duplicate, inactive | `ShipmentDocumentSelectionService`, V30 | PUT/DELETE lock shipment row; `SHIPMENT_READ` / `SHIPMENT_UPDATE` | F-01..F-03 | U, PG, S (existing classes, fresh run) | G-FOUND |
| **A2 / AC3** | Shipment custom values stored once; item overlays; no master data change; shipment update keeps them | `ShipmentCustomValuesService`, V31, `RuntimeValues*` | PUT locks shipment row | F-01..F-03 | U, PG, S, data-loss guard | G-FOUND |
| **A3 / AC8** | Automatic retry keeps snapshot; explicit bulk retry refreshes FAILED unsynced bulk document; refresh+requeue atomic | `ShipmentBulkItemExecutor.retry`, `GeneratedDocumentService.replaceBulkSnapshot`, `requeueForGeneration` | One item transaction; shipment lock first for retry | S-01, S-07 | U (exists), **PG atomicity (missing)** | G-S-CORE |
| **A4 / AC6** | Strict table-read check; names-only 403; matrix for seed roles; no grant change | `ShipmentGenerationAccess`, `ShipmentBulkGenerationController` | Controller, default deny | F-01, S-11 | S (matrix) | G-S-API |
| **A5 / AC10** | Uncached, read-only GET shows status, number, attempt, generic failure reason, `origin`, `createdAt` | `ShipmentBulkReconciliationService/Controller` | Direct read; `no-store` | S-08 | U (exists), **PG freshness and fetch plan (missing)** | G-S-API |
| **A6 / AC4** | ≤ 50 distinct items | DTO validation, service | Request level | F-01, S-03 | U | G-FOUND |
| **M1, AC1** | Default document types, `PUT` changes only the flag | `ShipmentDefaultsService`, V29 | `DOCUMENT_TYPE_UPDATE`; permission-split GET | F-01..F-03 | U, PG, S | G-FOUND |
| **M2, AC12** | Shipment creation never generates; manual API unchanged | `GeneratedDocumentService.create`, controller | Unchanged | S-12 | Regression set (list in tasks.md) | G-REGRESS |
| **M5–M6, AC4, AC9** | Per-item selections, format, signature, runtime values; link via `shipment_id`; snapshot equals `resolve()` | `ShipmentBulkItemExecutor.decideCreate`, `DocumentDataResolver` | In the item transaction | S-01, S-09 | U, PG | G-S-CORE |
| **AC4/AC13** | Each accepted item: one document, number, snapshot, unsynced, `bulk_generated`, PROCESSING, one outbox row; rolled-back item has none | executor, `OutboxMessagePublisher` | Same transaction as the document | S-01, S-05, S-09 | **PG (missing)** | G-S-CORE |
| **AC5** | Invalid create items `REJECTED`, consume no number; FAILED document still retried after template/numbering change | service pre-checks, executor revalidation | Pre-checks outside the transaction; revalidation inside | S-01, S-05 | U (exists), **PG (missing)** | G-S-CORE |
| **AC7** | Concurrent identical requests: ≤ 1 document per type; manual↔bulk both orders: no deadlock/5xx; concurrent retries queue once; lock failure → `FAILED_TO_QUEUE`, `retryable=true`, no residue | shipment lock, counter lock, optimistic lock | Section 6 | S-06, S-07 | **PG with latches (missing)** | G-S-CORE |
| **AC11** | Shipment-derived table reads do not grow with N; linear per-item cost | `DocumentDataResolver.resolveShipmentTables`/`composeWithShipmentTables` | Read | S-10 | Statement-count test; targets only from the owner (DEC-08) | G-PERF |
| **AC13** | One request-level audit entry; existing audit unchanged | `ShipmentBulkGenerationService.audit` | Audit failure must not hide item results (to be designed in S-04) | S-04 | U, PG | G-S-CORE |
| **9(d), 5a** | Lost response: the client discovers the outcome | A5 GET + safe resubmission | Section 7 | S-02, S-08 | U + PG | G-S-CORE |
| **5b** | Request identity / idempotency | **none approved** | — | DEC-01 | — | Unresolved |
| **AC4 (202/200)** | Status code rule | controller | — | S-03 | S | DEC-02 |

**Unresolved or conflicting requirements** (not upgraded to decisions): 5b (DEC-01); the 200/202 rule versus archived T031/T032 (DEC-02); the uncertain-commit item outcome (DEC-03); `TYPE_NOT_FOUND` versus a ledger schema (DEC-04, DR only); grants (DEC-05); retention (DEC-06, DR only); numeric performance targets (DEC-08, none exist in the spec).

## 3. Architecture decision record

**Context.** The approved requirements need an isolated-item bulk endpoint and an uncached reconciliation GET. The previous plan added a durable request ledger (V33, programmatic transaction runner, finalizer, `requestId`). Neither is required by A1–A6 or AC1–AC13; spec clarification 5b is open.

| | **S — best-effort duplicate prevention + shipment GET** | **L — durable request ledger** |
|---|---|---|
| Duplicate prevention | Application guard under the shipment row lock, re-checked inside the item transaction (verified code path, section 6). Not database-enforced; optional unique index is DEC-07. | Same guard plus a per-item compare-and-swap. |
| Recovery of a lost response | Shipment GET shows documents; resubmission reports existing items. Cannot say which request created a document or what was rejected. | Exact per-request outcomes by `requestId` once the recorder, finalizer and a request-status read exist (none built). |
| Schema | None beyond V29–V32 | V33: 3 tables, 6 triggers; successor needed for any change (immutable once applied) |
| Retention | No new data | No delete/truncate; `RESTRICT` keys; unbounded growth; purge undecided |
| Security | No new read surface | New read surface and request-scoped authorization to design |
| Diagnostics | Logs, metrics, audit entry, document state | Ledger events in addition |
| Cost / maturity | Wire the existing executor decisions into per-item transactions; PG tests | About ten unbuilt tasks; recorder, fixture, finalizer, rewire; all PG evidence missing |
| Main failure modes | Uncertain commit mis-reported unless re-read (DEC-03); no stored rejections | Finalizer/recorder defects; gate contention; ledger as an extra failure source |
| Meets AC1–AC13 | Yes, once the missing PG evidence exists | Yes, same condition |

**Recommendation (pending DEC-01): S.** It meets every written requirement with less schema, retention and security surface. L is retained only if the owner wants exact per-request outcomes or request history. **If S is chosen, V33 and the ledger classes stay parked** (kept in the working tree, not applied, not edited, not deleted) until a separate retirement decision (DEC-10). The remainder of this plan describes track S; track L, if chosen, is re-planned as a new revision from the archived plan sections B.0.x.

## 4. System and transaction design (track S)

Flow of the bulk endpoint (controller base path `/api/v1/shipments/{shipmentId}/bulk-document-generation`, VERIFIED in `ShipmentBulkGenerationController`):

1. **Controller, request level.** `@PreAuthorize` `DOCUMENT_GENERATE` and `SHIPMENT_READ`; strict table-read check (names-only 403); validation (1–50 items, distinct type ids).
2. **Orchestrator, no transaction.** Read the active shipment (plain read, 404 if missing/inactive); effective selection if no items; resolve shipment tables **once**; load types and readiness in bulk.
3. **Per item, in request order, sequentially:**
   1. Type missing → `REJECTED` (`TYPE_NOT_FOUND`, per-item; DEC-04 confirms).
   2. Lock-free duplicate pre-check: a PROCESSING document → `IN_PROGRESS`; another live non-FAILED → `ALREADY_EXISTS`; a FAILED one → retry path.
   3. Create path: readiness, format, signature ownership checked **before** any number is allocated → `REJECTED`.
   4. **Item transaction** (one `TransactionTemplate`, default isolation, one connection): `decideCreate` or `decideRetry` — create takes counter then shipment (section 6), re-checks duplicates under the shipment lock, and either rolls back (a document appeared: its number returns with the rollback) or saves selections, snapshot, status, queued mark, outbox row and event, then commits.
4. **Response.** Results in request order; the HTTP status per DEC-02; one request-level audit entry (AC13) written after the items.

**Per-item isolation.** Each item commits or rolls back alone. An earlier committed item is never rolled back by a later failure.

**Rollback marker rule.** A decision that wrote effects but must not commit (`mustRollBack`) forces a rollback; a decision with no effects commits nothing. Typed rejections raised after the counter update (`NumberingInactiveException`, `NoPublishedTemplateException`) roll back so no number is consumed.

## 5. API response contract (written rule, pending DEC-02)

| Request shape | Per-item results | Status under AC4 as written |
|---|---|---|
| Mixed (some queued, some rejected/existing) | each item's outcome | 202 |
| Rejected-only | `REJECTED` + reason | 200 |
| Duplicate-only | `IN_PROGRESS` / `ALREADY_EXISTS` | 200 |
| Whole-request errors (no items and no effective selection, > 50, duplicate ids) | — | 400 |
| Unknown or inactive shipment | — | 404 |
| Missing authority | names only (table reads) or generic | 403 |

Item outcomes: `QUEUED`, `REQUEUED`, `IN_PROGRESS`, `ALREADY_EXISTS`, `REJECTED`, `FAILED_TO_QUEUE` (with `retryable`). The ledger-only states `PENDING`, `UNKNOWN`, `UNRESOLVED` do not exist under S. The uncertain-commit outcome is DEC-03.

## 6. Lock order and deadlock review (VERIFIED by reading; no runtime evidence)

| Path | Order | Source |
|---|---|---|
| Manual `POST /documents/generate` | counter row (`UPDATE numbering_configurations`) → shipment row (`findByIdForUpdate`) → new document rows | GeneratedDocumentService.java:207, 220; 615-623; NumberingService.java:115 |
| Bulk create | same `create()`: counter → shipment → duplicate re-check → document, selections, outbox | ShipmentBulkItemExecutor.java:139-151 |
| Bulk retry | shipment → document row (optimistic version) | ShipmentBulkItemExecutor.java:249-297 |
| Manual `/requeue`, `updateStatus`, `markGenerationQueued` | document row only | GeneratedDocumentService.java:510-587 |
| Selection PUT/DELETE, custom-values PUT | shipment row only | ShipmentDocumentSelectionService.java:164; ShipmentCustomValuesService.java:50 |
| Shipment update, link/unlink | shipment row → document row (link) | ShipmentService.java:474-477 |
| Number-generation endpoint under `/api/v1/numbering` | counter only | NumberingController.java:40 |
| Numbering configuration update/purge | configuration row (`FOR UPDATE`) | NumberingService.java:363, 420 |

**Rule (P-3).** `create` keeps counter → shipment. No new code may lock the shipment before `create` on the create path. Bulk retry (shipment → document) never touches a counter, so no path has shipment → counter.
**Review.** I found no lock cycle: no path takes a shipment lock and then a counter lock, and no path takes a document row and then a shipment row. Remaining uncertainty (UNKNOWN until PG tests): whether any listener or audit code under the shipment lock touches a counter; behavior of the counter UPDATE against numbering-configuration edits; Hibernate flush ordering inside `create`. S-06 must build the interleavings with latches and PostgreSQL lock state, never sleeps, and assert no deadlock error and no 500.
**Contention (VERIFIED):** the counter row lock is held to commit; same-type creates serialize across all shipments and the manual path.

## 7. Failure classification and recovery

| Situation | Handling under S | Evidence |
|---|---|---|
| Typed readiness exception inside the transaction | roll back, `REJECTED` with the readiness reason | test S-05 |
| Duplicate found at the re-check | roll back (number returns), report the existing document | S-05, S-06 |
| Lock timeout / deadlock / serialization failure (SQLSTATE 55P03, 40P01, 40001) | roll back, `FAILED_TO_QUEUE`, `retryable=true`, classification by SQLSTATE through the existing `LockNotAvailableClassifier` plus a deadlock code check | S-06 |
| Optimistic-lock loss on retry | `IN_PROGRESS` | S-07 |
| Unexpected exception during the body | roll back, `FAILED_TO_QUEUE`, `retryable=false` unless classified transient | S-05 |
| **Exception at commit (uncertain acknowledgement)** | New read after the exception: report any blocking document found; else `FAILED_TO_QUEUE` retryable (DEC-03). Safety rests on the duplicate guard, not on knowing the outcome. | S-02, PG test with injected commit failure |

**Duplicate effects versus outcome recovery.** Duplicate effects are prevented by the lock-protected re-check. The exact outcome of an earlier request is **not** recoverable under S; the GET returns current documents with `origin`, `createdAt`, `createdBy`.
**Guarantees claimed only after PG tests:** atomicity of document+outbox+counter per item; no residue after rollback; refresh+requeue atomicity; deadlock freedom for the listed interleavings.

## 8. Bounds, timeouts, observability

- **VERIFIED:** items run sequentially on the request thread, one connection per item; dev Hikari pool 20; no statement timeout or request deadline for this path; Redis timeout 1 s; production gateway timeout UNKNOWN.
- **Needed (values from the owner, DEC-08):** a per-item lock-wait bound (so a blocked item ends as `FAILED_TO_QUEUE` instead of hanging), a request-level deadline or an item-count/time ceiling, and a limit on concurrent bulk requests per node. No numeric target is invented here.
- **Metrics (names proposed; no implementation yet):** items by outcome; item transaction duration; lock-wait and deadlock counts; rollbacks after the duplicate re-check; uncertain-commit re-reads; request duration. **Logs:** shipment id, type id, outcome, SQLSTATE class, never document content or secrets. **Correlation:** reuse the existing request correlation id if present (UNKNOWN: not verified).

## 9. Risk register and verification strategy

| ID | Risk | Likelihood / impact | Mitigation | Evidence needed |
|---|---|---|---|---|
| R-01 | Endpoint not functional (no transaction wiring) | certain / high | S-01 | PG tests S-05 |
| R-02 | Duplicate guard not race-safe in practice | low-medium / high | latch-driven concurrency tests S-06 | PG |
| R-03 | Deadlock between bulk, manual, retry, requeue, shipment edits | low / high | P-3 rule; interleavings in S-06 | PG |
| R-04 | Uncertain commit mis-reported | medium / medium | S-02 | PG with injected commit failure |
| R-05 | Counter contention, long requests, pool exhaustion | medium / medium | DEC-08 bounds; S-10 | Measured, owner-set limits |
| R-06 | Uncommitted work lost or mixed with other work | medium / high | DEC-09; B-02 split plan | git state at the gate |
| R-07 | Stale evidence treated as fresh | high / medium | evidence.md rules; B-03 | fresh run with hashes |
| R-08 | Authorization gaps | low / high | S-11 matrix; guard test | S |
| R-09 | ADMINISTRATOR-only usability | certain / medium | DEC-05 | owner |
| R-10 | Applied state of V29–V32 unknown; collision with remote work | medium / high | B-01 local collision check, owner confirms target databases | owner |

Verification strategy: failing tests first; PostgreSQL tests must report a non-zero, non-skipped count; each accepted task has an evidence row (command, count, date, input hashes); the release gate (G-RELEASE) is satisfied by evidence rows, never by checkboxes.

## 10. Planning-artifact disposition

| Artifact | Status after rebuild | Where |
|---|---|---|
| `spec.md` (tracked, modified) | **Current, authoritative requirements.** Unchanged. Its pointers to the ledger amendments are historical until DEC-01. | in place; copy in archive |
| `plan.md`, `tasks.md`, `decisions.md`, `evidence.md` | **Replaced (current)**; originals archived | `archive/2026-10-15-pre-rebuild/` |
| `architecture.md` | **Superseded, left in place, unmodified** (E2E scenario table reused in S-12/E2E tasks; propose removal in DEC-10) | in place + archive |
| `session-handoff.md` | **Superseded** (stale: dated after T016) | in place + archive |
| Old plan Amendment A/B (ledger, recorder, finalizer, B.0.x analyses) | **Archived reference for track L** | archive `plan.md` |
| Old T001–T029 | **Mapped to F-tasks** (implemented work needing fresh evidence); checkboxes carry no weight | below |
| Old T030.x | **Parked** (track L); not on the required path | archive `tasks.md` |
| Old T031–T034, T035–T049 | Mapped to S-03, S-08, S-05..S-10 | below |
| V29–V32 | **Retain** (proposed, untracked, applied state UNKNOWN; not to be edited if applied anywhere) | working tree |
| V33, `ledger/`, `BulkAcceptance*`, `BulkItemProtocol`, `BulkDuplicates` (the last is reused) | **Parked** (V33, ledger, protocol, acceptance); `BulkDuplicates` retained | working tree |

**Mapping.** Old T001–T002 → B-01. Old T003–T007 → F-01 (defaults). T008–T013 → F-02 (selection). T014–T019 → F-03 (custom values). T020–T027 → F-04 (bulk DTOs, `bulk_generated`, resolver, snapshot methods). T028–T029 → S-01 (service logic exists; transactions missing). T030.5 → S-01. T030.1–T030.4, .6–.10, .7a → parked (L). T031–T032 → S-03. T033–T034, T049 → S-08. T035 → S-05. T036–T037 → S-06. T038 → S-06/S-07. T039 → S-02/S-08. T040 → S-07. T041–T042 → S-09. T043 → S-10. T044, T045 → S-12. T046 → S-13. T047 → S-15. T048 → commit gate. Old T050–T054 (proposed only) → dropped; E2E → S-14.
**Potentially lost if archives were discarded:** old plan B.0.x concurrency analysis (track L), E2E scenario table, evidence labels. All are in the archive.

## 11. Gates and authorization boundaries

- `GATE-T030-IMPL`: **CLOSED**. `GATE-V33-APPLY`: **CLOSED** for every non-disposable database.
- Plan approval is not implementation authorization. Each implementation task needs an explicit owner authorization naming it, recorded in decisions.md. Accepting existing work never needs it; running a test needs a separate authorization where the plan says so.
- Release gate `G-RELEASE` (tasks.md): every required task has an evidence row with owner acceptance, the regression and full-suite evidence is fresh, and the owner signs the final review. Checked boxes alone never satisfy it.

## 12. Pending owner decisions

DEC-01 to DEC-11 in `decisions.md`. Nothing in this plan assumes an answer except where marked "track S, pending DEC-01".
