# Architecture and decision register — Almanara EDMS backend

Version 1.1, 2026-10-30 (1.0: 2026-10-19). Describes the committed `main` at `5f7a242` (RECORDED: the session-start
repository snapshot and the owner's instruction; not independently verified in this phase); local uncommitted changes
present at that snapshot are not described. Version 1.0 described `cc32464` plus uncommitted work. Complements the older
[system architecture](system-architecture.md) page (module layering and package structure as of 2026-10-19; not
re-checked). Status legend: [documentation index](../DOCUMENTATION-INDEX.md#status-legend).

## 1. Component view

```mermaid
flowchart LR
    client["Client application<br/>(not in this repository)"] -->|HTTPS, JWT bearer| api
    subgraph app[EDMS backend - one Spring Boot process]
        api[REST controllers<br/>/api/v1, 395 endpoint mappings<br/>method security]
        svc[Services<br/>AbstractCrudService and domain services]
        eng[Document engine<br/>POI Excel/Word, OpenHTMLToPDF]
        outbox[Outbox publisher<br/>fast-path pool + 5 s poller]
        cons[Consumers<br/>generation, email delivery, legacy email]
        api --> svc --> eng
        svc --> outbox
    end
    svc --> pg[(PostgreSQL 16<br/>schema edms, Flyway V1-V32, V34)]
    outbox --> pg
    api --> redis[(Redis<br/>cache, token blacklist, throttling)]
    svc --> redis
    outbox -->|publisher confirms| mq[[RabbitMQ<br/>document, email.delivery, email queues + DLQs]]
    mq --> cons
    cons --> eng
    cons --> pg
    eng --> lo[LibreOffice soffice<br/>Office to PDF]
    svc --> r2[(Cloudflare R2<br/>S3 API)]
    cons --> r2
    cons --> msgraph[Microsoft Graph<br/>mail]
```

v1.1: two node labels changed (endpoint mappings; Flyway V1-V32, V34). The diagram is **NOT RENDER-CHECKED** after
this change (no Mermaid tool is available locally). "395 endpoint mappings" counts concrete-controller mapping
declarations; the effective runtime route count has not been independently established.

Status: VI (read from source and configuration); each edge is exercised by the tests named in the
[feature inventory](../traceability/feature-inventory.md), except live R2 and live Graph (mocked in tests, UK).

## 2. Deployment view (as described by the repository)

```mermaid
flowchart TB
    subgraph host[Docker host]
        appc[edms-app<br/>eclipse-temurin 21 JRE + LibreOffice<br/>:8080]
        pgc[(edms-postgres<br/>postgres:16-alpine<br/>:5432)]
        rc[(edms-redis<br/>redis:7-alpine<br/>:6379)]
        mqc[[edms-rabbitmq<br/>rabbitmq:4.0-management<br/>:5672 / :15672]]
    end
    appc --> pgc & rc & mqc
    appc --> r2[(Cloudflare R2)]
    appc --> msgraph[Microsoft Graph]
```

Status: OBS (compose files). The base compose publishes the datastore ports on all interfaces; the production
invocation is unresolved (BR-010). Image builds skip tests (`-DskipTests`); the image is not reproducible (floating
base tags, unpinned apt packages; Spec 011 O3).

## 3. Runtime flows

### 3.1 Document generation (manual) — VT

```mermaid
sequenceDiagram
    participant C as Client
    participant A as DocumentGenerationController
    participant DB as PostgreSQL
    participant O as Outbox publisher
    participant Q as RabbitMQ
    participant W as Generation consumer
    participant S as R2
    C->>A: POST /documents/generate
    A->>DB: create DRAFT (number, template), selections, PROCESSING, outbox row (one transaction)
    A-->>C: 202 queued
    DB-->>O: after commit: hand id to fast-path pool
    O->>Q: publish, wait for confirm, mark SENT
    Note over O,Q: poller (5 s) publishes anything the fast path missed
    Q->>W: generation message (attempt n)
    W->>DB: check status PROCESSING and attempt n, else ignore
    W->>S: render (and PDF), stamp signature, upload under per-attempt key
    W->>DB: COMPLETED (+ financial document for invoices/payslips)
```

### 3.2 Email delivery — VT (provider mocked)

`POST /emails` → email QUEUED + recipients + attachment snapshots + EMAIL outbox row in one transaction → 202 → outbox
publishes to `edms.email.delivery.queue` → worker claims QUEUED→PROCESSING → reads attachments from R2 → sends via
Graph → SENT; failure: release and retry, then FAILED + DLQ; crash: recovery after the 30-minute lease.

### 3.3 Shipment bulk generation (Spec 011) — VT

Method security → strict table check (403/404) → bulk limiter (503) → for each item, in its own `REQUIRES_NEW`
transaction with `SET LOCAL lock_timeout/statement_timeout`: lock numbering counter then shipment, duplicate re-check,
create/requeue, snapshot, outbox row, flush → classify COMMITTED / CONFIRMED_ROLLBACK / UNCERTAIN → item outcome.
Contract: `specs/011-shipment-document-auto-generation/spec.md`.

## 4. Architecture decisions (durable records)

Format: decision, status and authority, rationale, alternatives rejected, consequences, verification. Authority:
**ESTABLISHED** = present in the code base before Spec 011 and visible in its structure; **OWNER** = decided by the
owner (recorded in `specs/011-…/decisions.md`); **DELEGATED** = decided by the engineering session under the owner's
directive (recorded there, overturnable by the owner). The full, append-only Spec 011 register is
`specs/011-shipment-document-auto-generation/decisions.md`; this section does not replace it.

| ID | Decision | Authority | Rationale | Alternatives rejected | Consequences | Verification |
|---|---|---|---|---|---|---|
| ADR-01 | Modular monolith, one Maven module, package per business area | ESTABLISHED | one deployable for a small team; module boundaries in packages | microservices | shared database and transactions; cross-module calls are in-process | source tree |
| ADR-02 | Generic CRUD stack (BaseEntity, AbstractCrudService, AbstractCrudController) with whitelisted filters, soft delete and purge | ESTABLISHED | uniform behaviour for 24+ reference resources | per-resource hand-written controllers | every resource has the same 7 endpoints; behaviour differences live in services | GenericSpecificationBuilderTest |
| ADR-03 | Deny by default: base handlers `denyAll()`, each controller declares its permission | ESTABLISHED (F1) | a forgotten override is denied, not open | central URL rules | needs a guard test; unseeded permission names are detected by PermissionCatalogueConsistencyPostgresTest (DOC-GAP-01) | ControllerAuthorizationGuardTest |
| ADR-04 | Stateless JWT access tokens + rotated, hashed refresh tokens with reuse detection; Redis blacklist | ESTABLISHED (spec 007/008 era) | revocable sessions without server sessions | server sessions; long-lived JWT | corrected in v1.1: Redis is required for authenticated requests (the access-token blacklist check fails closed, 503); sign-in throttling is skipped when Redis fails; refresh tokens are stored in the database (SRS FR-SEC-07; source VERIFIED) | auth tests |
| ADR-05 | Transactional outbox for every asynchronous message | ESTABLISHED | no lost or phantom messages across DB and broker | publish inside the transaction; broker-only | at-least-once delivery; consumers must be idempotent | outbox tests |
| ADR-06 | Flyway-only schema; validate on migrate; Hibernate `validate`/`none` | ESTABLISHED | reproducible schema, checksum protection | Hibernate auto DDL | migrations are immutable once applied | FlywayValidationPolicyConfigTest |
| ADR-07 | Deployed migration chain pinned at V32 (`spring.flyway.target=32`), V33 parked in place | SUPERSEDED by ADR-17 (2026-10-25); was OWNER (D-A, DEC-10) | keep the parked ledger off every non-disposable database | moving the file, ignore patterns, resource exclusion | V34+ is blocked until the target is reviewed (guard test) | FlywayTargetGuardTest, FlywayTargetPostgresTest |
| ADR-08 | Bulk generation: one transaction per item observed by `BulkTransactionRunner` (COMMITTED / CONFIRMED_ROLLBACK / UNCERTAIN); an uncertain commit is never reported as queued | OWNER (DEC-03, DEC-14) | partial success without lying about outcomes | one transaction for the request | more transactions; reconciliation read for uncertain items | S-02b, S-05..S-07 tests |
| ADR-09 | AUD-27: after-commit publish handed to a bounded pool (2 threads, queue 500); drop → poller | DELEGATED (decisions 21) | the committing thread held a second connection during broker confirmation; pool exhaustion measured (M-01) | shorter confirm wait only; bulk-only deferral; bigger pool; poller only | fast publish is asynchronous; ≤ 2 publish connections | M-01b, OutboxFastPathAsyncTest, mutants M1 |
| ADR-10 | DEC-08b: 4 concurrent bulk requests per instance, 503 + `Retry-After: 5` | DELEGATED | bound connection use (4 + 2 + 1 poller of a 10-pool) | 429; waiting queue; no limit | clients must retry on 503; per instance | BulkRequestLimiterTest, controller 503 tests |
| ADR-11 | DEC-08b: item `lock_timeout` 5 s, `statement_timeout` 15 s (`SET LOCAL`), lock < statement enforced | DELEGATED | bounded waits with 10x headroom over measured lock waits; transaction-scoped | session-wide or production-wide timeouts (BR-040(b) stays deferred) | 55P03 → retryable; 57014 → not retryable | ShipmentBulkItemBoundsPostgresTest, mutants M2/M3 |
| ADR-12 | DEC-08b: flush before reporting a queued item | DELEGATED | a fault on a deferred write fails inside the body (classified) instead of at commit (uncertain) | rely on commit-time flush | outbox and audit inserts happen before commit | anOutboxInsertRefused… test, mutant M4 |
| ADR-13 | DEC-08b: confirm wait unchanged at 5 s; no request deadline in v1 | DELEGATED | off the request thread after ADR-09; a deadline needs a new outcome code | shorter wait (more late-confirm duplicates); deadline | request duration not bounded by a fixed figure (per-statement bounds) | decisions 21 |
| ADR-14 | D-G: strict check and table resolution are two reads (accepted limitation) | DELEGATED (decisions 20) | narrow race, read authority only | derive the check from resolved tables | recorded limitation | — |
| ADR-15 | D-I: wording of `TYPE_NOT_FOUND` and create-path deactivated shipment | DELEGATED (decisions 20) | spec wording only, no behaviour change | — | — | spec OUT-R |
| ADR-16 | D-H: no contract change for re-saving a selection that holds a deactivated type | DELEGATED; confirmed under the 2026-10-20 delegation (decisions 22.2; the owner may overturn) | keeps the published "1-50 distinct active types" rule | allow keeping an already-saved inactive type | the client removes the type first | ShipmentDocumentSelectionServiceTest |
| ADR-17 | No Flyway target pin; V33 parked outside `classpath:db/migration` in `specs/012-bulk-generation-ledger/parked-c7/`, not applied; future Ledger migrations recreated or revised under a separately approved scope | OWNER (Spec 011 §31 BC-D1, BC-D3, BC-D4; 2026-10-25) | the pin existed to keep the parked V33 unapplied (D-A); with the Ledger out of scope and V33 off the classpath that reason no longer holds, and while a target is set, migrations versioned above it are not applied until the target is changed | keep the pin; delete V33 | when Flyway is enabled and startup reaches the migration step, pending migrations discovered at `classpath:db/migration` may be applied to the connected database, so starting the application against a non-disposable database can change it; expected from the configuration (`validate-on-migrate=true`, `ignore-migration-patterns=*:future`, asserted by FlywayValidationPolicyConfigTest) and Flyway's and Spring Boot's documented behaviour, not verified by a test: non-ignored validation errors and failed migrations make startup fail, and `*:future` applied migrations are ignored by validation (INFERENCE); `migrate` does not roll back applied migrations and the project has no undo scripts | FlywayTargetGuardTest, FlywayTargetPostgresTest, FlywayValidationPolicyConfigTest |

Spec 015 decisions (document numbering and download file names): see
[`specs/015-numbering-and-download-filenames/decisions.md`](../../specs/015-numbering-and-download-filenames/decisions.md)
§3 (D15-*). They are not copied here; that record is authoritative.

### 4.1 Decisions taken under the 2026-10-20 delegation, and what stays with the owner

| Item | State | Evidence |
|---|---|---|
| D-E2 / PC-D4 | DELEGATED: option (a), C-A (BR-033 `pom.xml` pins) committed first by the owner | `specs/011-…/decisions.md` 22.2, `execution-plan.md` 13.1 |
| PC-D3..PC-D9 | DELEGATED: adopted as the gate design; owner touchpoints (committing C-A, file-list review incl. X, worktree authorization) stay owner actions | `decisions.md` 22.2; `execution-plan.md` 13, 13.10, 13.11 |
| D-H | DELEGATED: confirmed (ADR-16) | `decisions.md` 22.2 |
| DEC-08b numbers | DELEGATED: confirmed (ADR-10..13) with the DEC-08b-R revisit criteria | `decisions.md` 21, 22.2 |
| B-02 amendment | DELEGATED: approved, plus group C-11 | `execution-plan.md` 18.7b, 19.4 |
| Acceptance rows | DELEGATED ACCEPTANCE under the user's written delegation (decisions 23.2 AP-1; not the owner's signature, revocable) | `evidence.md` ninth-session acceptance record |
| OPDB-1 | named operator's read-only V31/V33 checks | `operator-handoff-db-status.md` |
| DOC-GAP-01 (generated documents), 02, 04, 12 | DELEGATED, final (decisions 23 DL-11..DL-14): closed / deferred / MANAGEMENT not HR-assignable | [gap register](../traceability/traceability-matrices.md#5-gaps-to-follow-up-actions) |
