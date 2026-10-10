# Feature Specification: Post-Merge Integration Hardening and Numbering Reconciliation

**Feature Branch**: none (work on `main`; no branches unless the user asks)

**Created**: 2026-10-09

**Status**: Draft — investigation and decisions pending (see Open Questions and Approval Required)

**Input**: Follow-up to [spec 009](../009-remote-main-integration/spec.md) after merge `cf34d55`: verify the merged
remote features end to end, finish the FR-013 and sync hardening, remove duplicated numbering configuration safely,
and resolve the migration-history questions that block V24.

## Context

Spec 009 integrated `origin/main` into local `main` (merge `cf34d55`). The merge, its tests and its open items are
recorded in [009 handoff](../009-remote-main-integration/handoff.md) ("Closure status" and §0). This spec owns the
follow-up work. It does not re-decide anything spec 009 decided.

### Verified facts (2026-10-09)

- `main` HEAD is merge `cf34d55a3cb470aa7e21c505b4e530feaf6455f1` (parents `c7d8125`, `d80adc5`); 13 commits
  ahead of `origin/main`, 0 behind; nothing pushed.
- Migrations on `main`: V1–V23, one file per version. V19–V22 come from `origin/main` (V22 adds 5 numbering
  columns and `default_template_id` to `document_types`); V23 is the local system-metrics permission (renamed from
  V19, identical content).
- Full suite on the merge: 168 classes, 1,434 tests, 0 failures, 0 errors. `DocumentTypeIT`,
  `ShipmentDocumentIT`, `TemplateUploadIT` ran **0 tests** there (`EDMS_TEST_JDBC_URL` unset); on 2026-10-09 they
  were run against disposable instances: 14 tests, 0 failures, 0 errors, 0 skipped ([research.md](research.md) R2).
- Local dev database `almanara_edms_dev` has applied V1–V17 only (read-only check). No other database was inspected.
- The `*IT` harness (`EdmsApiIntegrationTest`) allows Flyway `clean` and documents that it must only point at a
  throwaway database. The tests also need Redis: every authenticated request checks the token blacklist there.
- The teammate confirmed no code changes beyond the pulled `origin/main` commits (code only; database history
  still unknown — Q1).

### Inferences

- On databases that ran the remote code, `document_types` numbering columns and `numbering_configurations` should
  hold the same scheme: the remote writes both together (`configureScheme`) and copies type → configuration before
  each allocation (`adoptScheme`). Not checked on any such database.
- (Moved to verified facts 2026-10-09: the `*IT` tests need Redis — see [research.md](research.md) R2.)

### Open questions / blockers

- **Q1 (blocks V24)**: which shared or deployed databases applied `origin/main` V19–V22, or the teammate's
  pre-merge V12–V17 (different contents under the same version numbers)? Owner: teammate.
- **Q2**: does the frontend use the document-type numbering fields (`numberingPrefix`, …) or `defaultTemplateId`?
  2026-10-09: no frontend source in this repository; backend evidence recorded in R5; external client usage
  remains unknown, so compatibility must be assumed.
- **Q3**: which throwaway database and Redis can the `*IT` tests use? Resolved 2026-10-09 (R2).
- **Q4 (from D3)** — resolved 2026-10-09 (Clarifications): exact document-type PUT semantics when a numbering field or `defaultTemplateId` is omitted or
  `null`, and how a client removes a scheme or a default template. Current remote behavior (VERIFIED,
  `DocumentTypeRequest` Javadoc): an omitted `numberingPrefix`/`numberingSuffix`/`defaultTemplateId` is cleared
  (a cleared prefix deactivates the counter); omitted padding, start and reset policy are kept. D3 forbids silently
  destructive clearing for numbering fields; the replacement semantics must be approved before T018.

### Approval required

- D2 / FR-014, D3, D4, Q4: decided 2026-10-09 (see Clarifications). Still to approve: the V24 reconciliation rule
  (after T003).
- Any database inspection beyond the local dev database; any schema change; every commit.

## Clarifications

### Session 2026-10-09

- Q: How is V22 handled (D2 / FR-014)? → A: V22 stays unchanged. The duplicated `document_types` numbering columns
  are removed only by a later migration, after T003 (shared/deployed database history) is resolved and a
  reconciliation rule is approved; V24 stays blocked until then.
- Q: What happens to the document-type API numbering fields (D3)? → A: Option B — keep `numberingPrefix`,
  `numberingSuffix`, `numberingPadding`, `numberingSequenceStart`, `resetPolicy` as backward-compatible
  pass-throughs backed exclusively by `NumberingConfiguration`; missing-field behavior must be explicit and covered
  by tests, with no silently destructive clearing (exact semantics: Q4). This supersedes spec 009 FR-006 for active
  work; spec 009 is not rewritten.
