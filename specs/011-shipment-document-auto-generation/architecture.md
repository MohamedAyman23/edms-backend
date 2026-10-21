# Spec 011 — Architecture summary and test strategy

**Created**: 2026-10-15 (planning-file update; documentation only)
**Baseline**: `main`, HEAD `cc324647e346674919fdfbc75c88321fd477bd60`; all Spec 011 implementation is uncommitted
(V29–V33 and every Spec 011 service, controller and DTO are untracked; only `spec.md` is tracked).

This file summarizes the current design and points to the code and tests that are the current truth. It does not copy
the normative text of `plan.md` (see `decisions.md` section 12). Labels: **VERIFIED** (directly supported by current
files or observed evidence), **INFERENCE** (reasoned, not guaranteed by the source), **UNKNOWN** (insufficient evidence).
It authorizes no implementation. `GATE-T030-IMPL` is CLOSED.

## 1. Scope in one paragraph
A bulk endpoint creates and queues up to 50 documents for one shipment, one runner transaction per item, from the request
items, the saved per-shipment selection, or the system-wide default document types. Shipment-level custom values seed
each document's runtime values. Resubmitting when the existing document is FAILED is the explicit retry. An uncached
read-only endpoint supports reconciliation. A durable request ledger (V33) records the request, items and events.
Bulk generation ends at "queued and associated"; the final render belongs to the existing consumer.

## 2. Components and flows

