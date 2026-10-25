# Almanara EDMS — Developer handoff

Written for: the developer continuing Almanara EDMS. Date: 2026-10-25. This file records state; it grants no
permission. Authoritative records: Spec 011 `decisions.md` §31 and `evidence.md` EV-BC-1..14.

**Status when written: the baseline described below is PROPOSED and UNCOMMITTED.** At the time of writing, `main` is
at `eefc550` and none of the changes below is committed or pushed. Staging, each commit, any fetch and the push each
require separate explicit owner approval. Check `git log` and the remote for what was actually committed.

## 1. Proposed baseline
- Starting point: `main` at `eefc550` (local HEAD and the local `origin/main` ref on 2026-10-25; GitHub not re-checked).
- Proposed additions (Spec 011 §31 BC-D7): removal of the Flyway target pin with updated `FlywayTargetGuardTest` and
  `FlywayTargetPostgresTest`; records and documentation corrections; this handoff; the deferred plans of Specs 012, 013
  and 014; the parked Ledger files under `specs/012-bulk-generation-ledger/parked-c7/`.
- Stack: Java 21, Spring Boot 4.1.1, PostgreSQL 16 (schema `edms`), Flyway 12.4, Redis, RabbitMQ, Cloudflare R2,
  LibreOffice. Working rules: `CLAUDE.md` and `.specify/memory/constitution.md`.

## 2. Database migrations: read this first
- **Flyway has no target pin.** When Flyway is enabled (it is, in all three properties files) and application startup
  reaches the migration step, Flyway discovers migrations at `classpath:db/migration` (source:
  `src/main/resources/db/migration`) and may apply pending ones to the connected database; today the chain is V1-V32.
  **Starting the application against a non-disposable database can therefore change that database.**
- Validation runs before migration (`validate-on-migrate=true`). A validation error that is not ignored, or a failed
  migration, is expected to make startup fail. Because `ignore-migration-patterns=*:future`, applied migrations newer
  than any file on the classpath are not reported by validation (INFERENCE from Flyway's documented behaviour).
- **V33 (the Ledger migration) is parked, not active:**
  `specs/012-bulk-generation-ledger/parked-c7/src/main/resources/db/migration/V33__create_bulk_generation_ledger.sql`
  is outside `classpath:db/migration`. Do not copy it back and do not apply it: its triggers refuse DELETE and
  TRUNCATE, so once applied it is hard to undo. When Ledger work begins, review the design and recreate or revise its
  migrations under a separately approved scope (Spec 011 §31 BC-D4).
- A migration you add to `src/main/resources/db/migration` may be applied the next time the application starts against
  any database, including your development database. Review it first. Flyway's `migrate` does not roll back an applied
  migration; reversing one needs a separately reviewed change (for example a new forward migration or manual DDL).
  This project has only versioned `V` migrations and no undo scripts. Never edit an applied migration (checksum
  validation).
- If you remove or rename a migration file, stale copies may remain in build output (`target/classes`) and still be
  discovered; in that case `mvn clean` removes the stale build output. `FlywayTargetGuardTest` checks that the migration
  file paths on the test classpath match the source folder (names only, not contents). Neither replaces checking the
  runtime classpath and the database's `flyway_schema_history`.
- With your first new migration, update `FlywayTargetPostgresTest` (expected versions 1..32), and
  `V1ChainPostgres.TARGET` (`"32"`), used by 12 Testcontainers tests that otherwise do not apply the new migration.
- Flyway configuration policy and the tested Compose constraints (three permitted Compose Flyway entries; what is
  test-enforced and what is operational policy): `docs/operations/admin-operations-guide.md` §5.1.

## 3. Tests and databases
- Testcontainers tests start their own `postgres:16-alpine` containers. `V1ChainPostgres` and
  `FlywayTargetPostgresTest` bind them to a random loopback port and assert they are not connected to
  `almanara_edms_dev`. For the whole test tree, a static search on 2026-10-25 found no fixed host port and no reference
  to `localhost:5432` or the DEV database; the isolation of every Testcontainers test was not reviewed individually.
- The full-stack ITs (`EdmsApiIntegrationTest` subclasses) run only when `EDMS_TEST_JDBC_URL` is set. They use that
  database with `spring.flyway.clean-disabled=false`, so Flyway may clean it; the base class says never to point it at
  a database you care about. Use a dedicated, disposable PostgreSQL 16 only.

## 4. Database status
- `almanara_edms_dev` (local Docker container `edms-postgres`): at the authorized read-only check on 2026-10-25,
  V1-V32 applied, no V33 row, no `bulk_generation_*` tables (EV-BC-1; the raw output was not saved, so the retained
  record is a transcription). Not re-checked since; its current state is unknown.
- No staging, UAT or production database exists (owner statement, 2026-10-21; not re-checked).
- Owner decision (BC-D4): no database migration is run under the baseline-closure decisions.

## 5. Deferred work (plans kept; nothing implemented in the proposed baseline)
| Feature | Plan | State |
|---|---|---|
| Bulk-generation request Ledger (C-7) | `specs/012-bulk-generation-ledger/` | out of scope for this version; assessment only; earlier implementation and V33 parked unchanged under `parked-c7/` (`SHA256SUMS.txt`), not to be deleted or relocated; not compiled, not at `classpath:db/migration`; O-02 open; future migrations to be recreated or revised under a separately approved scope |
| Monitoring / Platform Operations | `specs/013-monitoring-platform-operations/` | deferred; planning documents only. Its `evidence.md` holds REPORTED runs of an uncommitted implementation and does not show that Monitoring is implemented, approved or verified; that implementation is not in the repository |
| Notification Center | `specs/014-notification-center/` | deferred; architecture proposal only |

## 6. Verification status
- Verified on 2026-10-25 in an isolated copy of `eefc550` plus the Flyway change only (EV-BC-5..9):
  `mvn -q test-compile`; focused migration tests; three Testcontainers tests; full `mvn test` with 279 classes,
  2,589 tests, 0 failures, 0 errors, 0 skipped (Oracle JDK 21.0.10). Records, plans and parked files were not part of
  that copy.
- **UNVERIFIED / NOT RUN:** the 11 full-stack integration test classes (EV-BC-10). HTTP, login and API flows are not
  verified for this baseline.
- Not verified: Docker image builds, deployment, external services (R2, Microsoft Graph), and the configuration
  sources of any real deployment.

## 7. Known risks and gaps
- **Java patch level (not fixed):** tests ran on Oracle JDK 21.0.10; the existing dev image declares Temurin
  `jdk-21.0.7+6`; Docker Hub reported no update of `Dockerfile.dev`'s base tag since 2025-06-03. Oracle and OpenJDK
  published Java SE 21 security advisories in October 2026; what they cover, and what is unknown (notably any Temurin
  build's status), is in EV-BC-12. Decide the JDK and images before any deployment.
- Docker images use floating tags.
- Not deployment-ready: no deployment target exists; Spec 011 `release-readiness.md` §4 checks remain unverified.
  Release and deployment each require separate explicit owner approval.

## 8. Not in the repository (owner's machine only)
Excluded from the proposed baseline and uncommitted: the Monitoring implementation (Spec 013), C-0 (a strengthened
`OutboxFastPathAsyncTest`), D1 (compiler-warning cleanup in `GlobalExceptionHandler` and 20 tests), and local session
and tooling files. Ask the owner if you need them.

## 9. Open decisions
Spec 011 §31 BC-D2 (O-02) and BC-D9; roadmap §2, §8.3 and §13 (Phase 4 stays BLOCKED); Spec 012 gate 1.2; Spec 013
PO-1..PO-6; Spec 014 ND-*.
