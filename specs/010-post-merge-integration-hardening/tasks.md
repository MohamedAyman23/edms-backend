# Tasks: Post-Merge Integration Hardening and Numbering Reconciliation

**Input**: [spec.md](spec.md), [plan.md](plan.md), [research.md](research.md), [data-model.md](data-model.md),
[contracts/api-behavior.md](contracts/api-behavior.md), [quickstart.md](quickstart.md), [handoff.md](handoff.md)

**Rules for every task**: work on `main`; no branches, pull, push, stash, reset, restore, amend or rebase. Stage
explicit paths only. Commit only when the user approves and gives the message (no attribution trailer). Never stage
`EDMS-BUG-AUDIT.md`, `SECURITY-HANDOFF.md`, `specs/004-…`, `specs/006-…` unless asked. No database access beyond
what the user authorizes; never point `*IT` tests at `almanara_edms_dev`. Each defect fix gets a test that fails
before the fix. A task is complete only when its acceptance evidence is recorded, not because related code exists.

**GATE** = stop for the user's answer or approval. `(009 Txxx)` = the spec 009 task this continues.

## Phase 1: Setup (read-only)

- [x] T001 Confirm the baseline in [handoff.md](handoff.md): `git status -sb`, `git rev-parse HEAD` (expect `cf34d55…`), 13 ahead / 0 behind, five untracked items; `git fetch origin` only if the user allows; report any drift — done 2026-10-09: HEAD `cf34d55`, ahead 13 / behind 0, 0 tracked changes, the five items plus this spec directory untracked; no fetch (not authorized); no drift
- [ ] T002 Read [handoff.md](handoff.md), this spec's artifacts, and spec 009's "Closure status", §0, FR-009–FR-013 and contracts; do not repeat the merge or security audits

## Phase 2: Evidence and decisions (blocks all code changes)

- [ ] T003 GATE Q1: ask the teammate which shared or deployed databases applied `origin/main` V19–V22 or the pre-merge V12–V17 (names in [research.md](research.md) R1), and whether a deployed environment exists; record each answer with date and source in R1 — partial 2026-10-09: teammate confirmed no code changes beyond `origin/main` (code only); database question still open; user confirmed 2026-10-09 they ran no migrations beyond the stated commit in their own environment (own environment only); shared/staging/demo/production history still unanswered
- [ ] T004 GATE: for each database the user authorizes, read `edms.flyway_schema_history` in a read-only session (same procedure as 009 T004) and record it in R1; inspect nothing else
- [x] T005 [P] GATE Q2: ask whether the frontend uses document-type numbering fields, `defaultTemplateId`, `POST/DELETE /shipments/{id}/documents/{docId}` or shipment `documentIds` (or get authorization to inspect the frontend repository); record in R5 (009 T005) — done 2026-10-09 with the user-approved scope (backend evidence only; no frontend source in this repo): see R5; external client usage remains unknown
- [x] T006 [P] GATE Q3: agree the throwaway PostgreSQL and Redis for `*IT` runs (proposal in [quickstart.md](quickstart.md) §1); record in R2 — done 2026-10-09: user approved disposable PostgreSQL + Redis; configuration verified (R2)
- [x] T007 GATE: run `/speckit-clarify` on this spec for D2/FR-014, D3 and D4 using R1, R3 and R5; record the answers in this spec (009 T003) — done 2026-10-09: D2/FR-014, D3 = B, D4 = B recorded in spec.md Clarifications; new open item Q4 (missing-field semantics)
- [ ] T008 Record the FR-015 decision (formatting committed separately as `7adcd66`) in spec 009 `spec.md` FR-015, documentation only; GATE: user approval of the wording

## Phase 3: User Story 1 — End-to-end baseline (P1) 🎯 MVP

- [x] T009 [US1] GATE: approve starting the throwaway containers from quickstart §1 (never `edms-postgres`) — done 2026-10-09: user approval; ports 55432/56379 checked free; containers `edms-it-postgres-010`, `edms-it-redis-010`
- [x] T010 [US1] Run `DocumentTypeIT`, `ShipmentDocumentIT`, `TemplateUploadIT` per quickstart §1 on the unchanged merge; record exact command and per-class tests/failures/errors/skipped; each must report more than 0 tests; stop and remove the containers — done 2026-10-09: 14 tests run (DocumentTypeIT 10, ShipmentDocumentIT 3, TemplateUploadIT 1), 0 failures, 0 errors, 0 skipped; isolated target proven; containers and their volumes removed (R2)
- [x] T011 [US1] For each failure, record whether it is pre-existing remote behavior, a merge regression, or environment; fix nothing in this task — done 2026-10-09: no failures to triage

## Phase 4: User Story 5 — Migration order (P3, needed before any new migration) (009 T019–T021)

