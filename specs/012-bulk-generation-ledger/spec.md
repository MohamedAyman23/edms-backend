# Spec 012 — Bulk-generation request ledger (C-7): milestone 1.1 impact assessment

**Status update (2026-10-25):** DEFERRED — the Ledger is out of scope for the current system version (Spec 011 §31 BC-D1, BC-D4). This assessment is kept for a future developer; gate 1.2 was not held.

**Status (2026-10-22):** assessment prepared for owner review. Read-only; not accepted. Gate 1.2 has not been held.
DEC-01 is **not** reopened: best-effort duplicate prevention without a durable request ledger remains the decided v1
behavior (Spec 011 DEC-01). This document neither chooses to implement the ledger nor to retire it (Spec 011 O-02).
Nothing here authorizes implementation, a migration, a Flyway target change, database access or a test run.

Decisions and gate items: [decisions.md](decisions.md). Roadmap: `specs/000-project-roadmap/roadmap.md` milestones
1.1 to 1.4, sections 4.1.2 and 4.1.3. "Ledger" means the C-7 bulk-generation request ledger, not a financial ledger
(roadmap RM-D1).

## 1. Purpose and scope of milestone 1.1

Answer the eight questions of roadmap section 4.1.2 for the parked C-7 ledger, building on the existing records instead
of repeating them, so that the owner can hold gate 1.2.

Sources read in full for this assessment: `V33__create_bulk_generation_ledger.sql`; `BulkGenerationLedger`,
`BulkAcceptanceService`, `BulkItemProtocol` (parked); `ShipmentBulkGenerationService`, `ShipmentBulkItemExecutor`,
`BulkTransactionRunner` (committed v1 path); archived Spec 011 `plan.md` Amendment A and Amendment B
(`specs/011-shipment-document-auto-generation/archive/2026-10-15-pre-rebuild/plan.md` lines 226-1968); Spec 011
`final-plan.md` sections 5 and 13; Spec 011 `decisions.md` DEC-01 to DEC-15, DB-1, D-A, DEV-D3, DEV-D3a and ENV-D1. Other
files were consulted only for single facts, each cited where used.

Evidence labels:

| Label | Meaning here |
|---|---|
| VERIFIED (source read) | read in the working tree on 2026-10-22 at HEAD `eefc5502ac32684267390c9a7068b744bc85aa2c`; source-level only, nothing executed |
| RECORDED | stated by an existing evidence or decision record; not re-checked |
| INFERENCE | reasoned from source or records; not checked directly |
| UNVERIFIED-ENV | needs a database, Docker or a deployment environment; not available to this read-only milestone |

## 2. Baseline state

| Fact | Label |
|---|---|
| Branch `main`, HEAD `eefc550`, 0 staged, 73 status entries before this milestone created `specs/012-bulk-generation-ledger/` | VERIFIED (`git status`, 2026-10-22) |
| The 15 parked C-7 files are present, untracked, and their Git blob ids equal the 15 ids in `D:\AlmanaraEDMS\spec011-evidence\tools\X.blobs` | VERIFIED (`git hash-object`, no write) |
| No committed code references `BulkGenerationLedger`, `BulkAcceptanceService` or `BulkItemProtocol` | VERIFIED (`git grep` at HEAD) |
| `spring.flyway.target=32` in `application.properties:40` only; no profile overrides it | VERIFIED (source read) |
| The three parked main classes are Spring beans (`@Component`/`@Service`) under `src/main`, so any build of this working tree compiles them and creates them in the application context, although nothing calls them | VERIFIED (source read: annotations); that they compile and start is INFERENCE, supported only by the REPORTED Spec 013 R-2 regression run |
| `BulkTransactionRunner` (committed, `document/engine/ledger/`) is v1 code with no V33 dependency (Spec 011 DEC-13 APPROVED) | VERIFIED (source read), RECORDED (DEC-13) |
| The planned ledger pieces beyond the three parked classes do not exist: recorder and rollback resolver (T030.7), the T030.7a fixture, finalizer (T030.8), orchestrator wiring (T030.9), passive recovery, a request read by `requestId` | VERIFIED (search of `src`) |
| DEV database at V32, no V33 row (EV-R21-3); no other non-disposable database exists (ENV-D1) | RECORDED; current state UNVERIFIED-ENV |
| V33 has been applied only inside disposable Testcontainers databases (S-06, S-07 ran on chain V1-V33) | RECORDED (`final-plan.md` 13.2) |
| No separate Flyway database user is configured (no `spring.flyway.user` or equivalent in `src/main/resources` or the compose files) | VERIFIED (search) |

