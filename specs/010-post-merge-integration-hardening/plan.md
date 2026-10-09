# Implementation Plan: Post-Merge Integration Hardening and Numbering Reconciliation

**Spec**: [spec.md](spec.md) | **Date**: 2026-10-09 | **Predecessor**: [spec 009](../009-remote-main-integration/)

## Summary

Establish an end-to-end test baseline for the merged remote features, collect the migration-history and frontend
evidence, get decisions D2–D4/FR-014, then make small, separately approved commits: migration-order test, numbering
de-duplication in code, FR-013 and sync hardening, and — only once its gate passes — the migration that retires the
duplicated `document_types` columns.

## Technical Context

- Java 21, Spring Boot 4.1 (Hibernate 7, Jackson 3), Maven 3.9 (`mvn`, no wrapper); PostgreSQL 16 schema `edms`,
  Flyway; Redis; RabbitMQ (listeners off in `*IT`).
- Tests: JUnit 5 unit tests; Testcontainers (`@Testcontainers(disabledWithoutDocker = true)`) for database tests;
  `*IT` full-stack tests need `EDMS_TEST_JDBC_URL` (research R2).
- Constraints: work on `main`; no push, reset, amend, stash, broad staging; commits only with user approval and
  message, no attribution trailer.

## Constitution Check

| Principle | How this plan complies |
|---|---|
| II Data integrity & migrations | V19–V22 never edited; any new migration numbered above V23; destructive change only after R1 evidence and approval |
| III Security | FR-013 permissions and sync data-access checks implemented as specified in spec 009 |
| IV Concurrency | FR-013 shipment-row lock + document optimistic version; numbering allocation stays one atomic statement |
| VI Testing | Failing-first tests for every defect fix; skips and 0-test classes reported |
| VII Minimal change | Remove duplication instead of redesigning; no F9 or SaaS work |

No violations.

## Project Structure

Documentation (this feature): `spec.md`, `plan.md`, `research.md`, `data-model.md`, `contracts/api-behavior.md`,
`quickstart.md`, `tasks.md`, `checklists/requirements.md`, `handoff.md`.

Source areas expected to change (subject to decisions): `document/numbering/`, `document/type/`,
`document/generated/`, `document/selection/DocumentDataAccess.java`, `document/engine/service/DocumentEngineService.java`,
`shipment/service|mapper|repository/`, `src/main/resources/db/migration/` (new files only), matching tests.

## Phases and gates

0. **Evidence and decisions (read-only)** — R1 deployment history, R5 frontend usage, R2 test environment; then
   D2–D4 and FR-014 decisions recorded through `/speckit-clarify` on this spec. Gate before any code change.
1. **End-to-end baseline** — run the three `*IT` classes on a throwaway database before changing code; triage any
   failure (pre-existing vs. merge regression) without fixing it in the same step.
2. **Migration-order test** — Testcontainers test from empty to latest (spec 009 T019–T021).
3. **Numbering in code** — remove mirroring hooks, add issued-series and length guards, adapt the document-type API
   per D3 and the default template per D4; entity stops mapping the V22 columns. No schema change.
4. **V24 (gated)** — design and test the reconciliation and drop migration only after phase 0 evidence and approval.
5. **FR-013 and sync hardening** — spec 009 T031–T036, each its own commit.
6. **Closure** — full suite plus `*IT`, handoff update.

Phases 3 and 5 both touch `GeneratedDocumentService`; run them in order, not in parallel.

## Complexity Tracking

None.