- [x] T012 [US5] Verify `src/main/resources/db/migration` has exactly one file per version, V1–V23 — done 2026-10-09: versions 1–23, no duplicates, no other files
- [ ] T013 [US5] Add `src/test/java/com/almanara/edms/migration/FlywayMigrationOrderPostgresTest.java` (`@Testcontainers(disabledWithoutDocker = true)`): empty database migrates to the latest version; `EMPLOYEE_SENSITIVE_READ` and `SYSTEM_METRICS_READ` exist and are granted to ADMINISTRATOR only
- [ ] T014 [US5] Run T013; report skips; GATE: commit

## Phase 5: User Story 3 — Numbering single source of truth in code (P2) — needs T007

- [x] T015 [US3] Failing-first test `src/test/java/com/almanara/edms/document/type/DocumentTypeServiceNumberingTest.java`: updating a type's name/description does not modify, deactivate or 409 its configuration (009 T022) — done 2026-10-09: 8-test class; 6 failed on the unchanged code (counter deactivated, partial update lost, identical settings 409, fields dropped silently), 8/8 pass after T016–T018
- [x] T016 [US3] Failing-first tests + implementation in `src/main/java/com/almanara/edms/document/numbering/NumberingService.java`: refuse scheme changes once `current_sequence > 0` (409); refuse schemes longer than 50 characters (400) — done 2026-10-09: length check added to create/update configuration and the pass-through (2 tests failed first); the issued-series guard already existed after the merge — 2 regression tests added
- [x] T017 [US3] Remove `adoptScheme`/`publishSchemeTo` from `document/numbering/entity/NumberingConfiguration.java` and `configureScheme` plus the pre-allocation copy from `NumberingService.java`; allocation SQL unchanged (009 T023–T024) — done 2026-10-09: `adoptScheme`, `publishSchemeTo`, `configureScheme` and the pre-allocation copy removed; allocation SQL unchanged
- [x] T018 [US3] GATE: Q4 missing-field semantics approved (done 2026-10-09, spec.md Clarifications), with failing-first tests for them; then apply D3 (pass-through) to `document/type/DocumentTypeService.java`, `entity/DocumentType.java`, `dto/DocumentTypeRequest.java`, `dto/DocumentTypeResponse.java`, `DocumentTypeMapper.java`; keep the issued-numbers delete guard in `DocumentTypeRepository.java` (009 T025–T026) — done 2026-10-09: `NumberingService.applyDocumentTypeNumbering` (null = unchanged) and `findActiveByDocumentTypeIds`; entity no longer maps the V22 columns; responses read numbering from the active configuration; delete guard unchanged. Implementation details for review: research R3; review follow-up 2026-10-09 (user-approved, contracts "Document-type numbering details"): response-default round trip no-op, blank prefix without an active configuration = omitted, blank/absent suffix equal, soft-deleted configuration never edited (409) — 12 tests in `DocumentTypeServiceNumberingTest` (6 failed first) + 1 in `NumberingServiceTest`; 30/30; full suite 1,459 tests, 0 failures/errors/skips (`*IT` 0 there, not rerun on the throwaway database)
- [x] T019 [US3] Apply D4 to `document/generated/GeneratedDocumentService.java` (default-template fallback) (009 T027) — done 2026-10-09: no code change (D4 keeps the fallback); covered by `DocumentTypeIT` default-template test
- [x] T020 [US3] Update `DocumentTypeIT`, `ShipmentDocumentIT`, `TemplateUploadIT` to configure numbering per D3; rerun them as in T010 (009 T029) — done 2026-10-09: `DocumentTypeIT` updated to Q4 (suffix omitted = unchanged; PUT without numbering on an issued series = 200 no-op; explicit-null fields; no numbering on `document_types`; >50-character scheme 400); disposable run: DocumentTypeIT 11, ShipmentDocumentIT 3, TemplateUploadIT 1 — 15 tests, 0 failures/errors/skips
- [ ] T021 [US3] Run quickstart §2 and the full suite; GATE: commit (009 T030) — rerun 2026-10-10 after the review follow-up and T034: full suite 1,463/0, `*IT` 15/15 on disposable containers (removed); tests done 2026-10-09: full suite 169 classes, 1,446 tests, 0 failures/errors/skips (the 3 `*IT` ran 0 there; 15/15 in the disposable run); `git diff --check` clean. Commit not made: awaiting approval and message

