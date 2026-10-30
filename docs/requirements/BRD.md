# Business Requirements Document (BRD) — Almanara EDMS

| | |
|---|---|
| Product | Almanara Export Documentation Management System (EDMS), backend |
| Version of this document | 1.1, 2026-10-30 (1.0: 2026-10-19) |
| Basis | the committed `main` at `5f7a242` (RECORDED: the session-start repository snapshot and the owner's instruction; not independently verified in this phase), its seed data, the specs under `specs/` and the bug registry. Local uncommitted changes present at that snapshot (`docker-compose.yml`, `pom.xml`, untracked files) are not described. Version 1.0 described `cc32464` plus the then-uncommitted tree. **No business requirements document existed before**; requirements below are recovered from the system and marked with their evidence. |
| Changes in 1.1 | branding; BRL-07 format wording; new BRL-20, BRQ-14, AC-B09 (Spec 015); constraints on the migration chain, version scope and per-tenant numbering; Q-04, Q-07, Q-08 updated |
| Status legend | [documentation index](../DOCUMENTATION-INDEX.md#status-legend) |
| Related | [SRS](SRS.md), [feature inventory](../traceability/feature-inventory.md), [traceability](../traceability/traceability-matrices.md) |

> **How to read this BRD.** Every requirement states where its evidence comes from. "Inferred" means the requirement is
> deduced from what the system implements and has not been confirmed by the business owner; section 9 lists the
> questions only the owner can answer. Nothing here is a new commitment.

## 1. Business context and objectives

The system serves an agricultural export company (seed descriptions, product specification fields such as crop year,
moisture, purity, brix; seeded base currency EGP; numbering time zone Africa/Cairo). It replaces manual preparation of
export documents by holding the master data once and generating documents from templates.

| ID | Objective | Evidence | Status |
|---|---|---|---|
| OBJ-01 | Produce export and business documents (invoices, packing lists, certificates, HR letters) from maintained master data and company templates instead of by hand | document engine, template mapper, seeded HR document types, finance rules for COMMERCIAL_INVOICE / PROFORMA_INVOICE / PAYSLIP | inferred, VT |
| OBJ-02 | Generate the full document set of a shipment in one step, safely, with partial success and retry | Spec 011 (`specs/011-…/spec.md`) | requirement documented, VT |
| OBJ-03 | Keep one consistent register of parties, products and logistics references | 22 master-data modules | inferred, VI |
| OBJ-04 | Track sales and purchase orders and shipments with their containers and documents | order and shipment modules | inferred, VT |
| OBJ-05 | Control who may see and change what, per permission, with an audit trail | security and audit modules, specs 007/008 | inferred, VT |
| OBJ-06 | Send documents to customers by email from the system | email module, spec 006 | inferred, VT |
| OBJ-07 | Give management dashboards and a receivables view | reporting, finance summary | inferred, VI/VT |
| OBJ-08 | Hold basic HR records and issue HR letters | HR module, seeded HR document types | inferred, VT |

## 2. Stakeholders and actors

| Actor | Description | Seeded role (permissions) | Evidence |
|---|---|---|---|
| System administrator | sets up users, roles, settings; first account | ADMINISTRATOR (268, all) | V3 seed, `AuthService.register` |
| Documentation officer | maintains document types, templates, generates documents | DOCUMENTATION (38) | seed description |
| Sales | customers, orders, sales documents | SALES (17) | seed description ("quotations, sales contracts" are named but not implemented, see Q-04) |
| Logistics | shipments and logistics references | LOGISTICS (15) | seed description |
| Finance | currencies, banks, payment terms, finance views | FINANCE (37) | seed description |
| Management | read-only dashboards and reports | MANAGEMENT (48) | seed description |
| HR officer | employees, departments, positions | no dedicated role: the seed gives the HR write permissions (create, update, delete, terminate) to DOCUMENTATION and ADMINISTRATOR, and the HR read permissions to every seeded role | seed matrix |
| Employee with a login | any staff member created through HR with a login | an HR-assignable role | `EmployeeService` |
| Customer / external recipient | receives emailed documents; never logs in | — | email module |
| Operator (IT) | deploys and runs the system | — | Docker/compose files |
| Named database operator | performs read-only status checks on non-disposable databases (Spec 011 OPDB-1) | — | `specs/011-…/operator-handoff-db-status.md` |

## 3. Business processes (as implemented)

| ID | Process | Description | Features | Status |
|---|---|---|---|---|
| BP-01 | Access management | first administrator, users, roles, password reset, sign-in protection | FEAT-01..06 | VT |
| BP-02 | Master-data maintenance | create, change, soft-delete, restore view, purge reference data | FEAT-10..14 | VI (generic) |
| BP-03 | Order handling | sale/purchase orders with lines; create a customer with the first order | FEAT-15 | VT |
| BP-04 | Shipment handling | shipment with parties, ports, terms, carrier references, containers; status progression; government files | FEAT-16..19 | VT/VI |
| BP-05 | Document setup | document type, numbering scheme, template upload and mapping, publishing | FEAT-20, FEAT-21 | VT |
| BP-06 | Document production | select data, generate (optionally as PDF, signed), review, approve, issue, archive; regenerate or retry | FEAT-22..26 | VT |
| BP-07 | Shipment document set | defaults and per-shipment selection, custom values, bulk generation, retry, reconciliation | FEAT-27..32 | VT |
| BP-08 | Document distribution | queue an email with attached documents; delivery and recovery | FEAT-33, FEAT-34 | VT |
| BP-09 | HR administration | departments, positions, employees, logins, termination | FEAT-35, FEAT-36 | VT/VI |
| BP-10 | Finance overview | base currency, payment terms days, receivables recorded from invoices, ageing summary | FEAT-37 | VT |
| BP-11 | Oversight | audit trail, dashboards, reports, metrics | FEAT-07, FEAT-09, FEAT-38 | VT/VI |

## 4. Business rules

| ID | Rule | Evidence (code) | Status |
|---|---|---|---|
| BRL-01 | Self-registration is possible only to create the very first user, who becomes ADMINISTRATOR; afterwards it is refused | `AuthService.register` | VT |
| BRL-02 | Records are soft-deleted first; permanent removal (purge) is a separate, separately authorized action | `AbstractCrudController`, `*_PURGE` permissions | VI |
| BRL-03 | Every protected operation names its own permission: inherited CRUD handlers are denied unless overridden, and a structural test fails the build for any handler without a permission check | `AbstractCrudController` (`denyAll()`), ControllerAuthorizationGuardTest | VT |
| BRL-04 | A customer, supplier or freight forwarder email is unique among active records | V26-V28 partial unique indexes | VT |
| BRL-05 | Orders that are COMPLETED or CANCELLED cannot be modified | `OrderService.update` | VT |
| BRL-06 | A shipment moves PLANNED → CONFIRMED → IN_TRANSIT → ARRIVED → DELIVERED; it can be CANCELLED from any of the first four; DELIVERED and CANCELLED are final | `ShipmentService.validateStatusTransition` | VT |
| BRL-07 | A document is numbered automatically from its type's numbering scheme (prefix, padding, suffix, reset yearly/monthly/never, period in the Africa/Cairo time zone, compact format (created when no format is given) or, when explicitly chosen, the dashed format such as `CI-202610-00001` (Spec 015 FR-N03, D15-01)); a document type with inactive numbering cannot produce documents; a manually entered number must fit the type's scheme and be unused, is reserved once accepted, and is skipped by automatic numbering; issued numbers are never changed (Spec 015) | `NumberingService`, BR-012 | VT |
| BRL-08 | Only a PUBLISHED template version is used for generation; only Excel and Word templates can be generated | `TemplateVersion`, `DocumentGenerationController` | VT |
| BRL-09 | Document approval: COMPLETED → PENDING_APPROVAL → APPROVED → ISSUED → ARCHIVED (see SRS 6.2 for every allowed step); ISSUED documents can only be archived; a document without a generated file cannot enter approval | `GeneratedDocumentService` | VT |
| BRL-10 | Generating a document requires read access to every table whose data it uses | `DocumentDataAccess`, BR-002/BR-024 | VT |
| BRL-11 | A signature belongs to one user; nobody else, administrators included, can see or use it | `SignatureService` | VT |
| BRL-12 | Unsyncing a document freezes its data permanently (it no longer follows master-data changes) | `GeneratedDocumentService.unsync` | VT |
| BRL-13 | A COMMERCIAL_INVOICE or PROFORMA_INVOICE that completes generation becomes a receivable; a PAYSLIP becomes a payroll record; default payment terms 30 days unless finance settings say otherwise | `FinancialDocumentService` | VT |
| BRL-14 | Bulk generation for a shipment: at most 50 types, never a second live document of a type for the shipment, partial success allowed, each item independent | Spec 011 | VT |
| BRL-15 | Under the seeded grants only ADMINISTRATOR can use bulk generation (no grant is changed by Spec 011) | Spec 011 decision U1 | VT |
| BRL-16 | Terminating an employee disables the linked login and revokes all its sessions | `EmployeeService.terminate` | VT |
| BRL-17 | An employee can be given only an HR-assignable role (ADMINISTRATOR is not); an HR-assignable role cannot hold any of 18 seeded system-level permissions (user, role and permission administration, audit, system settings, metrics; DOC-GAP-11 fixed 2026-10-20) | `EmployeeService`, `RoleService`, `roles.hr_assignable` | VT (MANAGEMENT: DOC-GAP-12) |
| BRL-18 | Sensitive employee fields need `EMPLOYEE_SENSITIVE_READ` | `EmployeeService` | VT |
| BRL-19 | The base currency cannot change once money records exist | `FinanceSettingsService`, BaseCurrencyGuardPostgresTest | VT |
| BRL-20 | A downloaded document file is named `{documentNumber}.{extension}` (for example `CI-202610-00001.xlsx`) on every download surface; internal storage names are never shown to users (Spec 015 G2, FR-F01, FR-F02, FR-F06). The name is derived when the file is read, so documents generated before this rule also get it (FR-F05). Attachments of newly queued emails use the same name; emails already queued keep their earlier attachment names (FR-F07) | `GeneratedDocumentFileNames` (VERIFIED: class exists); Spec 015 (RECORDED) | Implemented; test results REPORTED |

## 5. Business requirements

Each business requirement is detailed by the SRS sections named (traceability: [matrix 1](../traceability/traceability-matrices.md#1-brd-to-srs)).

| ID | Requirement | Priority (inferred) | SRS | Status |
|---|---|---|---|---|
| BRQ-01 | Staff sign in securely; sessions can be ended; passwords can be reset by email; the first administrator can be created on a new installation | Must | FR-SEC-01..06 | VT |
| BRQ-02 | Administrators control users, roles and permissions; sign-in is protected against guessing | Must | FR-SEC-07..09 | VT |
| BRQ-03 | Changes and security events are recorded and can be reviewed | Must | FR-AUD-01..03 | VT |
| BRQ-04 | Administrators can keep system-wide settings | Should | FR-SET-01 | VI |
| BRQ-05 | The company keeps its parties, products and references once, with soft delete and purge | Must | FR-MD-01..02 | VI/VT |
| BRQ-06 | Sales and purchase orders with lines, totals and currencies are recorded | Should | FR-ORD-01..04 | VT |
| BRQ-07 | Shipments are recorded with parties, ports, terms, carrier references, containers, status, documents and government files | Must | FR-SHP-01..05 | VT/VI |
| BRQ-08 | Each document type has its numbering and its templates; staff choose the data a document uses | Must | FR-DOC-01..07 | VT |
| BRQ-09 | Documents are generated from templates (optionally as signed PDF), reviewed, approved, issued, archived, downloaded | Must | FR-GEN-01..12 | VT |
| BRQ-10 | A shipment's documents can be produced in one request from its saved selection or the defaults, with retry and a reconciliation view | Must (Spec 011) | FR-BLK-01..09 | VT |
| BRQ-11 | Documents can be emailed from the system; email history and retry from the API | Should / Could | FR-EML-01..06 | VT / RO |
| BRQ-12 | Basic HR and finance records are held; expenses and payments recorded | Should / Could | FR-HR-01..04, FR-FIN-01..05 | VT / PI |
| BRQ-13 | Management sees dashboards and reports; operators see health and metrics | Should | FR-REP-01, FR-OPS-01 | VI/VT |
| BRQ-14 | Document numbers and file names are business-readable and stable: a dashed numbering format is available when chosen (Spec 015 FR-N01..N03); issued series and issued numbers never change (G3, FR-N06, FR-N18); valid manual numbers are accepted, reserved and skipped by automatic numbering (G4, FR-N11..N11b); files are named after their document number (G2). Authority: Spec 015 (approved 2026-10-25; closure D15-21 binds to tree C1; D15-17 is OPEN for the committed tree) | not stated in Spec 015 | FR-DOC-02, FR-DOC-08, FR-GEN-08, FR-EML-02 | Implemented (source VERIFIED); test results REPORTED |

## 6. Acceptance criteria (business level)

| ID | Criterion | Verified by |
|---|---|---|
| AC-B01 | A new installation accepts one registration, which is an administrator, and refuses the next | AuthBootstrapRegistrationPostgresTest |
| AC-B02 | A user without the needed permission gets 403 on every protected endpoint | ControllerAuthorizationGuardTest, CrudEndpointAuthorizationTest, ShipmentBulkAuthorizationIT |
| AC-B03 | A document generated from a published template has the next number of its type and the selected data | DocumentTypeIT, NumberingSequencePostgresTest, ShipmentDocumentIT |
| AC-B04 | A shipment's bulk request creates at most one live document per type, reports each item, and can be retried safely | Spec 011 AC1-AC14 (verdicts in `specs/011-…/execution-plan.md` 18.7a) |
| AC-B05 | An issued document can only be archived | GeneratedDocumentLifecycleTest |
| AC-B06 | A queued email is delivered once per claim and recovered if the worker stops | EmailDeliveryWorkerTest, EmailPersistencePostgresTest |
| AC-B07 | A completed invoice appears as a receivable and in the summary | FinanceSummaryRefreshPostgresTest |
| AC-B08 | A terminated employee can no longer sign in | EmployeeServiceTerminationSessionTest |
| AC-B09 | A dashed monthly configuration `CI` issues `CI-202610-00001`, then `-00002` (Spec 015 AC-1); with the sequence at 41, a manual number ending `…45` is accepted and automatic numbering issues 42, 43, 44, 46 (AC-7); a download is named `{number}.{ext}` (AC-8) | tests named in Spec 015 `plan.md` §2, e.g. NumberingSchemeRulesTest, DocumentNumberReservationPostgresTest, GeneratedDocumentFileNamesTest (existence VERIFIED; results REPORTED) |

## 7. Constraints

- Backend only; clients integrate over the REST API (`/api/v1`) with JWT bearer tokens.
- PostgreSQL 16 (schema `edms`), Redis, RabbitMQ, Cloudflare R2 (S3 API), Microsoft Graph for mail, LibreOffice for
  PDF conversion; Java 21 / Spring Boot 4.1 ([architecture](../architecture/architecture-and-decisions.md)).
- Database changes only through Flyway migrations; there is no Flyway target pin, and pending migrations discovered at
  `classpath:db/migration` are applied at startup (Spec 011 §31 BC-D3, superseding D-A item 3).
- No grant or role change may be made by Spec 011 work (decision U1).
- Template uploads and generated files are size- and row-limited (`app.file-storage.max-file-size` 10 MB,
  `app.document.max-*` row limits).
- The migration chain is V1-V32 then V34; version 33 is unused (the parked Ledger file, outside
  `classpath:db/migration`) (VERIFIED: migration folder; Spec 015 FR-M01).
- Not part of the current version (owner, 2026-10-25): the bulk-generation Ledger (Spec 012), the Notification Center
  (Spec 014) and Monitoring completion (Spec 013); their plans are kept (Spec 011 `decisions.md` §31, roadmap §13;
  RECORDED).
- Per-tenant document numbering is a future requirement; SaaS/tenant-scoped numbering is not implemented in the
  current version (Spec 015 §2 non-goals; RECORDED).

## 8. Assumptions

| ID | Assumption | Basis |
|---|---|---|
| ASM-01 | A single company operates the system (company profile is a list, not a tenant) | no tenant layer (BR-031 deferred) |
| ASM-02 | Base currency EGP unless changed before money records exist | V10 seed |
| ASM-03 | Users are staff; customers never sign in | no customer-facing roles |
| ASM-04 | A separate client application provides the screens | no UI in this repository |
| ASM-05 | Accepted asynchronous work (generation) continues if its initiator is later disabled (BR-015, owner policy) | `SECURITY-HANDOFF.md` |

## 9. Open business questions (owner)

| ID | Question | Why it matters |
|---|---|---|
| Q-01 | Should the 19 shipment statuses and 6 document statuses that exist in the data model but cannot be reached (DOC-GAP-02) be supported, and with which transitions? | **Deferred (delegated decision 2026-10-20, DL-13):** kept as legitimate future states; supporting them is a later workflow change |
| Q-02 | Should deleted-record views and purge exist for generated documents (DOC-GAP-01, remaining part)? If so, which role gets them? | **Decided under delegation 2026-10-20 (DL-12):** not in v1; a prepared optional change grants them to ADMINISTRATOR only |
| Q-03 | Are expenses and payments (tables and permissions exist, no API) in scope (DOC-GAP-06)? | finance totals cover receivables and payroll only |
| Q-04 | The SALES role mentions quotations and sales contracts; are they planned? | no such module exists. Observed at `5f7a242` (VERIFIED: migration and proposal files): V3 (line 218) still describes SALES as "customers, quotations, sales contracts"; the DL-16 correction exists only in `specs/011-…/proposals/post-v32-seed-corrections.sql`, which is not in `classpath:db/migration`, and V34, the first migration above V32, does not contain it. Whether to apply it is not decided here |
| Q-05 | Is it intended that DOCUMENTATION manages employees and every role can read employee records? Should an HR-officer role exist? | the seed grants HR writes to DOCUMENTATION and HR reads to all roles (sensitive fields still need `EMPLOYEE_SENSITIVE_READ`) |
| Q-06 | Email history, retry and file-management APIs (BR-023, DOC-GAP-05): still wanted? | permissions are seeded without endpoints |
| Q-08 | Should MANAGEMENT stay HR-assignable without `AUDIT_READ`, or keep `AUDIT_READ` and stop being HR-assignable (DOC-GAP-12)? Should `EMPLOYEE_SENSITIVE_READ` also be blocked for HR-assignable roles? | **Decided under delegation 2026-10-20 (DL-11):** MANAGEMENT keeps `AUDIT_READ` and is not HR-assignable. `EMPLOYEE_SENSITIVE_READ` stays grantable by HR (HR can pass on only what it holds; an HR-data policy, still open as a proposal). Observed at `5f7a242` (VERIFIED: migration and proposal files): V12 (lines 11-19) sets `roles.hr_assignable = TRUE` for MANAGEMENT; the DL-11 correction exists only in `specs/011-…/proposals/post-v32-seed-corrections.sql`, which is not in `classpath:db/migration`, and V34, the first migration above V32, does not contain it. That HR cannot assign MANAGEMENT is enforced in code (REPORTED: EmployeeServiceRoleGrantTest, not run in this audit). Whether to apply the correction is not decided here |
| Q-07 | Spec 011 owner items (acceptance rows, OPDB-1, D-E2/PC-D4, PC-D3..PC-D9, D-H confirmation, DEC-08b numbers, commit groups) | Updated in 1.1: Spec 011 gates are recorded as passed (G-RELEASE, PC-DRY, COMMIT-GATE, PC-VERIFY; `execution-plan.md` §24.9; RECORDED). Task acceptance is the delegated record AP-1, not the owner's signature. Still open: C-0 closure records, E2E-D11, E2E-D14. Spec 011 is not recorded as closed; release and deployment are not authorized. See the [index, Release gates](../DOCUMENTATION-INDEX.md#release-gates-spec-011) |