- Q: Is `default_template_id` kept (D4)? → A: Option B — keep it as an independent document-type setting, unrelated
  to numbering, because document creation uses it for the format and template-version fallback. This records the
  verified requirement that spec 009 FR-008 asked for; spec 009 is not rewritten.
- Q: How does a document-type create/update treat omitted or `null` fields (Q4)? → A: (1) An omitted or `null`
  numbering field leaves the corresponding `NumberingConfiguration` value unchanged; a document-type update never
  clears a configuration or deactivates a counter; numbering changes and removal go through
  `/api/v1/numbering/configurations`. (2) `defaultTemplateId` keeps clear-on-omit/`null`, independent of numbering.
  (3) Identical effective settings on an issued series are a no-op; changing protected settings after numbers are
  issued returns 409 (FR-005).
- Q: How are the V22 `document_types` numbering columns removed (2026-10-10)? → A: V22 stays unchanged (editing it
  would fail Flyway validation on every database that applied it). A new V24 drops the five numbering columns and
  three `chk_document_types_*` checks with `IF EXISTS`; reconciliation rule: `numbering_configurations` wins and the
  type copies are discarded (application code has used only the configuration since D3); `default_template_id`
  stays (D4). This lifts the V24 block; T003 stays unresolved, `IF EXISTS` makes V24 safe either way.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - The merged remote features are verified end to end (Priority: P1)

The three full-stack test classes that never ran are executed against a dedicated throwaway database, so the
document-type numbering, shipment link and template upload behavior is known before anything is changed.

**Why this priority**: every later change touches code these tests cover; without a baseline, regressions and
pre-existing failures cannot be told apart.

**Independent Test**: each of the three classes reports more than zero tests run, with results recorded.

**Acceptance Scenarios**:

1. **Given** a throwaway PostgreSQL and `EDMS_TEST_JDBC_URL` pointing at it, **When** the three classes run,
   **Then** each reports more than 0 tests and every result is recorded.
2. **Given** the developer database, **When** the tests are configured, **Then** it is never used.

---

### User Story 2 - Migration history is known before any destructive schema change (Priority: P1)

The owner of every shared or deployed database states which migrations it applied; V24 is designed only from that
evidence.

**Why this priority**: dropping columns or reconciling data on a database with an unknown history can lose data or
stop the application from starting.

**Independent Test**: research R1 lists every known database with its answer and source, or records that the
question is still open.

**Acceptance Scenarios**:

1. **Given** no answer for a database, **When** V24 is proposed, **Then** it is blocked.
2. **Given** a database that applied the pre-merge V12–V17, **When** it is upgraded, **Then** a documented
   remediation exists before any migration runs on it.

---

### User Story 3 - Numbering keeps a single source of truth (Priority: P2)

`NumberingConfiguration` stays the only place numbering is configured and allocated; the duplicated
`document_types` numbering columns stop being used (and are dropped later, D2) while the API keeps its fields as
pass-throughs (D3), without losing valid configurations or changing issued numbers.

**Why this priority**: two stores for one setting drift; the remote code currently copies the type's scheme over the
configuration before every allocation.

**Independent Test**: updating a document type without numbering input changes no numbering configuration; existing
numbering tests pass; issued numbers never repeat.

**Acceptance Scenarios**:

1. **Given** a type with an active configuration, **When** its name changes, **Then** the configuration is
   unchanged.
2. **Given** a configuration that has issued numbers, **When** its prefix, suffix, padding, start or reset policy is
   changed, **Then** the change is refused.
3. **Given** a scheme whose numbers could exceed 50 characters, **When** it is saved, **Then** it is refused.
4. **Given** a document-type request with numbering fields, **When** it is saved, **Then** the values land only in
   the type's `NumberingConfiguration` and the response shows them from there.

---

### User Story 4 - Shipment–document links and document sync are safe (Priority: P2)

The approved FR-013 rules and locking protocol (spec 009) and the sync fixes (spec 009 FR-009–FR-012) are
implemented and tested.

**Why this priority**: the merged sync endpoints expose data without checking source-table access, and the two
shipment links are not kept consistent.

**Independent Test**: spec 009 quickstart §4 scenarios plus the FR-013 tests listed in spec 009 T036 pass.

**Acceptance Scenarios**:

1. **Given** a document linked to shipment X, **When** anyone links it to shipment Y, **Then** 409 and it stays on X.
2. **Given** a replace-all on shipment S, **When** a concurrent attach to S runs, **Then** it waits, and S's active
   links equal the replace-all's `documentIds` when it commits.
