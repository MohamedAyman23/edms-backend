# Spec 012 — Decision register (append-only; created 2026-10-22)

Status: milestone 1.1 assessment prepared for owner review ([spec.md](spec.md)). **No decision below is made by this
file.** Existing decisions are recorded as historical inputs and are not reopened or overwritten. DEC-01 is not
reopened. Gate 1.2 has not been held.

Labels: HISTORICAL — an existing record, linked, unchanged. PROPOSED / NOT APPROVED — an engineering proposal awaiting
the owner. OPEN — a gate 1.2 decision the owner must make. UNANSWERABLE-NOW — needs owner input or authorized
environment verification.

## 1. Historical inputs (HISTORICAL; not reopened)

Spec 011 `decisions.md` unless stated otherwise.

| ID | State as recorded | Relevance to the ledger |
|---|---|---|
| DEC-01 | DECIDED (2026-10-15): best-effort duplicate prevention for v1; no durable request ledger, no `requestId` | the scope decision; reopening it is G-1 |
| DEC-02 | DECIDED: HTTP 202 only when an item is `QUEUED` or `REQUEUED`, otherwise 200; no 207 | differs from the archived ledger rule (G-7) |
| DEC-03 | DECIDED: re-read persisted state after an uncertain commit; do not guess | wording settled by DEC-14 |
| DEC-04 | CLOSED by DEC-01: unknown type is a per-item `REJECTED`/`TYPE_NOT_FOUND`. Under a durable ledger it reopens: V33 `type_code`/`type_name` NOT NULL | G-6 |
| DEC-05 | DECIDED: seed grants for v1 (bulk POST ADMINISTRATOR-only) | unchanged by the ledger |
| DEC-06 | CLOSED by DEC-01 (no retention policy needed); OPEN if DEC-01 is reopened | G-10 |
| DEC-07 | DEFERRED: optional bulk unique index | independent |
| DEC-08 | DECIDED: measure before choosing timeouts; numbers open | `gateWait` would need a value (archived A.3: provisional 2 s, not validated) |
| DEC-09 | DECIDED: path-specific change separation before implementation | applies to any 1.3 change set (G-17) |
| DEC-10 | DECIDED: V33 and the ledger stay parked; not deleted or moved | current state |
| DEC-12, DEC-15 | APPROVED: retry-all of eligible failed documents, optional `{wantsPdf, signatureId}` | must be mapped onto the ledger if wired (G-12) |
| DEC-13 | APPROVED: reuse `BulkTransactionRunner` | the parked classes already use it |
| DEC-14 | APPROVED: an outcome still uncertain after the re-read is `FAILED_TO_QUEUE` / `COMMIT_OUTCOME_UNCERTAIN`, `retryable = true` | differs from the archived LDG-09 (G-8) |
| DB-1 | DECIDED (planning only): dev data may be lost; no destructive command before approval | a reset is not required by V33 (spec Q5) |
| D-A | APPROVED: `spring.flyway.target=32` only in `application.properties`; V33 parked; the pin is not removed until Spec 011 is complete and migration and release safety are verified | G-9 |
| DEV-D3, DEV-D3a | DEV-D3a (owner, 2026-10-21): V33 stays parked; target unchanged; DEC-01 and DEC-10 stand | current state |
| ENV-D1 | owner statement 2026-10-21: only the local DEV database exists | Q4, Q6 |
| P-1 (Policy S) | owner-approved architectural policy: plain values and snapshots, no foreign key to business tables | V33 follows it |
| L-00, O-02, P-01 | `tasks.md` / `final-plan.md`: L-00 re-plan from the archive if DEC-01 = durable identity; O-02 retire the ledger as a separate task; P-01 parked disposition after G-RELEASE | G-2, G-3 |
| Archived LDG-01..LDG-09, B.0.1 rows 1-20 | owner-approved **contract direction only**, inside an unapproved document revision (`archive/2026-10-15-pre-rebuild/plan.md`, Amendment B status block); feasibility EVIDENCE_REQUIRED (E1-E3) | design input if DEC-01 is reopened (G-2) |
| OD-12 (archived B.0.1 row 6) | no `tenant_id` in V33 without a concrete requirement | G-16 |
| RM-D1 (roadmap) | the Ledger is the C-7 bulk-generation request ledger | scope meaning |
| MON-D1 (Spec 013) | Spec 012 is the expected location for Ledger work | this spec |
| Owner sequencing (Spec 013 `decisions.md`, 2026-10-22) | Ledger first, then Notification Center, SaaS design 6.0, Monitoring | timing only; decides no ledger content |

## 2. Proposed (PROPOSED / NOT APPROVED)

| ID | Proposal | Reason |
|---|---|---|
| P012-1 | Hold G-1 alone first; ask G-2 to G-17 only for the path G-1 selects | most items exist only if DEC-01 is reopened |
| P012-2 | Whatever G-1 decides, change no parked file and no Flyway setting before the gate 1.2 record exists | DEC-10, D-A, roadmap 4.1.3 |
| P012-3 | If DEC-01 is reopened, take the archived B.0 core matrix and LDG-01..09 as the starting design (G-2) and re-plan from there (L-00) instead of a new design | it is the only reviewed design, V33 already implements it and 125 parked tests target it |
| P012-4 | If DEC-01 is reopened, keep the Amendment B retry chains out of the first implementation (G-12) | archived B.0.9 already defers them to a later migration |
| P012-5 | Before any 1.3 work, inspect DEV read-only to confirm V32 and no V33 row (under a separate authorization naming the database) | Q4 rests on a recorded, not current, state |

None of these chooses between implementing the ledger and retiring it.

