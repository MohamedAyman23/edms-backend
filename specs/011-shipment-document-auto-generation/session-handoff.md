# Spec 011 — Session handoff (state after T016 test authoring)

> **Superseded (2026-10-19):** this file describes the state after T016 and is historical. The current state is `execution-plan.md` section 18, `decisions.md` section 21 and `evidence.md` EV-R13-*. **(2026-10-20):** now `execution-plan.md` section 21, `decisions.md` section 25, `evidence.md` EV-R17-*. **(2026-10-20, twelfth session):** now `execution-plan.md` section 22, `decisions.md` section 26, `evidence.md` EV-R18-*. **(2026-10-20, thirteenth session):** now `execution-plan.md` section 23, `decisions.md` section 27, `evidence.md` EV-R19-*. **(2026-10-21, fourteenth and fifteenth sessions):** now `execution-plan.md` section 24, `decisions.md` section 28, `evidence.md` EV-R20-*; evidence files in `D:\AlmanaraEDMS\spec011-evidence\`.

Written for a new Claude Code session. Everything below was checked against the repository when this file was written
(branch `main`, HEAD `cc324647e346674919fdfbc75c88321fd477bd60`, "docs(security): update bug registry and handoff").
Test results are from runs made during the previous session; **nothing was re-run to write this file**. Treat every
count as "reported by the previous session", and re-verify before relying on it.

## 1. Context

- Project: Almanara EDMS backend, one Maven module, root package `com.almanara.edms`; Java 21, Spring Boot 4.1.x
  (Hibernate 7, Jackson 3 `tools.jackson.*`, Jackson 2 still used by `RuntimeValuesConverter`), PostgreSQL 16 (schema
  `edms`), Flyway. Windows dev machine, Git Bash/PowerShell, `mvn` (no wrapper). Read `CLAUDE.md` and
  `.specify/memory/constitution.md` first.
- Spec 011 objective: a bulk endpoint that creates and queues up to 50 documents for one shipment, one transaction per
  item, from a saved per-shipment selection or the system-wide default document types; shipment-level custom values
  seed each document's runtime values; an explicit resubmission refreshes the snapshot of a FAILED bulk document; an
  uncached read-only endpoint supports reconciliation. Artifacts: `spec.md`, `plan.md`, `tasks.md` in this directory
  (48 tasks T001–T048). Decisions A1–A6 are in `spec.md` ("Refined v1 scope and decisions").
- U1 gate (acknowledged by the user): under the reviewed seed grants the strict bulk endpoint is
  **ADMINISTRATOR-only** (SALES and DOCUMENTATION lack the party/port reads; LOGISTICS and MANAGEMENT lack
  `DOCUMENT_GENERATE`). **No grant, role or permission may be added or changed by Spec 011.** Effective grants of
  running databases were never verified.

## 2. Task status (VERIFIED against `tasks.md`)

- Checked boxes: **T001–T007 only** (7 checked, 41 unchecked). **No checkbox was changed during T008–T016.**
  `tasks.md`/`plan.md` still say "Status: FOR REVIEW" in their headers and `spec.md` still describes U1 as open — stale
  wording, not changed.
- The user's rule: checkboxes are changed only on explicit instruction.

| Task | Nature | State (checkbox still unchecked unless T001–T007) |
|---|---|---|
| T001, T002 | gate / re-verification | approved and checked |
| T003–T007 | Phase 1: V29, defaults service/endpoints (production + tests) | implemented, tests passed, checked |
| (extraction) | `DocumentTypeReadiness` extracted from `ShipmentDefaultsService` | implemented, passed (not a numbered task) |
| T008–T011 | Phase 2 tests | written; failed first for the right reason |
| T012 | V30, entity, repository, `ShipmentGenerationAccess`, resolver overload | implemented (production), tests passed |
| T013 | selection DTOs, service, controller (+ `findPlainById` perf fix) | implemented (production), tests passed |
| T014 | `ShipmentCustomValuesServiceTest` | **test only** — no production code |
| T015 | `RuntimeValuesConverterTest`, `ShipmentCustomValuesMigrationPostgresTest` | **test only** |
| T016 | custom-values authorization, DTO contract, data-loss guard, concurrency tests | **test only** |
| T017 | `RuntimeValuesPrecedenceTest` | **test only, written (17 tests), not run** — see section 11 |
| T018 | V31, `Shipment.customValues`, custom-values service + controller | **not started** (needed to make T014–T016 pass) |
| T019+ | precedence helper, Phases 4–7 | not started |

## 3. Implemented production work (Phases 1–2)

Phase 1 (T003–T007) and the readiness extraction:
- `V29__add_shipment_default_to_document_types.sql`: `document_types.shipment_default BOOLEAN NOT NULL DEFAULT FALSE`.
- `DocumentType.shipmentDefault`; `DocumentTypeMapper` ignores it on both `toEntity` and `updateEntityFromRequest`.
- `DocumentTypeReadiness` (`document/type`, public component): `assess(Collection<DocumentType>)` → `Readiness(ready,
  reason, publishedFormats)`; reasons `TYPE_INACTIVE`, `NO_TEMPLATE`, `NUMBERING_INACTIVE`; templates and numbering read
  once per call.
- `ShipmentDefaultsService(types, readiness, auditLogService)`: `list(boolean fullReadiness)`, `replace(ids,
  fullReadiness)` (1–50 distinct active types, audited `DocumentType` / `shipment-defaults` /
  `SHIPMENT_DEFAULTS_UPDATE`); DTOs `ShipmentDefaultView` (sealed), `ShipmentDefaultSummary` (id, code, name, ready),
  `ShipmentDefaultDetail` (+ reason, publishedFormats), `ShipmentDefaultsRequest`.
- `DocumentTypeController`: `GET /api/v1/document-types/shipment-defaults` (`DOCUMENT_TYPE_READ` or
  `DOCUMENT_GENERATE`; full readiness only with `DOCUMENT_TYPE_READ`) and `PUT` (`DOCUMENT_TYPE_UPDATE`).
- `DocumentTypeRepository.findByShipmentDefaultTrueOrderByCodeAsc`; `TemplateVersionRepository.
  findPublishedFormatsByDocumentTypeIds` + record `PublishedFormat`.

Phase 2 (T012/T013):
- `V30__create_shipment_document_selections.sql`: all `BaseEntity` columns with defaults; `shipment_id` NOT NULL FK
  `ON DELETE CASCADE`; `document_type_id` NOT NULL FK (RESTRICT); unique `uk_shipment_document_selections_pair`; index
  `idx_shipment_document_selections_type`.
- `shipment/entity/ShipmentDocumentSelection`, `shipment/repository/ShipmentDocumentSelectionRepository`
  (`findByShipmentId`, JOIN FETCH of the document type).
- `document/selection/ShipmentGenerationAccess.missingReadAuthorities(UUID)`: sorted, de-duplicated authority names;
  throws a generic `AccessDeniedException` (fail closed) if a contributed table has a null/blank read authority.
- `DocumentDataResolver.shipmentTableNames(UUID)` (404 via `ResourceNotFoundException` for missing/inactive shipment)
  using the new `ShipmentRepository.findPlainById` (avoids the documents entity graph of `findById`); the
  document-based overload is unchanged in behavior.
- `shipment/service/ShipmentDocumentSelectionService` (nested `Caller(readsDocumentTypes, generatesDocuments)`):
  `get`, `replace` (validate → `findByIdForUpdate` → set diff, unchanged = no write/audit; audit `ShipmentDocumentSelection`
  / shipment id / `SELECTION_UPDATE`), `reset` (`SELECTION_RESET`, only if rows existed), `effectiveTypes` →
  `EffectiveSelection(source, List<UUID>)` (read-only, no lock/audit/readiness/strict check, inactive types kept).
  `generationAllowed` = caller holds `DOCUMENT_GENERATE` and no table read authority is missing; `missingAuthorities` =
  sorted names (table reads plus `DOCUMENT_GENERATE` when absent).
- `shipment/controller/ShipmentDocumentSelectionController` at `/api/v1/shipments/{shipmentId}/document-selection`
  (`GET` `SHIPMENT_READ`; `PUT`/`DELETE` `SHIPMENT_UPDATE`); DTOs `ShipmentDocumentSelectionRequest/Response`.

Reported results (previous session, not re-run): Phase 1 — `ShipmentDefaultsServiceTest` 18,
`ShipmentDefaultsAuthorizationTest` 9, `DocumentTypeShipmentDefaultMigrationPostgresTest` 4, `ShipmentDefaultsRepositoryIT`
4. Phase 2 — `ShipmentDocumentSelectionMigrationPostgresTest` 6, `ShipmentGenerationAccessTest` 12,
`ShipmentDocumentSelectionServiceTest` 32, `ShipmentDocumentSelectionAuthorizationTest` 10,
`DocumentDataResolverShipmentTableNamesByIdTest` 4, `ShipmentDocumentSelectionRepositoryIT` 6; regression
(`ControllerAuthorizationGuardTest` 4, `CrudEndpointAuthorizationTest` 5, `DocumentDataResolver*`/`DocumentDataAccess*`,
`DocumentTypeServiceNumberingTest` 20, `FlywayMigrationOrderPostgresTest` 5) all 0 failures, 0 skipped. The full suite
and the app-wide BR-043 validation test (`TemplateVersionDefinitionPostgresTest`) were **not** run after V29/V30.

## 4. Test-only work T014–T016 (Phase 3) — all new, untracked

| File (under `src/test/java/com/almanara/edms/`) | Tests | Contract |
|---|---|---|
| `shipment/service/ShipmentCustomValuesServiceTest.java` | 25 | `ShipmentCustomValuesService(ShipmentRepository, AuditLogService)`; `get(shipmentId)` → copy of map, 404 if missing/inactive, no lock/write/audit; `replace(shipmentId, Map)` replaces the whole map, ≤100 entries, key ≤100 and value ≤1,000 chars, blank/null key, null value, null map → `BadRequestException` before any lookup; `{}` = clear; no trimming; `findByIdForUpdate` before audit; audit `("Shipment", id, "CUSTOM_VALUES_UPDATE", before, after)` with `DocumentDataAuditSummary.ofRuntimeValues` summaries (compared via reflection — the helper is package-private); no master-data row touched |
| `document/generated/entity/RuntimeValuesConverterTest.java` | 11 | characterizes existing converter (round trip, null/empty → SQL null, null/blank column → immutable `Map.of()`, invalid JSON → `IllegalStateException`); passes today |
| `shipment/ShipmentCustomValuesMigrationPostgresTest.java` | 8 | V31: `shipments.custom_values` nullable `text`, no default; pre-existing shipments preserved; chain applies (version 31); narrow entity-validation scan of 14 entity packages; `Shipment.customValues` mapped as `Map` (read by name via metamodel/HQL so it compiles before T018) |
| `shipment/controller/ShipmentCustomValuesAuthorizationTest.java` | 10 | `ShipmentCustomValuesController` at `/api/v1/shipments/{shipmentId}/custom-values`, raw `Map<String,String>` request and response (matches `PUT /documents/{id}/runtime-values`); `GET` `SHIPMENT_READ`, `PUT` `SHIPMENT_UPDATE`; map passed to the service untouched; non-object bodies → 400 |
| `shipment/dto/ShipmentDtosCustomValuesContractTest.java` | 3 | `ShipmentRequest`/`ShipmentResponse` carry no custom values; request keeps 22 components |
| `shipment/service/ShipmentCustomValuesDataLossGuardTest.java` | 6 | mapper update, `ShipmentService.update`, `changeStatus` keep existing custom values; `toEntity` starts empty |
| `shipment/ShipmentCustomValuesConcurrencyPostgresTest.java` | 2 | deterministic (no threads/sleeps): an edit that read before a custom-values `PUT` committed loses with an optimistic-lock failure → recorded as HTTP **500** via `GlobalExceptionHandler.handleGeneric` (no handler exists; no new 409 mapping); the `PUT` bumps `version` 0→1; edit-first-then-`PUT` succeeds. Not an HTTP/two-thread test |

**Real-tree compilation:** `mvn test-compile` currently **fails**. As of the last run the only errors were `cannot find
symbol` for `ShipmentCustomValuesService` and `ShipmentCustomValuesController` (T014 test 2, T016 authorization test 8,
T016 concurrency test 4). javac stops at missing classes, so method-level errors (`Shipment.setCustomValues`, `get`,
`replace`) are only seen once those classes exist. **Until T018 exists, no test class can be run from the real tree.**

**Scratchpad-only results (NOT real-tree results).** Copies of `pom.xml` + `src` were built under the session scratchpad
(`.../scratchpad/t012-build`, `t014-build`, `t015-build`, `t016-build`; they may no longer exist). With throwaway stubs
the tests failed for the expected reasons; with a scratch reference implementation (V31, mapped field with
`RuntimeValuesConverter`, working service and controller) the previous session reported: T014 25/25, T016 authorization
10/10, DTO contract 3/3, data-loss guard 6/6, concurrency 2/2, `ControllerAuthorizationGuardTest` 4/4 (50 tests, 0
failures). `RuntimeValuesConverterTest` 11/11 passed; the T015 migration test was 6 expected failures + 2 passes
against a no-V31 tree (it was not run against the scratch reference implementation).

## 5. T018 dependencies (what must exist to turn T014–T016 green; T018 is NOT approved)

- `V31__add_custom_values_to_shipments.sql`: `ALTER TABLE shipments ADD COLUMN custom_values TEXT` (nullable, no default,
  no index).
- `Shipment.customValues`: `Map<String,String>` with `@Convert(converter = RuntimeValuesConverter.class)`,
  `@Column(name = "custom_values", columnDefinition = "TEXT")`. A brand-new `Shipment` must not return `null` (T014
  expects an empty map; a NULL column reads back as an immutable `Map.of()`, so callers copy before changing). Add
  explicit `customValues` ignores to `ShipmentMapper` where required (data-loss guard).
- `ShipmentCustomValuesService` and `ShipmentCustomValuesController` as pinned by the tests above; `PUT` locks with
  `findByIdForUpdate`.
- Open choice for T018: `DocumentDataAuditSummary.ofRuntimeValues` is package-private (`document.generated`); either
  widen it or duplicate the digest. The tests compare against the existing helper's output, so both satisfy them.
- After T018: run T014–T016 (+ T015 migration test with Docker), `ControllerAuthorizationGuardTest`, the resolver and
  access regression, and the app-wide BR-043 entity-validation test (`TemplateVersionDefinitionPostgresTest`), which
  has not been run since V29/V30 were added.

## 6. Approved decisions and constraints (from the conversation)

- Work on `main`. **Never** stage, commit, push, fetch, reset, restore, stash, clean, checkout or rebase; commit only when
  the user explicitly asks and supplies the message. Stage explicit paths only if ever asked. No Co-Authored-By trailer
  for the user's commits (memory note).
- Never touch the development database or its credentials; the four dev containers (`edms-app`, `edms-postgres`,
  `edms-rabbitmq`, `edms-redis`) are stopped. `*IT` tests only against the README's disposable containers
  (`edms-it-postgres` on `127.0.0.1:55432`, `edms-it-redis` on `127.0.0.1:56379`, env `EDMS_TEST_JDBC_URL`, ...,
  `RABBITMQ_PORT=55672`); remove them afterwards. A Testcontainers `ryuk` container may linger; it is not ours.
- Tests first; a skipped or zero-test class is not a pass; report what was not run.
- No grant/permission changes (U1). Bulk generation stays ADMINISTRATOR-only under the seed grants.
- Selection: `GET` `SHIPMENT_READ`, `PUT`/`DELETE` `SHIPMENT_UPDATE`; method security runs before shipment lookup; `PUT`
  and `DELETE` lock the shipment (`findByIdForUpdate`) and use the set diff; reason codes only with `DOCUMENT_TYPE_READ`.
- Bulk `POST` (T031/T032, not yet implemented): missing `DOCUMENT_GENERATE` → generic 403; missing table-read
  authorities → 403 with `ApiError.details` listing authority names only; a contributed table with no registered
  authority → generic 403 without details; empty effective selection → 400. `GlobalExceptionHandler` is not changed.
- Custom values: raw JSON object body/response; `PUT` replaces the whole map; no trimming; empty map = clear; audit holds
  keys and a SHA-256 digest only.
- Do not add a 409 mapping for optimistic-lock failures; the race outcome is only recorded.
- The IDE shows stale Lombok errors on these files; Maven is authoritative. `NoClassDefFoundError`/odd generated-source
  read errors in `target/` mean stale files: retry once, then `mvn clean` (touches only `target/`).

## 7. Exact Git state (VERIFIED when written)

Branch `main`; HEAD `cc324647e346674919fdfbc75c88321fd477bd60`; nothing staged; stash empty.

Tracked modifications (11):
`BUG-REGISTRY.md`, `SECURITY-HANDOFF.md`, `pom.xml` (Boot 4.1.1 + `tomcat.version` — the user's BR-033 work),
`specs/011-shipment-document-auto-generation/spec.md` (large uncommitted refinement), and these source files:
`DocumentDataResolver.java`, `TemplateVersionRepository.java`, `DocumentTypeController.java`, `DocumentTypeMapper.java`,
`DocumentTypeRepository.java`, `DocumentType.java`, `ShipmentRepository.java`.

Protected untracked paths (never edit/stage): `EDMS-BUG-AUDIT.md`, `specs/004-document-engine-hardening/`,
`specs/006-email-delivery-hardening/`, `specs/009-remote-main-integration/`,
`specs/010-post-merge-integration-hardening/commit-plan/`, `specs/010-post-merge-integration-hardening/session-handoff.md`.

Other untracked Spec 011 artifacts: `specs/011-shipment-document-auto-generation/plan.md`, `tasks.md`, and this file.

Untracked production files: `document/selection/ShipmentGenerationAccess.java`,
`document/template/repository/PublishedFormat.java`, `document/type/DocumentTypeReadiness.java`,
`document/type/ShipmentDefaultsService.java`, `document/type/dto/{ShipmentDefaultDetail,ShipmentDefaultSummary,
ShipmentDefaultView,ShipmentDefaultsRequest}.java`, `shipment/controller/ShipmentDocumentSelectionController.java`,
`shipment/dto/{EffectiveSelection,ShipmentDocumentSelectionRequest,ShipmentDocumentSelectionResponse}.java`,
`shipment/entity/ShipmentDocumentSelection.java`, `shipment/repository/ShipmentDocumentSelectionRepository.java`,
`shipment/service/ShipmentDocumentSelectionService.java`, `db/migration/V29__...sql`, `db/migration/V30__...sql`.
Highest migration: **V30**.

Untracked test files (under `src/test/java/com/almanara/edms/`): `document/engine/service/
DocumentDataResolverShipmentTableNamesByIdTest.java`, `document/generated/entity/RuntimeValuesConverterTest.java`,
`document/selection/ShipmentGenerationAccessTest.java`, `document/type/{DocumentTypeShipmentDefaultMigrationPostgresTest,
ShipmentDefaultsAuthorizationTest,ShipmentDefaultsRepositoryIT,ShipmentDefaultsServiceTest}.java`,
`shipment/{ShipmentCustomValuesConcurrencyPostgresTest,ShipmentCustomValuesMigrationPostgresTest,
ShipmentDocumentSelectionMigrationPostgresTest,ShipmentDocumentSelectionRepositoryIT}.java`,
`shipment/controller/{ShipmentCustomValuesAuthorizationTest,ShipmentDocumentSelectionAuthorizationTest}.java`,
`shipment/dto/ShipmentDtosCustomValuesContractTest.java`, `shipment/service/{ShipmentCustomValuesDataLossGuardTest,
ShipmentCustomValuesServiceTest,ShipmentDocumentSelectionServiceTest}.java`.

## 8. Unresolved risks and facts not verified

- Real-tree test sources do not compile until T018 (section 4).
- The full test suite was not run since HEAD `cc32464`; the last full-suite pass recorded elsewhere was at `446930a`.
- Entity/schema `validate` for `ShipmentDocumentSelection` is covered only by save/read ITs (the `*IT` harness disables
  validation); the app-wide BR-043 validation test has not been run since V30.
- The HTTP status of purging a document type referenced by a saved selection is not recorded (T008 asserts only the FK
  violation, SQLState `23503`; the generic handler would answer 400). `DocumentTypeService.isReferencedElsewhere` does not
  know about selections.
- `ShipmentDocumentSelectionService.get` still verifies the shipment with `findById` (entity graph loads documents);
  switching to `findPlainById` needs ~3 test-line edits — deliberately left as a separate small task.
- Unspecified: whether a custom-values `PUT` with an identical map audits/writes (not pinned); the concurrency recording is
  JPA-level, not HTTP.
- Effective grants of running databases, the `ryuk` container, and whether any external CI exists were not verified.
- `tasks.md`/`plan.md` headers still say "FOR REVIEW".

## 9. Next step

T017's test file is written and reviewed (`RuntimeValuesPrecedenceTest`, 17 tests; see section 11) but **not compiled
or run**, and its checkbox stays unchecked (only T001–T007 are checked). The next task is a **read-only scope review of
T018** (V31, `Shipment.customValues`, custom-values service and controller; dependencies in section 5), **pending the
user's approval**. Neither T018 nor T019 (the precedence helper) is approved for implementation; each needs the user's
explicit approval, and checkboxes change only on instruction.

## 10. Startup prompt for the next session

> Read `specs/011-shipment-document-auto-generation/session-handoff.md` completely, then `CLAUDE.md`, `tasks.md`,
> `plan.md` and the relevant parts of `spec.md`. Before anything else, verify the repository state yourself: branch,
> HEAD, `git status`, staged files, the latest migration, `tasks.md` checkbox states, and that the files listed in the
> handoff exist. Report VERIFIED facts separately from INFERENCE and note any discrepancy with the handoff. Preserve every
> existing modified or untracked file and the protected paths; do not stage, commit, push, fetch, reset, stash or clean;
> do not touch the development database; run `*IT` tests only against the README's disposable containers. Do not edit
> files, run builds/tests, change checkboxes, or start T018/T019 until I approve. Your first task is a read-only scope
> review of T018 only.

## 11. T017 result

- **Test-only work:** `src/test/java/com/almanara/edms/document/selection/RuntimeValuesPrecedenceTest.java` (new,
  untracked) with **17 tests**. No production code, migration, existing test or checkbox was changed.
- **Reviewed and approved as test-first work.** The T017 checkbox in `tasks.md` is **still unchecked**; only T001–T007
  are checked (7). It is not to be marked complete without explicit approval.
- **Approved future contract (for T019):** `RuntimeValuesPrecedence.merge(Map<String,String> shipmentValues,
  Map<String,String> itemValues)` — a static method of a final class in package `com.almanara.edms.document.selection`,
  returning a `Map<String,String>`; a null map behaves as an empty map.
- **Covered:** shipment keys preserved when the item lacks them; item overrides; explicit `""` overrides; null item
  value = "not provided" (shipment value kept, nothing added if the shipment lacks the key); null/empty shipment and
  item maps behave as empty; immutable inputs accepted; result is a fresh, mutable, independent map; mutating either
  input after the merge, or the result, changes nothing else; the merge does not mutate its inputs; a later shipment
  change does not affect an earlier result.
- **Not covered by design:** null/blank keys, size limits, persistence, database behavior (T020/T028/T030 and others).
- **Not run.** The tests have never been compiled or executed. The real tree remains uncompilable: `mvn test-compile`
  fails on the missing T018 classes (`ShipmentCustomValuesService`, `ShipmentCustomValuesController`), and the T019
  helper `RuntimeValuesPrecedence` does not exist either. Any failure would be a compile error, not a test failure.
  No scratchpad build was made for T017.
- **Whitespace check:** `git diff --check` reported no whitespace errors; only the existing LF-to-CRLF warnings for
  already-modified tracked files.
- **Next:** wait for explicit approval before T018 or T019. T018 (V31, `Shipment.customValues`, service, controller)
  and T019 (the helper) remain not started.