3. **Given** a user lacking a source table's read permission, **When** they read a document's data or snapshot,
   **Then** they are refused.

---

### User Story 5 - Remaining spec 009 items are closed or explicitly parked (Priority: P3)

FR-014 is decided, the FR-015 decision is recorded in spec 009, the migration-order test exists, and every spec
009 task is complete, blocked with a reason, or parked.

**Independent Test**: no spec 009 task is left without a status.

---

### Edge Cases

- A database applied the pre-merge V12–V17: its history conflicts with `origin/main` itself, independent of V24.
- A database's `document_types` scheme differs from its `numbering_configurations` row.
- A document type has an inactive configuration but V22 copied values onto the type.
- A client sends a document-type PUT without numbering fields or `defaultTemplateId`: numbering stays unchanged,
  the default template is cleared (Q4).
- A `*IT` run is pointed at a database that holds real data.
- A soft-deleted document stays linked to a shipment (FR-013: it stays linked, untouched by replace-all).

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: `NumberingConfiguration` MUST remain the only source of numbering configuration and allocation.
- **FR-002**: No migration that has been shared (V19–V22) MUST be edited, renamed or removed; V22 stays unchanged.
- **FR-003**: A migration that drops or reconciles the V22 `document_types` columns MUST NOT be written until
  Q1 is answered for every known shared or deployed database and the reconciliation rule is approved.
- **FR-004**: Reconciliation MUST NOT copy `document_types` values over a `numbering_configurations` row without a
  rule verified against real database evidence and approved by the user.
- **FR-005**: Changing a numbering scheme that has issued numbers MUST be refused; a scheme whose numbers can
  exceed 50 characters MUST be refused.
- **FR-006**: The document-type API MUST keep accepting and returning `numberingPrefix`, `numberingSuffix`,
  `numberingPadding`, `numberingSequenceStart` and `resetPolicy` as pass-throughs: values are read from, and written
  only to, the type's `NumberingConfiguration`; nothing numbering-related is stored on `document_types` by
  application code. An omitted or `null` numbering field MUST leave the configuration value unchanged; a
  document-type update MUST NOT clear a configuration or deactivate a counter (Q4). Covered by tests.
- **FR-007**: `default_template_id` MUST be kept as an independent document-type setting, unrelated to numbering;
  document creation keeps using it for the format and template-version fallback. A document-type update with
  `defaultTemplateId` omitted or `null` clears it (Q4, existing behavior, covered by tests).
- **FR-008**: The spec 009 FR-013 rules, contracts and locking protocol MUST be implemented as written; this spec
  MUST NOT weaken them.
- **FR-009**: The spec 009 sync requirements (FR-009–FR-012) MUST be implemented with failing-first tests.
- **FR-010**: Optional manual shipment–document linking and documents without a shipment MUST keep working.
- **FR-011**: `shipment_documents` MUST NOT be removed without the reconciliation, compatibility review and approved
  migration plan required by spec 009 T047.
- **FR-012**: The `*IT` tests MUST run only against a dedicated throwaway database, never the developer database.
- **FR-013**: Every test run MUST be reported with exact commands and pass/fail/skip counts, including classes that
  ran 0 tests.
- **FR-014**: F1–F8 behavior MUST stay intact; F9 and SaaS work are out of scope.

### Key Entities

- **Numbering configuration**: canonical scheme and counter per document type.
- **Document type**: names a kind of document; holds no numbering scheme (its API numbering fields are
  pass-throughs to `NumberingConfiguration`, D3); holds an optional default template (D4).
- **Generated document**: optionally linked to one shipment through `shipment_id` (authoritative, spec 009 FR-013).
- **Migration history**: per-database record of applied versions; the input to V24.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: `DocumentTypeIT`, `ShipmentDocumentIT` and `TemplateUploadIT` each report more than 0 tests run.
- **SC-002**: Every known shared or deployed database has a recorded migration-history answer before V24 exists.
- **SC-003**: Zero document-type updates change a numbering configuration.
- **SC-004**: Zero document-data or snapshot responses reach users lacking the underlying table permissions.
- **SC-005**: Zero shipment–document links move implicitly, including under concurrent requests.
- **SC-006**: The full suite passes after each commit, with skips and 0-test classes reported.

## Assumptions

- Work continues on local `main`; nothing is pushed without explicit instruction.
- The teammate (Hassan Sayed) can answer Q1; the frontend owner can answer Q2.
- Spec 009 artifacts remain the record for decisions already made; this spec references them instead of copying.