## 3. Answers to roadmap section 4.1.2

### Q1. What is implemented and what is missing

Implemented (parked, uncommitted; VERIFIED by source read):
- **Schema (V33):** three tables `bulk_generation_requests`, `bulk_generation_items`, `bulk_generation_events`; Policy S
  (plain values and snapshots, no foreign key to a business table); internal foreign keys `ON DELETE RESTRICT`; CHECK
  constraints for every state vocabulary; partial unique indexes (one outcome event per item, one acceptance and one
  final event per request); triggers: item write-once from `PENDING` (trigger 1), request write-once with a status
  derived from the item outcomes (trigger 3), append-only events, and refusal of DELETE and TRUNCATE on all three tables.
  The header calls them "guardrails, not tamper-proofing".
- **Persistence:** `BulkGenerationLedger`, JDBC only (`JdbcClient`, no `@Entity`), every write and lock asserting an active
  transaction: inserts, the worker gate (`FOR KEY SHARE` with a statement-scoped `lock_timeout`), conditional item
  outcome, finalizer lock (`FOR UPDATE`), `PENDING` to `UNRESOLVED`, write-once close, fresh reads.
- **Acceptance:** `BulkAcceptanceService` persists request, items (positions 1..n, `CREATE` or `DOCUMENT` target) and the
  acceptance event in one `BulkTransactionRunner` transaction, then runs the caller's `afterCommit` Runnable in the same
  thread. Mapping: 400 for invalid input, an empty list, a duplicate document type or an unknown `DOCUMENT` target; 503
  for a transient rollback; 500 otherwise; 503 with a "neither accepted nor rejected" message for an uncertain outcome.
  It states that `requestId` is not an idempotency key.
- **Item protocol:** `BulkItemProtocol` runs gate, item recheck, the executor body and the conditional outcome plus event
  in one runner transaction, returning `RECORDED`, `GATE_CLOSED`, `GATE_UNAVAILABLE`, `ITEM_NOT_PENDING` or `UNKNOWN`.
  Its own comment says a confirmed rollback is treated as `UNKNOWN` "until the recorder exists (T030.7)".
- **Tests:** 11 parked test classes, 125 test annotations in total (section 3, Q7).