| Statement | Class |
|---|---|
| `POST /api/v1/shipments/{shipmentId}/bulk-document-generation` requires `DOCUMENT_GENERATE` and `SHIPMENT_READ`. A missing table authority gives a 403 whose `details` list authority names only. The status is 202 if any item is `QUEUED` or `REQUEUED`, otherwise 200 (current controller). | VERIFIED |
| Under the verified seed grants the strict endpoint is ADMINISTRATOR-only (U1). No grant changes. Live-database grants are not verified. | VERIFIED (spec); live grants UNKNOWN |
| `GET` on the same path requires `SHIPMENT_READ` and `DOCUMENT_READ` and sends `Cache-Control: no-store`; it is shipment-scoped. A request-status read by `requestId` does not exist. | VERIFIED |
| `ShipmentBulkGenerationService` is non-transactional: advisory checks, item choice, runtime-value precedence, then calls `executor.createDocument` / `executor.retryDocument`. It still writes its own swallowing `audit()` row (T030.9 removes it). | VERIFIED |
| Those two executor calls are fail-closed adapters that refuse to run outside a transaction, so with no per-item transaction every create or retry item currently becomes `FAILED_TO_QUEUE`. | INFERENCE (executor source and the orchestrator's catch) |
| `BulkTransactionRunner` is programmatic, `REQUIRES_NEW`, and classifies COMMITTED, CONFIRMED_ROLLBACK, UNCERTAIN. Class-08 failures, a transaction that cannot be created, and commit failures are UNCERTAIN. | VERIFIED |
| `BulkGenerationLedger` holds the only SQL for the V33 tables: the `FOR KEY SHARE` gate with `OPEN` recheck, save/restore of `lock_timeout`, conditional outcome update with row count, event inserts, finalizer statements. | VERIFIED |
| `BulkAcceptanceService` writes the request (`OPEN`), all items (`PENDING`, in request order, frozen target) and `REQUEST_ACCEPTED` in one runner transaction; targets are validated inside it; failures map to 400/503/500; an uncertain outcome claims neither acceptance nor rejection; workers start only after a confirmed commit. | VERIFIED |
| `BulkItemProtocol` takes the gate, rechecks the item, runs the executor body, writes the conditional outcome and event, and lets the runner classify health. A confirmed rollback currently behaves as `UNKNOWN` with nothing recorded. | VERIFIED |
| `ShipmentBulkItemExecutor.decideCreate` / `decideRetry` return a typed `ItemDecision`, have no transaction of their own and write no ledger rows. Revalidation order: `TYPE_NOT_FOUND`, `TYPE_INACTIVE`, `NO_TEMPLATE`, `NUMBERING_INACTIVE`. | VERIFIED |
| `BulkAcceptanceService` and `BulkItemProtocol` have no callers in main code (only a javadoc reference). | VERIFIED |
| Not built: the recorder (T030.7), the full-context fixture (T030.7a), the finalizer and request-level audit (T030.8), the orchestrator rewire with `requestId`, `UNKNOWN`, `UNRESOLVED` (T030.9), the request-status read (R1). | VERIFIED |
| The response DTO has no `requestId`, and the outcome enum has no `UNKNOWN`/`UNRESOLVED` yet. | VERIFIED |
| Async delivery goes through the outbox, RabbitMQ and the generation consumer (LibreOffice, R2 storage). Completing a render in a test needs controlled doubles. | INFERENCE; feasibility UNKNOWN |
| This repository is backend-only; no UI was found. | INFERENCE |

## 3. State model (plan B.2 request states; see `decisions.md` section 12)
- Request states: `OPEN`; `CLOSED` (every item has a recorded final outcome, none `FAILED_TO_QUEUE`/`UNRESOLVED`);
  `CLOSED_WITH_QUEUING_FAILURES`; `CLOSED_WITH_UNRESOLVED` (takes precedence).
- Persisted item outcomes: `QUEUED`, `REQUEUED`, `IN_PROGRESS`, `ALREADY_EXISTS`, `REJECTED`, confirmed
  `FAILED_TO_QUEUE`, `UNRESOLVED`; `PENDING` is a state, not an outcome.
- `UNKNOWN` is response-only and never written to the ledger. `UNRESOLVED` is the durable terminal state written only by
  finalization for an item still `PENDING`.
- A request's terminal state is written once by the finalizer. Item `QUEUED` means queueing effects committed, not that a
  document was generated.
- Response composition (plan B.0.8): an item still `PENDING` is shown as `UNKNOWN`; if finalization committed
  `UNRESOLVED` the response reports `UNRESOLVED`; a Case 3 item that did commit shows its recorded outcome. So `UNKNOWN`
  appears only when finalization has not committed in the same request.

## 4. Database ownership and transaction boundaries
- Migrations: V29 (`document_types.shipment_default`), V30 (`shipment_document_selections`), V31
  (`shipments.custom_values`), V32 (`generated_documents.bulk_generated`), V33 (ledger tables and triggers). V33 is a
  draft verified only in disposable containers; it is not approved for any real database (`GATE-V33-APPLY`).
- The ledger holds plain values (Policy S): no foreign key to a business table.
- The controller and orchestrator are not transactional. Each item runs in one runner transaction (gate, recheck,
  executor body, outcome, event). Acceptance is one runner transaction. The finalizer (not built) locks the request
  `FOR UPDATE`, resolves `PENDING` items, writes the final event and the one audit row, and writes the request status
  last.
- Lock order is unchanged: numbering, then shipment row; retries lock the shipment row only.

## 5. Test layers and what each proves
| Layer | Proves | Does not prove |
|---|---|---|
| Unit (Mockito) | deterministic mapping, call order, validation | rollback, locking, proxies, concurrency |
| PostgreSQL integration (Testcontainers, disposable) | schema and triggers, runner classification, ledger SQL, lock behavior, acceptance atomicity | the HTTP surface |
| API/security (MockMvc over mocks today) | permission and status mapping | database behavior |
| API-level E2E (proposed, T050–T052) | public flow across security, application and a disposable database | external systems |
| Regression | existing manual path and shared services unchanged | — |
Rule: a skipped or zero-test class is not a pass. The `*IT` classes use `EDMS_TEST_JDBC_URL` (README setup with
disposable containers); that harness is not Testcontainers-managed, so a guard is part of `DEC-E2E-HARNESS`.

## 6. Regression and E2E matrices

Tags: **MANDATORY**, **CONDITIONAL** (on the named decision), **DEFERRED**. No MANDATORY row may depend on a DEFERRED
capability. Milestones are defined in `decisions.md` section 9. Unresolved expected behavior is marked UNKNOWN.

### 6.1 Regression matrix
| ID | Scenario | Expected contract | Existing | Missing | Tag / milestone |
|---|---|---|---|---|---|
| RG-01 | Caller lacks `DOCUMENT_GENERATE` | generic 403 | earlier-contract controller test | rewrite after T030.9 | MANDATORY / M2b |
| RG-02 | Caller lacks `SHIPMENT_READ` | same 403 for known and unknown shipment | same | rewrite | MANDATORY / M2b |
| RG-03 | Missing table authority | 403 with authority names only; unregistered table gives generic 403 | same | rewrite | MANDATORY / M2b |
| RG-04 | Unknown or inactive shipment (authorized) | 404 | same | rewrite | MANDATORY / M2b |
| RG-05 | Empty, over-50, duplicate ids, or empty effective selection | 400, no writes | `ShipmentBulkGenerationDtoValidationTest`, `BulkAcceptanceServiceTest` | HTTP-level | MANDATORY / M2b |
| RG-06 | Inactive type, no template, deactivated numbering | per-item `REJECTED`, no number consumed | executor and orchestrator tests (mocks) | real database (T035) | MANDATORY / M3 |
| RG-07 | Unowned signature, unreadable data | per-item `REJECTED` | orchestrator tests (mocks) | none | MANDATORY / M1 |
| RG-08 | Invalid `DOCUMENT` target | 400, nothing written | `BulkAcceptancePostgresTest` | none | MANDATORY / M1 |
| RG-09 | Request and item acceptance atomic | all or nothing | `BulkAcceptancePostgresTest` | none | MANDATORY / M1 |
| RG-10a | Sequential replay | existing items reported; two ledger requests; at most one active document per shipment and type | none | T030.9 tests | MANDATORY / M3 |
| RG-10b | Concurrent identical submissions | at most one active document per shipment and type; losers `IN_PROGRESS`/`ALREADY_EXISTS` | none | T037 (needs T030.7) | MANDATORY / M3 |
| RG-11 | Gate and lock behavior | waits only `gateWait`; restores the timeout | ledger tests, `BulkManualLockOrderPostgresTest` | none | MANDATORY / M1 |
| RG-12 | State transitions, constraints, triggers | schema invariants | `BulkGenerationLedgerSchemaPostgresTest` | none | MANDATORY / M1 |
| RG-13 | Outbox: one row per committed attempt, none on rollback | per spec | mocks only | T035/T037/T042 | MANDATORY / M3 |
| RG-14 | Confirmed rollback leaves no effect | none survives | protocol PostgreSQL tests | real-effect E2 (T030.7a) | MANDATORY / M2a |
| RG-15 | Uncertain outcome never reported as safe | claims neither | `BulkAcceptanceUncertainOutcomeTest`, runner X5 | item level and E2E | MANDATORY / M2a, M4 |
| RG-16 | Finalization and unresolved items | status written last; `UNRESOLVED` for `PENDING` | none | T030.8 | MANDATORY / M2a |
| RG-17 | Create and retry paths | per spec | executor tests (mocks) | T035/T038/T040 | MANDATORY / M3 |
| RG-18 | Revalidation and lock order | fixed order | executor tests, lock-order evidence classes | real-effect fixture | MANDATORY / M2a |
| RG-19 | Business versus transient failure | by SQLSTATE | X6, `LockNotAvailableClassifier` | T038 | MANDATORY / M3 |
| RG-20 | Duplicate and already-terminal items | DUP precedence | orchestrator tests (mocks) | T036/T037 | MANDATORY / M3 |
| RG-21 | Numbering counters after rollback | counter equals earlier value plus committed documents of that type (`reset_policy` NEVER, `current_sequence` 0, `sequence_start` 1); no gap-free claim | none | T037 | MANDATORY / M3 |
| RG-22 | Document creation and shipment association | linked, unsynced snapshot, `bulk_generated` | `GeneratedDocumentBulkSnapshotTest`, migration tests | T035 | MANDATORY / M3 |
| RG-23 | Manual path and linking unchanged | unchanged | T045 list | T036, T044 | MANDATORY / M3, M4 |
| RG-24 | Status read permissions | `SHIPMENT_READ` and `DOCUMENT_READ` | `BulkGenerationReconciliationTest` (no report) | run | MANDATORY / M2b |
| RG-25 | No disclosure in errors or status | generic reason only | same | none | MANDATORY / M2b |
| RG-26 | Document access after generation | existing rules | `DocumentDataAccess*` | E2E-10 | MANDATORY / M4 |
| RG-27 | Audit rows | closed payload, no secrets | none | T030.8 | MANDATORY / M2a |
| RG-28 | Logs: ids and outcomes only | per contract | mocks | none | MANDATORY / M1 |
| RG-29 | DB exceptions, transaction-creation failure, class-08 | UNCERTAIN, 503 | runner and acceptance tests | none | MANDATORY / M1 |
| RG-30a | Worker or executor failure without recovery | see E2E-07a | none | per boundary | MANDATORY / M3 |
| RG-30b | Restart and recovery | UNKNOWN | none | T053 if included | CONDITIONAL on `DEC-PASSIVE-RECOVERY` |
| RG-31 | Repeated finalization safety | idempotent | none | T030.8 | MANDATORY / M2a |
| RG-32 | Concurrency on PostgreSQL | no deadlock error | X5/X6, lock-order classes | T036–T038 | MANDATORY / M3 |
| RG-33 | Explicit bulk retry | `REQUEUED`; number kept; snapshot refreshed only for unsynced bulk documents | T029 (mocks) | T038, T040 | MANDATORY / M3 |
| RG-34 | Request-level recovery (R1; R2 if confirmed) | UNKNOWN until R1 details are decided | none | T051 | MANDATORY for R1 (release dependency OPEN); CONDITIONAL for R2 |

### 6.2 API-level E2E matrix
**Common setup**: a disposable PostgreSQL 16 (Redis only if `DEC-E2E-HARNESS` says it is needed), the full Flyway chain
V1–V33, seeded users, controlled doubles for RabbitMQ, R2 storage and LibreOffice, and a guard that refuses any
non-disposable URL. Setup may seed state with test-owned SQL on the disposable database; **the entry point is always the
public API**. **Common cleanup**: discard the containers; use unique shipment and type codes per scenario.
Counter assertions use the T037 preconditions (`reset_policy` NEVER, `current_sequence` 0, `sequence_start` 1) with the
counter read on a separate autocommit connection.

| ID | Scenario | Tag | Entry and expected contract | Persisted assertions | Depends on |
|---|---|---|---|---|---|
| E2E-01a | Valid request through queueing | MANDATORY | `POST` returns 202; items `QUEUED` in request order | request `OPEN` then `CLOSED`; document PROCESSING linked to the shipment, `bulk_generated`, unsynced snapshot; one outbox row each; one audit row; the `GET` shows current status | T030.9, T032, T034, T050 |
| E2E-01b | Render completion via the consumer double | CONDITIONAL on `DEC-E2E-HARNESS` | the `GET` shows COMPLETED, number, attempt | as above | T050 |
| E2E-02 | Mixed success and rejection | MANDATORY | 202; `QUEUED` plus `REJECTED` (`NO_TEMPLATE`, `NUMBERING_INACTIVE`) | rejected types consume no number | same |
| E2E-03 | Invalid input and unauthorized | MANDATORY | 400 / 403 / 404 per contract | zero rows in ledger, document, outbox and audit tables | T032 |
| E2E-04a | Independent submissions (different shipments, or different types of one shipment) | MANDATORY | each creates its own request, items and documents | rows per request; counter equation only | T030.9 |
| E2E-04b | Sequential replay of an identical request | MANDATORY | existing items `IN_PROGRESS`/`ALREADY_EXISTS` (FAILED: `REQUEUED`); status 200 unless an item is `QUEUED`, `REQUEUED`, `PENDING` or `UNKNOWN` | **two** ledger requests; at most one active, non-CANCELLED document per shipment and type; no committed counter increment from the replay | T030.9 |
| E2E-04c | Concurrent identical requests | MANDATORY | at most one document per shipment and type; the others report `IN_PROGRESS` or `ALREADY_EXISTS`, never `QUEUED` | at most one active, non-CANCELLED document per type; counter equals earlier value plus committed documents of that type. No "distinct numbers" assertion; no gap-free claim. A loser's ledger outcome exists only after T030.7 | T030.7, T037 |
| E2E-05 | Explicit bulk retry of a FAILED document | MANDATORY | resubmit; `REQUEUED`, 202; ignored options reported; the loser of two concurrent retries `IN_PROGRESS` | snapshot refreshed for an unsynced bulk document; number and template version kept | T038, T040 |
| E2E-06a | Uncertain item commit, finalization succeeds | MANDATORY | each affected item shows its recorded outcome, or `UNRESOLVED` if nothing was recorded; **no `UNKNOWN`**; 200 unless another item is queued | request `CLOSED_WITH_UNRESOLVED` if any `UNRESOLVED`; the item's effects and ledger outcome are all committed or none are | T030.8, T030.9 |
| E2E-06b | Finalization fails, request stays `OPEN` | MANDATORY; fault mechanism UNKNOWN | the item shows `UNKNOWN`; 202; `requestId` returned | ledger item stays `PENDING`; request `OPEN`; the response never claims success or rejection | T030.8, T030.9 |
| E2E-06c | Acceptance uncertain | MANDATORY | 503 with the "unknown" message | no claim of acceptance or rejection | T030.4 (done) |
| E2E-07a-1 | Failure after acceptance commits, before any item runs | MANDATORY; mechanism UNKNOWN | request `OPEN`, all items `PENDING`, no documents, no outbox rows | common 07a assertions | acceptance tests exist |
| E2E-07a-2 | Failure between items | MANDATORY; mechanism UNKNOWN | recorded items keep their documents and outcomes; the rest stay `PENDING`; after a resubmission the first group is reported existing (or `REQUEUED` if FAILED) and the rest are created | common 07a assertions | T030.9 |
| E2E-07a-3 | Failure inside an item transaction, before its commit | MANDATORY; mechanism UNKNOWN | the item transaction is atomic: document, selections, snapshot, outbox, counter and ledger outcome are all committed or none are; the ledger outcome never exists without its document | common 07a assertions | X5 and protocol PostgreSQL tests |
| E2E-07a-4 | Finalization fails after the last item | MANDATORY; mechanism UNKNOWN | request stays `OPEN`; items keep recorded outcomes; the request's status and `finalizedAt` unchanged | common 07a assertions | T030.8 |
| E2E-07b | Passive recovery finalizes the request | CONDITIONAL on `DEC-PASSIVE-RECOVERY` | UNKNOWN | UNKNOWN | T053 |
| E2E-08a | Document-level discovery after a lost response | MANDATORY | `GET` lists the shipment's documents; resubmission reports existing items | second ledger request; no second active document | T034, T039 |
| E2E-08b-1 | Exact retrieval by a known `requestId` (R1) | MANDATORY once R1 is implemented; the release dependency is OPEN until then | recorded request and item state returned; unknown or not-permitted id per the owner's decision (UNKNOWN); the read writes nothing | request and item rows unchanged by the read | T051 |
| E2E-08b-2 | Candidate list after a lost response (R2) | CONDITIONAL on R2 confirmation | two requests accepted close together are **both** listed, with no claim that either is the original; each candidate is readable through R1; an empty result is asserted to prove nothing | **Preconditions: both candidate requests are within the configured retention window and the configured row bound, and both satisfy the caller filter.** Without all three, the scenario is invalid, not failed. | T051 |
| E2E-09 | Manual-generation regression | MANDATORY | manual then bulk, and the reverse; links and government files unchanged | no deadlock error | T036, T044, T045 |
| E2E-10 | Retrieval and document access | MANDATORY | 200 with `Cache-Control: no-store`; 403 without the authorities; generic failure reason | no data in errors; document-download statuses follow the existing manual rules (exact body shape UNKNOWN) | T034 |
| E2E-11 | Cache freshness | MANDATORY | `GET` current while the ordinary shipment view may be stale | the read writes nothing | T049 |
| E2E-12 | Seed role matrix (U1) | MANDATORY | SALES, DOCUMENTATION, LOGISTICS, MANAGEMENT refused; ADMINISTRATOR accepted | no grant changed | T032 |

**Common E2E-07a assertions** (after any failure boundary, and after a resubmission where the scenario includes one):
1. **No duplicate active documents**: at most one active, non-CANCELLED document per shipment and type.
2. **No unsafe repeated committed side effects**: each document has exactly as many committed outbox rows as committed
   attempts (one for creation, plus one per committed requeue); no committed document, selection, snapshot or outbox row
   exists without its owning committed transaction.
3. **Correct counter behavior**: `current_sequence` equals its earlier value plus the number of documents of that type
   that committed. No gap-free claim.
4. **Recorded outcomes preserved**: every ledger item that had a recorded outcome before the failure or resubmission
   still has the same state, reason and document; the original request is not modified by a resubmission (V33 triggers
   refuse updates of terminal rows).

**Not asserted**: that generation is never invoked again, or that no message is redelivered. A resubmission can
legitimately create a document or requeue a FAILED one, and redelivery of an existing message is existing consumer
behavior (T042, T045). The only related guarantee is at T030.8 level: the finalizer and recovery code never call the
executor.

**Feasibility note**: an in-process API-level test cannot kill the JVM. Each 07a boundary uses a simulated fault whose
mechanism is UNKNOWN. Where the harness cannot inject at a boundary, the cover is the lower-level test named in the last
column, recorded as covered below E2E level.