## 3. Owner decisions required for gate 1.2 (OPEN)

| ID | Decision | Options (none chosen) | Applies |
|---|---|---|---|
| G-1 | Scope: keep DEC-01, or reopen it for a durable request ledger | (a) keep DEC-01 (BE); (b) reopen DEC-01 (durable request identity) | always; first |
| G-2 | Design basis | (a) archived Amendment A/B B.0 core matrix and LDG-01..09; (b) a new design under L-00 | if G-1 = (b) |
| G-3 | Disposition of the parked code | (a) stay parked (DEC-10) until P-01; (b) retire now under a separately authorized O-02 task | if G-1 = (a) |
| G-4 | A repeated document type within one request | (a) keep v1 behavior (each listed item processed); (b) adopt the parked 400 | if G-1 = (b) |
| G-5 | Finalization and passive recovery | finalization by the orchestrator after the last item, recovery as backstop (archived C4, B.0.7); values for #4 alerting and #6 stall threshold, interval, batch size | if G-1 = (b) |
| G-6 | DEC-04 unknown type | (A) leave V33 and keep unknown types out of the persisted list; (B) nullable snapshots (a V33 change or a successor); (C) reject the whole request with 400 (parked behavior) | if G-1 = (b) |
| G-7 | HTTP status | (a) keep DEC-02; (b) adopt archived B.0.8 (202 also for `PENDING` or `UNKNOWN`) | if G-1 = (b) |
| G-8 | Uncertain outcome and `retryable` | (a) keep DEC-14 (`FAILED_TO_QUEUE`, `retryable = true`); (b) adopt LDG-09 and B.0.8 (`UNKNOWN` response-only, `UNRESOLVED` durable and never retryable; `retryable` only for a recorded `TRANSIENT_DATABASE_CONFLICT`) | if G-1 = (b) |
| G-9 | Migration | revise the unapplied V33 in place or add a successor; when the target pin (D-A) is raised or removed; changes to `FlywayTargetGuardTest` and `V1ChainPostgres`; timing of 1.4 (DEV) | if G-1 = (b) |
| G-10 | Retention and purge (DEC-06) | (a) no purge for now (archived B.0.13; V33 refuses DELETE and TRUNCATE) with a later separately authorized mechanism; (b) a retention window and purge order before V33 is applied anywhere | if G-1 = (b) |
| G-11 | Request read and lost response | design of a read by `requestId` (#7: authority, bound, window, shape) and the lost-acceptance-response case (archived A.10 C5); both release prerequisites in the archive | if G-1 = (b) |
| G-12 | Retry scope | (a) map only the existing retry-all (DEC-12) onto ledger requests; (b) also the Amendment B retry endpoints and chains (later migration) | if G-1 = (b) |
| G-13 | Audit | request-level audit row written by the finalizer and failing finalization on a serialization failure (archived B.0.7), replacing the best-effort orchestrator entry; whether strict method #8 is needed after the guard is verified | if G-1 = (b) |
| G-14 | Integrity | (a) accept guardrail triggers with the shared application and Flyway user; (b) require a restricted application role before relying on them | if G-1 = (b) |
| G-15 | Parked tests and verification | which of the 125 parked tests are kept, adapted or retired; authorization of Docker-based runs (disposable containers only) for 1.3 evidence | both paths |
| G-16 | Tenancy | confirm OD-12 (no tenant column now); accept that a later tenancy requirement meets the trigger-1 backfill constraint (nullable column or trigger replacement) | if G-1 = (b) |
| G-17 | Change separation | how a 1.3 change set is separated from the uncommitted Monitoring and other work sharing files (`application.properties`), per DEC-09 | if G-1 = (b) or G-3 = (b) |

## 4. Not answerable now (UNANSWERABLE-NOW)

| Question | Needs |
|---|---|
| Current DEV Flyway history and whether any V33 object exists | read-only DEV inspection under a separate authorization (UNVERIFIED-ENV) |
| Whether the 125 parked tests pass against the current tree | an authorized run; 96 need Docker |
| Whether the parked beans start cleanly in the current application context | an authorized test or startup run |
| Isolation level, gate and finalizer locking on PostgreSQL (archived G1-G7), runner rollback-only detection (E1, E3), no surviving effect after rollback (E2, T030.7a) | authorized disposable-PostgreSQL runs |
| Gateway timeout and a validated `gateWait` | owner or measurement (DEC-08) |
| Retention window, reconciliation read authority and bounds, alerting and stall parameters | owner input (G-5, G-10, G-11) |

## 5. Status (2026-10-25, appended)
- Owner decisions (Spec 011 §31 BC-D1, BC-D4): the Ledger is out of scope for the current version and not implemented.
  The 15 former parked files stay in `parked-c7/` (relative paths kept; `SHA256SUMS.txt`); they are not deleted or
  relocated, not compiled, and not at `classpath:db/migration`. V33 is not restored and not applied; no database
  migration is run under these decisions.
- When Ledger work begins, its design is reviewed and its migrations are recreated or revised under a separately
  approved scope. The parked V33 and its tests are reference material, not an approved migration.
- O-02 (retirement) remains open (BC-D2). Sections 1-4 above remain as written; none of their OPEN items is decided
  here.
- Points a future scope would need to cover, at least (INFERENCE): a fresh read-only check of every database for a V33
  row and `bulk_generation_*` tables; the migration number; updates to `V1ChainPostgres.TARGET` and
  `FlywayTargetPostgresTest`; review of the parked tests that assume a V32 pin
  (`FlywayTargetAlreadyAtV33ParkedPostgresTest`).
