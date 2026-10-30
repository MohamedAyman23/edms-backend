# Documentation index — Almanara EDMS

System-wide documentation set, version 1.1, 2026-10-30. Describes the committed `main` at `5f7a242` (RECORDED: the
session-start repository snapshot and the owner's instruction; not independently verified in this phase). Local
uncommitted changes present at that snapshot (`docker-compose.yml`, `pom.xml`, untracked files) are not described.
Version 1.0 (2026-10-19) described `cc32464` plus the then-uncommitted tree; it was produced from the code, the
configuration, a disposable database migrated to V32, and the final regression reports. No part of this set was
produced from a user interface (none exists in this repository).

## Status legend

| Code | Meaning |
|---|---|
| **VT** | verified tested: implemented, and exercised by a test that passed in the final v1 run (Spec 011 EV-R18-14: 275 classes, 2592 tests, 0 failures, 0 skipped) |
| **VI** | verified implemented: read in the source or the migrated schema, but no behavioural test covers it (at most the structural authorization guard) |
| **PI** | partially implemented: some layers exist (for example table and permissions) but the feature cannot be used |
| **RO** | requirement only: named in data, enums, permissions or descriptions, with no implementation |
| **PR** | proposed: recommended in project records, not decided or not built |
| **UK** | unknown: cannot be determined from this repository (UI, production data and grants, live third-party behaviour) |
| **OBS / NT** | (operations guide) observed in files but not executed / not tested here |

The codes above are the v1.0 legacy codes. Rows not changed in v1.1 keep them.

### Evidence labels (v1.1)

Used for facts added or changed in v1.1. These definitions apply to `docs/` only; the records under `specs/` keep
their own label definitions.

| Label | Meaning |
|---|---|
| **VERIFIED** | directly confirmed from inspected implementation or test evidence |
| **RECORDED** | present in an existing approved document, decision or evidence record |
| **REPORTED** | stated in a prior handover or report but not independently verified in this audit (all test pass results, until verified in an authorized phase) |
| **INFERENCE** | reasoned interpretation, not directly established |
| **UNKNOWN** | insufficient evidence |

Implementation status (separate from the evidence label): **Implemented**, **Partial**, **Requirement only**,
**Planned**, **Unknown**. Mapping of the legacy codes: VT → Implemented, test result REPORTED; VI → Implemented,
RECORDED (source read on 2026-10-19); PI → Partial; RO → Requirement only; PR → Planned; UK → UNKNOWN.

## Documents

| Document | Path | Audience | Content |
|---|---|---|---|
| Business Requirements Document | [requirements/BRD.md](requirements/BRD.md) | owner, analysts | objectives, actors, processes, 19 business rules, 13 business requirements, acceptance criteria, constraints, assumptions, 7 open questions |
| Software Requirements Specification | [requirements/SRS.md](requirements/SRS.md) | engineers, testers | architecture, 69 functional and 16 non-functional requirements, 9 state models, errors, security, integrations, async processing, NFRs, conflicts |
| API catalogue (generated) | [requirements/api-catalogue.md](requirements/api-catalogue.md) | integrators | 395 endpoint mappings with authority and handler |
| Data model (generated) | [requirements/data-model.md](requirements/data-model.md) | engineers, DBAs | 64 tables at V32, columns, keys, constraints |
| Validation rules (generated) | [requirements/validation-rules.md](requirements/validation-rules.md) | integrators, testers | 72 request types and their constraints |
| Roles and permissions (generated) | [security/roles-and-permissions.md](security/roles-and-permissions.md) | administrators, security | 6 roles, 268 permissions, matrix, code/seed consistency |

> **Generated appendices are known-stale for Spec 015** (RECORDED: roadmap §8.3 F17, Spec 015 D15-19): the V34
> column and index, the `numberFormat`, `numberingFormat` and `downloadFileName` DTO fields, and handler line
> references are missing. The generator is UNKNOWN (not found in the repository). They are to be regenerated, never
> hand-edited.
| User manual | [user-manual/user-manual.md](user-manual/user-manual.md) | end users, client developers | every user-facing task, prerequisites, results, errors, troubleshooting |
| Administrator and operations guide | [operations/admin-operations-guide.md](operations/admin-operations-guide.md) | administrators, operators | configuration, start, access, migration safety, monitoring, recovery |
| Architecture and decision register | [architecture/architecture-and-decisions.md](architecture/architecture-and-decisions.md) | architects, owner | diagrams, runtime flows, 16 decision records, owner-reserved decisions |
| Feature, role and flow inventory | [traceability/feature-inventory.md](traceability/feature-inventory.md) | everyone | 36 modules, 40 features, 6 roles, 14 flows, with status and evidence |
| Traceability matrices | [traceability/traceability-matrices.md](traceability/traceability-matrices.md) | owner, testers | BRD→SRS, SRS→code/API/data, requirements→tests, features→manual, gaps→actions |
| Test inventory (generated) | [traceability/test-inventory.md](traceability/test-inventory.md) | testers | 275 test classes and counts from the final run |
| Earlier pages (kept) | [README](README.md), [api](api/README.md), [architecture](architecture/README.md), [deployment](deployment/README.md), [development](development/setup-guide.md), [security](security/README.md), [getting started](user-manual/getting-started.md) | — | pre-existing; where they conflict with this set, this set is based on the verified code |
| Project roadmap and continuity register | [specs/000-project-roadmap/roadmap.md](../specs/000-project-roadmap/roadmap.md) | owner, engineers, new sessions | project phases 0-6, current position, owner decisions, constraints, update procedure; grants no permissions |
| Developer handoff | [specs/000-project-roadmap/handoff.md](../specs/000-project-roadmap/handoff.md) | engineers, owner | proposed baseline state, migration behaviour (no Flyway target pin), deferred work, verification status, known risks |
| Spec 011 records | `specs/011-shipment-document-auto-generation/` (`spec.md`, `decisions.md`, `execution-plan.md`, `evidence.md`) | owner, engineers | authoritative for Spec 011; summarized, not replaced |

## Coverage summary

| Item | Discovered | Documented in | Coverage |
|---|---|---|---|
| Modules | 36 | inventory 2, SRS 3 | 36/36 |
| Endpoints | 395 endpoint mapping declarations in concrete controllers (VERIFIED 2026-10-30: 402 `@Get/Post/Put/Patch/DeleteMapping` annotations in controller sources, minus the 7 in the abstract `AbstractCrudController`). The effective number of runtime routes has not been independently established (it would include inherited base routes a subclass does not re-declare, which are always denied, Actuator, and springdoc when enabled) | API catalogue | 395/395 (generated) |
| Tables | 64 tables at the generated V32 baseline (RECORDED, data model dated 2026-10-19). V34 adds one column, one CHECK constraint and one partial unique index, but no table (VERIFIED). The current total has not been independently re-audited. Whether the original count includes `flyway_schema_history` is UNKNOWN | data model | 64/64 (generated, V32) |
| Tests | v1 run: 275 classes / 2,592 tests, 0 failures (Spec 011 EV-R18-14; REPORTED). 2026-10-30 run: 294 classes / 2,823 tests, 0 failures, on Amazon Corretto 21.0.13.0.11 (handoff §6, roadmap §14.6; REPORTED); recorded as non-qualifying for Spec 015 D15-17 under the owner's instruction of 2026-10-30 to wait for a Java 21 build that officially fixes CVE-2026-91403 and CVE-2026-114820, which that Corretto build (dated 2026-10-20) predates (roadmap §14.6; RECORDED). D15-17 stays OPEN for the committed tree | test inventory (v1 run only) | test-class existence is VERIFIED only where stated; pass results are REPORTED |
| Request types | 72 | validation rules | 72/72 (generated) |
| Roles / permissions | 6 / 268 | roles and permissions | complete (generated) |
| Features | 40 (31 VT, 7 VI, 1 PI, 1 RO) | inventory 3, SRS 4, manual | 40/40 in inventory and SRS; 38/38 user-facing in the manual |
| End-to-end flows | 14 | inventory 5, manual | 14/14 |
| State models | 9 (generation, document, shipment, template version, outbox, email, order, employee, user) | SRS 6 | 9/9 |
| Gaps found | 11 DOC-GAP + Spec 011 owner items | traceability 5 | all with a follow-up action |

**What this set does not establish:** the screens of the client application, the grants and data of any running
database, live behaviour of Cloudflare R2 and Microsoft Graph, production capacity. These are marked UK where they
matter.

## Validation performed (2026-10-19)

Historical (v1.0, 2026-10-19); not re-run for v1.1.

Script-based checks (a validator kept outside the repository; rerun before relying on a changed page):
- **Links and anchors**, all 27 Markdown files under `docs/`: every relative link and `#anchor` resolves (GitHub
  heading-slug rules). Result: 0 errors, after repointing 13 links of the earlier pages that pointed to files that
  never existed (`api/README.md` 6, `architecture/README.md` 3, `security/README.md` 1, `CHANGELOG.md` 1, `README.md` 1,
  `development/setup-guide.md` 1) to the pages of this set that now hold that content.
- **Identifiers**, the 14 pages of this set: every FEAT, FLOW, BRQ, BRL, OBJ, FR, NFR, DOC-GAP and ADR used is defined
  exactly once (40, 14, 13, 19, 8, 69, 16, 10, 16 defined); every UM reference has a manual section (48 sections).
  Result: 0 errors.
- **Cited classes**: every class or test name cited exists among the 905 classes of `src/main/java` and
  `src/test/java` (wildcards excepted). Result: 0 errors.
- **Counts** in this index equal the generated appendices (395 endpoints, 64 tables, 72 request types, 268 permissions,
  275 test classes / 2592 tests).
- **Mermaid** blocks (4) are rendered with `@mermaid-js/mermaid-cli` 11.4.2 (2026-10-20, Spec 011 evidence EV-R15-5): all
  four render without error after two flowchart node ids that used the reserved word `graph` were renamed.
- **Claims** checked against the code while writing, with corrections made: HR permissions (DOCUMENTATION holds HR
  writes, not only ADMINISTRATOR), unauthenticated status (401, not 403 as an older handoff says), refresh-token
  reuse, logout, protected roles, forgot-password non-disclosure, log messages quoted in the operations guide.
- **Independent review** (read-only Opus review of the hand-written pages, 34 claims checked against the code):
  ACCURATE WITH CORRECTIONS. All corrections were applied: the HR-assignable block list (new gap DOC-GAP-11), the
  30-day session cap, the shipment number format (`yyMMdd`, auto-numbering untested), unique-index errors (only
  partner email gives 409), deny-by-default wording, migrations above the target (skipped at startup, caught only by
  the test gate), the V33 safety rule, compose forcing `ddl-auto=none`, R2 variables, the DLQ path (no test), email
  limits, counts (64 tables, 24 master-data modules), and a manual instruction the API cannot carry out (granting the
  missing permissions to ADMINISTRATOR).

## Remaining owner and operator actions (in order)

Historical (2026-10-20). Current owner and operator items: [roadmap](../specs/000-project-roadmap/roadmap.md) §2 and
§14.6. The list below is kept as it was written.

On 2026-10-20 the user delegated the decisions previously reserved to the owner to the engineering session (Spec 011
`decisions.md` sections 22 and 23), including task acceptance (23.2 AP-1: delegated acceptance, labelled as such, never
the owner's signature; the owner may revoke it). What only a person can do, in order (`execution-plan.md` section 22):
1. **Named database operator:** run `specs/011-shipment-document-auto-generation/operator-handoff-db-status.md`
   (sections A and B, checks B1-B7) on every non-disposable database and return the results (OPDB-1). If any is at
   V33, release is blocked until a successor-migration decision.
2. **Owner:** commit C-A (the BR-033 `pom.xml` pins and BR-033 hunks) with your own message
   (`specs/011-…/commit-plan/commit-groups.md`).
3. **Engineering, after 1-2:** G-RELEASE gate run, PC-DRY gate run, B02-D5(b)(ii).
4. **Owner:** review the exact file list and give the explicit commit instruction for each group (COMMIT-GATE).
5. **Owner:** approve the stated worktree operation; then PC-VERIFY on the commit SHA.

Gap status: DOC-GAP-11, DOC-GAP-09 and the selection/settings part of DOC-GAP-01 are fixed; DOC-GAP-03 was already
mitigated; DOC-GAP-12, the generated-document part of DOC-GAP-01, DOC-GAP-02, -04, -05, -06 and -07 have final
delegated decisions (decisions 22-23); DOC-GAP-08 is engineering backlog.

## Release gates (Spec 011)

Updated in v1.1 from the Spec 011 records; the v1.0 table (all gates NOT PASSED) described the state of 2026-10-20.

**Gates, as recorded in Spec 011:**

| Gate | Recorded state | Source (label) |
|---|---|---|
| G-RELEASE | PASS, 2026-10-21 | `evidence.md` EV-R21-4 (RECORDED) |
| PC-DRY | PASS, 2026-10-21 | `evidence.md` EV-R21-5 (RECORDED) |
| B02-D5 | (a) passed; (b)(ii) no evidence record found | (a) EV-R20-21 (RECORDED); (b)(ii) UNKNOWN |
| COMMIT-GATE | DONE, C-0..C-13 | `execution-plan.md` §24.9; EV-R21-8, EV-R21-10 (RECORDED) |
| PC-VERIFY | PASS at `a135ff9` | `evidence.md` EV-R21-11 (RECORDED) |

**Closure records still outstanding:**
- C-0 shutdown-test residual: the test is committed as `8449d19` (roadmap §14.4), but no Spec 011 evidence row exists
  and the `execution-plan.md` §24.9 residual is not closed (roadmap F3, F15).
- Open owner items E2E-D11 and E2E-D14 (`execution-plan.md` §24.9, `decisions.md` §28).
- `spec.md`'s own status line still reads "uncommitted" (roadmap F5; not reconciled here).

Spec 011 is **not recorded as closed**.

**Authorization:** the gates do not authorize push, release or deployment (`execution-plan.md` §24.9: "Push / release
/ deployment — not authorized"). Later pushes of `main` were each authorized separately (roadmap §14). No deployment
target exists (`decisions.md` §30 ENV-D1; RECORDED).