- [x] T034 [US3] Counter write-back race: reproduced 2026-10-09 by `src/test/java/com/almanara/edms/document/numbering/NumberingCounterRacePostgresTest.java` (research R6); design approved 2026-10-10 — done 2026-10-10: `current_sequence` mapped `updatable = false`; `findByIdForUpdate` / `findByDocumentTypeIdForUpdate` (PESSIMISTIC_WRITE) used by `updateConfiguration` and `applyDocumentTypeNumbering` before the issued-series guard; allocation SQL unchanged. Race test 4/4 (2 rewind + 2 stale-guard tests on real PostgreSQL); revert checks: without `updatable = false` the 2 rewind tests fail, without the lock the 2 guard tests fail. Disposable `*IT` rerun 15/15 (DocumentTypeIT 11, ShipmentDocumentIT 3, TemplateUploadIT 1); full suite 1,463 tests, 0 failures/errors/skips; `git diff --check` clean. Not committed
- [ ] T035 [US3] Allocation from a soft-deleted configuration (isolation scope item 3): current behavior and callers documented in research R6; GATE: decide refusal and compatibility before any change. Requirement added 2026-10-10: soft-deleted configurations and soft-deleted or previously issued documents must never cause an allocated number to be reused (1–4 allocated and soft-deleted → next is 5). Verified 2026-10-10: soft deletion keeps the counter; regression test `NumberingCounterRacePostgresTest.softDeletionNeverRewindsTheCounter` passes (5/5). The hard-delete paths that could lose the counter are guarded by T036 (2026-10-10). Whether a soft-deleted configuration may allocate stays a separate decision

- [x] T036 [US3] Numbering-history guards (approved 2026-10-10; scope widened from the purge guard to three guards) — done 2026-10-10, uncommitted: "issued" = `current_sequence > 0 OR current_period IS NOT NULL` (verified for all reset policies: a YEARLY/MONTHLY restart at `sequence_start` 0 leaves the counter at 0, and the column has no CHECK), as `NumberingConfigurationRepository.hasIssuedNumbers`; (1) `purgeConfiguration` takes the row lock and refuses an issued configuration (409); (2) `DocumentTypeRepository.hasNumberingConfiguration` no longer requires `active`, so a soft-deleted issued configuration blocks document-type delete/purge; (3) `updateConfiguration` refuses moving an issued configuration to another type (409). 7 PostgreSQL tests in `NumberingCounterRacePostgresTest` (4 failed first: issued purge, period-zero purge, soft-deleted type delete/purge, issued move; 3 unissued-behavior tests passed before and after); class 12/12; targeted set 56/56; disposable `*IT` 15/15 (containers removed); full suite 1,471, 0 failures/errors/skips; `git diff --check` clean. Lock timeout stays optional and deferred

## Phase 6: User Story 2 — Retire V22's numbering columns (P1, blocked) — needs T003/T004, T007, T021

- [ ] T022 [US2] GATE: write the reconciliation rule from R1 evidence (which value wins when `document_types` and `numbering_configurations` differ, per database) and get approval; no copying of type values over configurations without it
- [ ] T023 [US2] Failing-first Testcontainers test: (a) fresh database migrates through the new version; (b) a database seeded at V22 with differing values ends with the approved configuration values and without the V22 numbering columns
- [ ] T024 [US2] Add `src/main/resources/db/migration/V24__drop_document_type_numbering_duplicates.sql` (number above every existing version; `IF EXISTS`; `default_template_id` per D4); never edit V22; GATE: commit (009 T028)

## Phase 7: User Story 4 — FR-013 and sync hardening (P2) — spec 009 rules unchanged

- [ ] T025 [US4] Failing-first sync authorization tests and fix: `/data`, `/snapshot`, `unsync` honor `DocumentDataAccess` incl. shipment-derived tables; `SHIPMENT_READ` to link (009 T031–T032); GATE: commit
- [ ] T026 [US4] Failing-first test + fix: snapshot/runtime-value edits only in `DRAFT`/`FAILED` (009 T033); GATE: commit
- [ ] T027 [US4] Failing-first test + fix: unsynced generation does not need live source rows (009 T034); GATE: commit
- [ ] T028 [US4] Failing-first test + fix: snapshot validated against registered tables; before/after audit of snapshot and runtime values (009 T035); GATE: commit
- [ ] T029 [US4] Implement FR-013 exactly as spec 009 T036 and its contracts specify (409 rules, lifecycle, permissions, active-only atomic replace-all, shipment-row locking protocol, cache eviction, purge behavior), with every test listed there; GATE: commit
- [ ] T030 [US4] GATE (deferred): removal of `shipment_documents` stays behind spec 009 T047; not in scope without separate approval

## Phase 8: Closure

- [ ] T031 Run quickstart §2, the full suite and the three `*IT` classes; `git diff --check`; report counts, skips and 0-test classes
- [ ] T032 Update [handoff.md](handoff.md) with commits and results; mark spec 009 transferred tasks with their outcome (009 T044–T045)
- [ ] T033 GATE: push only on explicit user instruction

## Dependencies & Execution Order

- Phase 1 → Phase 2. T003–T006 can run in parallel; T007 needs T003 (as far as answered) and T005.
- Phase 3 needs T006 and T009. Run it before any code change (baseline).
- Phase 4 any time after Phase 1; it must precede T024.
- Phase 5 needs T007 and Phase 3. Phase 6 needs T003/T004 answers, T007 and Phase 5.
- Phase 7 needs Phase 3; it touches `GeneratedDocumentService` like T019, so run after Phase 5.
- Out of scope (parked in spec 009): F9 (009 T037–T039), AUTH-04, OPS-04, OPS-01, deferred observations (009 T040–T043).