Missing (VERIFIED absent, see section 2): the recorder and rollback resolver, the finalizer, passive recovery, any
caller in the orchestrator or controllers, the response contract (`requestId`, `UNKNOWN`, `UNRESOLVED`; the committed
`BulkItemOutcome` has only `QUEUED`, `REQUEUED`, `IN_PROGRESS`, `ALREADY_EXISTS`, `REJECTED`, `FAILED_TO_QUEUE`), a
read of a request by id (#7), API or authorization for such a read, and a restricted application database role.

By area: schema present (parked); entities none by design (JDBC); services partial (acceptance and item protocol only);
persistence present; APIs absent; authorization unchanged and no ledger-specific rule exists; idempotency deliberately
absent (archived LDG-01); concurrency designed (gate, `FOR UPDATE` finalizer) and partly tested in parked PostgreSQL tests
(RECORDED, not run here); failure handling partial (Case 2 recording missing); tests present but parked.

### Q2. Effect on `spring.flyway.target=32`

- With the pin, Flyway never applies V33; the dev application starts and validates with V33 present in the tree
  (RECORDED: DEV-D2, EV-DEV-*).
- The committed `FlywayTargetGuardTest` fails closed on any migration above 32 other than the parked V33 (VERIFIED, file
  header). The committed `V1ChainPostgres` test support pins disposable databases to target 32 (VERIFIED).
- A ledger in any form needs the target raised (to 33 or to the successor's version) or removed; D-A item 3 keeps the
  pin until Spec 011 is complete and migration and release safety are verified (RECORDED). The guard test and the chain
  support must change with it. Retirement (O-02) needs no target change; whether the pin is then removed is D-A's
  separate question. Neither path is chosen here.

### Q3. Schema objects of V33 and relation to V29-V32

- Objects: the three tables of Q1; three trigger functions (plain, not `SECURITY DEFINER`,
  `search_path = edms, pg_catalog`); eight triggers (item update guard, request update guard, events update-or-delete
  refusal, request and item delete refusals, three truncate refusals); four indexes, two of them partial unique
  (VERIFIED).
- V33 only creates objects. It alters no existing table and references no business table, so it neither depends on nor
  changes V29-V32 (`document_types.shipment_default`, `shipment_document_selections`, shipment custom values,
  `generated_documents.bulk_generated`) (VERIFIED). Column lengths match the business columns they snapshot:
  `shipment_number` 50, `type_code` 20, `type_name` 100 (V1, and `DocumentType` 20/100), `document_number` 50 (VERIFIED,
  V1 and entity). `requested_by_name` (100) snapshots `users.username` (50) by the archived contract (A.4, B.0.2).
- `position` CHECK 1..50 matches Spec 011 A6 and `MAX_ITEMS = 50` (VERIFIED).

### Q4. Compatibility of existing database histories

- DEV: at V32 with no V33 row (RECORDED). V33 applies forward from V32 as pure creation (VERIFIED: DDL content; whether it
  applies cleanly is UNVERIFIED-ENV, archived schema test SCH-10).
- No other non-disposable database exists (RECORDED, ENV-D1). Disposable test databases at V33 are discarded.
- Because V33 has never been applied to a non-disposable database (RECORDED), it could still be revised in place without
  a Flyway checksum conflict; INFERENCE, to be confirmed by inspecting DEV before any change (UNVERIFIED-ENV).
  `FlywayTargetAlreadyAtV33ParkedPostgresTest` (parked) characterizes the case of a database already at V33 with
  target 32; it was not run.

### Q5. Is a database reset or rebuild technically necessary

- No reset is technically required by V33: it is additive from V32 (VERIFIED: content) and DEV is recorded at V32
  (RECORDED). This is not inferred from V33 being unapplied; it follows from what V33 does.
- Alternatives that need no reset: apply V33 (or a revised V33 or a successor) forward from V32 under a separate
  authorization; or retire it (O-02), which leaves DEV untouched.
- Consequence once applied: ledger rows cannot be removed by DELETE or TRUNCATE (triggers), so a later dev reset or a
  ledger removal needs DDL by the object owner, for example dropping the tables or disabling the triggers (VERIFIED: trigger
  content; DEV-D3 says the same). DB-1 permits planning a rebuild but no destructive command without approval
  (RECORDED). The current DEV contents are UNVERIFIED-ENV.

### Q6. Deployment, rollback, compatibility and data integrity

- **Deployment:** no deployment target exists (ENV-D1, RECORDED). Release questions are therefore future gates.
- **Rollback:** after V33 is applied there is no down-migration; reverting means owner DDL. The triggers block any
  application-level cleanup (VERIFIED).
- **Application compatibility:** with the ledger wired, the bulk POST contract changes (`requestId`, response-only
  `UNKNOWN`, durable `UNRESOLVED`, a different 202/200 rule and `retryable` rule; archived B.0.8). These conflict with
  decided Spec 011 rules DEC-02 and DEC-14 (see decisions.md G-7, G-8). Manual generation and `/requeue` are designed to
  stay unchanged (archived A.1, B.9 regression guard; INFERENCE until tested).
- **Later columns:** trigger 1 refuses any change to a terminal item, so a later migration cannot backfill new columns on
  existing items by `UPDATE` without replacing the trigger function or disabling it as owner; the archived alternative is
  nullable columns read as a default (B.0.9). This applies to the deferred retry-chain columns and equally to any future
  tenant column (section 4, SaaS).
- **Integrity:** the guarantees are guardrails only. The application and Flyway use the same database user (VERIFIED: no
  separate user configured), which owns the objects and can disable or drop the triggers or truncate; a restricted
  application role is a separate deployment-hardening task (archived B.0.3, B.4). Cross-table agreement of event and item
  state rests on application code and tests, not constraints (archived B.0.3).

### Q7. Files that must change, and parked files that stay untouched

If the ledger is implemented (INFERENCE from the source read and archived B.0.10, B.0.14; exact scope belongs to 1.3):
- Change: `ShipmentBulkGenerationService` (acceptance, per-item protocol, finalization, fresh-read response, the request
  audit moving to the finalizer), `ShipmentBulkGenerationController` and `ShipmentBulkRetryFailedController` (202/200
  rule, `requestId`), the bulk DTOs and `BulkItemOutcome`, `application.properties` (target), `FlywayTargetGuardTest`,
  `V1ChainPostgres` and the committed tests that pin V32 or assert v1 response semantics (`ShipmentBulkGeneration*Test`,
  `ShipmentBulkItemExecutor*Test`, the `retryable` assertions listed in archived B.0.10).
- Add: recorder and resolver (T030.7), the T030.7a full-context fixture, finalizer (T030.8), passive recovery, a request
  read endpoint (#7), and their tests.
- Possibly change parked files: V33 itself if gate 1.2 chooses DEC-04 option B or another schema revision; that is a
  change to a C-7 file and needs explicit authorization.
- `ShipmentBulkItemExecutor` can stay as the body: `BulkItemProtocol` takes the gate before running it, and the executor's
  `SET LOCAL` timeouts follow the gate (VERIFIED: call order in source; behavior UNVERIFIED-ENV).

If the ledger is retired (O-02): remove the 15 C-7 files under a separate removal task; the committed guard test, the
chain support and `BulkManualLockOrderPostgresTest` (which references the V1-V33 chain; `final-plan.md` section 5 marks it
ADAPT) would need review (INFERENCE).

Parked tests (VERIFIED: annotation counts; Docker need from `@Testcontainers`/`disabledWithoutDocker`):

| Class | Tests | Needs Docker |
|---|---|---|
| `BulkGenerationLedgerPostgresTest` | 16 | yes |
| `BulkGenerationLedgerSchemaPostgresTest` | 34 | yes |
| `BulkAcceptancePostgresTest` | 4 | yes |
| `BulkAcceptanceServiceTest` | 9 | no |
| `BulkAcceptanceUncertainOutcomeTest` | 4 | no |
| `BulkItemProtocolPostgresTest` | 13 | yes |
| `BulkItemProtocolTest` | 16 | no |
| `evidence/BulkItemProtocolApplicationPathPostgresTest` | 7 | yes |
| `evidence/BulkItemProtocolGateLockOrderPostgresTest` | 2 | yes |
| `evidence/GateProtocolScratchPostgresTest` | 18 | yes |
| `migration/FlywayTargetAlreadyAtV33ParkedPostgresTest` | 2 | yes |

Total 125 (29 without Docker). `final-plan.md` section 5 records one more test for each PostgreSQL class; INFERENCE: that
count also matched `@Testcontainers`. None of these tests was run for this assessment; their current pass state is
unknown (not evidence either way).

Parked files stay untouched in every case until gate 1.2 and a separate authorization name them.

### Q8. Design decisions that still need the owner

Listed with their options in [decisions.md](decisions.md) section 3 (gate 1.2 items G-1 to G-17). The first is the
scope decision (G-1: keep DEC-01 with retirement or continued parking, or reopen DEC-01 for a durable ledger); most
others apply only if DEC-01 is reopened.

## 4. Topic coverage

| Topic | Where answered |
|---|---|
| Unresolved scope; durable request identity | Q1, Q8; decisions G-1, G-2; identity is server-issued, not an idempotency key (archived LDG-01, A.6.3); a lost acceptance response stays unsolved (archived A.10 C5; G-11) |
| DEC-02, DEC-03 (with DEC-14), DEC-04 | Q6; decisions G-6, G-7, G-8 |
| Retry semantics | v1 retry-all (DEC-12) re-runs FAILED documents by DUP and fits `target_mode = DOCUMENT` (VERIFIED); the archived Amendment B retry chains need a later migration (B.0.9) and are out of 1.3 unless the owner includes them (G-12) |
| Migration and version compatibility | Q2, Q3, Q4, Q5; G-9 |
| Retention and purge | Q5, Q6; DEC-06 conditional; archived B.0.13 defers purge; V33 has no purge path; G-10 |
| Audit and integrity | Q6; request audit currently written by the orchestrator (`BULK_DOCUMENT_GENERATION`, best effort) would move to the finalizer, which must fail on a serialization failure (archived B.0.7); finalizer audit guard #8 unverified; G-13, G-14 |
| Integration points | Q7; orchestrator, controllers, DTOs, executor as body, runner, `BulkFailureClassifier` (committed), outbox unchanged; `requested_by_id` needs the user id while v1 holds only the username (`authentication.getName()`, VERIFIED) |
| Parked-test disposition | Q7; G-15 |
| SaaS | section 5 below; G-16 |

Contract differences between the committed v1 path and the parked acceptance (VERIFIED by source read): v1 rejects an
unknown document type per item (`REJECTED`/`TYPE_NOT_FOUND`, no type code); the parked acceptance requires a non-blank
type code and name for every item (400 otherwise). v1 processes every listed item, including a repeated document type;
the parked acceptance rejects a repeated type with 400. v1 reports an uncertain commit as `FAILED_TO_QUEUE` /
`COMMIT_OUTCOME_UNCERTAIN`, `retryable = true` (DEC-14); the ledger design reports `UNKNOWN` (response-only) and resolves
the item to `UNRESOLVED`, never retryable (archived LDG-09, B.0.8).

## 5. Dependencies that affect Ledger sequencing

- **Core closure (roadmap 4):** blocked by 1.x; the checklist begins with Ledger correctness and migration compatibility.
  Either implementation or a decided retirement satisfies 1.x; this assessment does not choose (RECORDED: roadmap).
- **SaaS:** V33 has no tenant column by owner decision OD-12 ("No `tenant_id` in V33 without a concrete requirement",
  archived B.0.1 row 6, RECORDED); the constitution forbids speculative tenancy. SaaS design milestone 6.0 comes after
  the Ledger in the owner's sequence (RECORDED: roadmap section 3). Consequence (INFERENCE): a later tenancy requirement
  would meet the trigger-1 backfill constraint of Q6, so a nullable column or a trigger replacement would be needed.
  No tenant requirement is assumed here.
- **Monitoring:** no functional dependency. No ledger metrics are proposed while Monitoring is deferred (roadmap 2.2).
  Practical constraint: `application.properties` (the target line) also carries uncommitted Monitoring changes, so a 1.3
  change set needs path and hunk separation (Spec 011 DEC-09 precedent; VERIFIED: file is modified in the working tree).
- **Notification Center:** no recorded dependency (INFERENCE: notifications could later read request outcomes).
- **C-0 (roadmap 0.2):** independent.

## 6. Constraints and exclusions

- `spring.flyway.target=32` stays; V33 is not applied anywhere; no reset is inferred (roadmap 4.1.3).
- The 15 parked files are not modified, moved, deleted, staged or committed; `specs/011-*` is not edited.
- Excluded from milestone 1.1: implementation, test runs, builds, Docker, database access, migration, deployment, Git
  writes, and any change to existing files. Archived Amendment A/B is a design input; its owner approvals cover contract
  direction only and the document revision itself is unapproved (archived status block).

## 7. Open issues and the gate before implementation

- **Gate 1.2 (mandatory):** owner decisions G-1 to G-17 in decisions.md, recorded append-only. G-1 comes first.
- **If DEC-01 is reopened:** the archived evidence gates E1-E3 and T030.7a stay prerequisites for persisting
  `FAILED_TO_QUEUE` (archived B.9), the schema tests run against a disposable database before any approval to apply
  (archived B.0.13), and 1.3 needs its own scope approval; 1.4 (applying to DEV) needs a separate authorization naming the
  database and the operation (roadmap).
- **If DEC-01 stands:** the owner decides between continued parking and the separate O-02 retirement task.
- **Unanswerable without the environment:** current DEV state, whether the parked tests pass now, isolation level and
  locking behavior on PostgreSQL (archived G1-G7), the gateway timeout (DEC-08). All UNVERIFIED-ENV.
