# Almanara EDMS — Developer handoff

Written for: the developer continuing Almanara EDMS. Date: 2026-10-25. This file records state; it grants no
permission. Authoritative records: Spec 011 `decisions.md` §31 and `evidence.md` EV-BC-1..14.

**Status when written: the baseline described below is PROPOSED and UNCOMMITTED.** At the time of writing, `main` is
at `eefc550` and none of the changes below is committed or pushed. Staging, each commit, any fetch and the push each
require separate explicit owner approval. Check `git log` and the remote for what was actually committed.

**Update 2026-10-25 (after the 2026-10-25 commits):** the baseline was committed as `a7e9315`, `c130e27`, `a8bb4aa`, `8add10d`,
followed by `3fe2f6b` (security: loopback ports, required dev credentials, API docs off by default), `8449d19` (C-0)
and `1f76839` (D1), then `7b8ada1` (records reconciled) and `66a923b` (Monitoring archive committed as PARKED
material). `main` and GitHub `main` are at `66a923b` (VERIFIED 2026-10-25: local refs and `git ls-remote`).
Sections 1-7 describe the baseline as proposed, except section 5 (updated); sections 8-10 are updated. Current
register: roadmap section 14.

**Update 2026-10-30:** Spec 015 (numbering formats, manual numbers, derived download file names, V34) and the test
harness changes (loopback-bound Testcontainers; `*IT` classes on disposable containers) are committed on top of
`d472d05` together with their records (roadmap 14.6; `git log` for the hashes). Sections 2, 3, 6, 7 and 8 carry
2026-10-30 notes. Java 21 gate: Spec 015 D15-17 is OPEN for the committed tree (no eligible runtime; section 7).

**Update 2026-10-31:** documentation reconciliation (owner instruction of 2026-10-31; documentation only). Start
with `maintainer-handover.md` in this folder for the consolidated state, open items, Go-Live blockers (SEC-01,
GF-01..GF-04) and next steps; details in section 11 below, roadmap section 15 and Spec 011 `decisions.md` §32.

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
  `src/main/resources/db/migration`) and may apply pending ones to the connected database; today the chain is V1-V32
  and V34 (Spec 015; version 33 unused, D15-09). Updated 2026-10-30.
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
- With your next new migration (number it above 34), update `FlywayTargetPostgresTest` (expected versions 1..32 and
  34) and `V1ChainPostgres.TARGET` (`"34"`), used by Testcontainers tests that otherwise do not apply the new migration.
  The parked Ledger V33 cannot be restored as version 33 once V34 is applied (Spec 015 plan §5).
- Flyway configuration policy and the tested Compose constraints (three permitted Compose Flyway entries; what is
  test-enforced and what is operational policy): `docs/operations/admin-operations-guide.md` §5.1.

## 3. Tests and databases
- Testcontainers tests start their own `postgres:16-alpine` containers. `V1ChainPostgres` and
  `FlywayTargetPostgresTest` bind them to a random loopback port and assert they are not connected to
  `almanara_edms_dev`. For the whole test tree, a static search on 2026-10-25 found no fixed host port and no reference
  to `localhost:5432` or the DEV database; the isolation of every Testcontainers test was not reviewed individually.
- The full-stack ITs (`EdmsApiIntegrationTest` subclasses) run on disposable, loopback-bound PostgreSQL 16, RabbitMQ
  and Redis Testcontainers (changed 2026-10-29; previously an external database named by `EDMS_TEST_JDBC_URL`). They
  skip without Docker and read no database settings from the environment. No RabbitMQ listener runs in them
  (`IntegrationHarnessIT` checks it). Every test container publishes its ports on `127.0.0.1` only
  (`LoopbackContainers`, enforced by `TestContainerLoopbackGuardTest`); set `TESTCONTAINERS_RYUK_DISABLED=true` to
  keep Ryuk's port off other interfaces. Run instructions: `README.md` "Running the tests".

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
| Monitoring / Platform Operations | `specs/013-monitoring-platform-operations/` | deferred; planning documents only. Its `evidence.md` holds REPORTED runs of an uncommitted implementation and does not show that Monitoring is implemented, approved or verified. That implementation is parked under `specs/013-monitoring-platform-operations/parked-impl/`, committed as preservation material in `66a923b` (roadmap 7.4, 14.3); it is not compiled, not active and not approved for reapplication; its patch does not apply to `1f76839` and needs a reviewed three-way merge; PO-1..PO-6 and MON-D5/MON-D6 stay open; MD-1..MD-6 are recorded (Spec 013 `decisions.md` §7), none resolved by the owner |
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
- **2026-10-30, current tree (the committed Spec 015 + harness tree):** full `mvn test` in an isolated copy, 294
  classes, 2,823 tests, 0 failures, 0 errors, 0 skipped, no zero-test class, all 12 `*IT` classes executed, all
  container ports on loopback (VERIFIED; evidence kept outside the repository). Runtime: Amazon Corretto 21.0.13.0.11,
  which is **not eligible** for the Java 21 gate (section 7), so this is non-qualifying evidence. The earlier HTTP/API
  gap above is narrowed by these `*IT` runs and the Spec 015 E2E; deployment items stay not verified.

## 7. Known risks and gaps
- **Java patch level (not fixed):** tests ran on Oracle JDK 21.0.10; the existing dev image declares Temurin
  `jdk-21.0.7+6`; Docker Hub reported no update of `Dockerfile.dev`'s base tag since 2025-06-03. Oracle and OpenJDK
  published Java SE 21 security advisories in October 2026; what they cover, and what is unknown (notably any Temurin
  build's status), is in EV-BC-12. Decide the JDK and images before any deployment.
  Owner instruction (2026-10-30): keep the Java 21 configuration unchanged, do not install Oracle JDK, change no
  Java or Docker configuration, and wait for a free Java 21 distribution or build that officially fixes
  CVE-2026-91403 and CVE-2026-114820. None is available on this workstation (Corretto 21.0.13.0.11 is dated
  2026-10-20, before both fixes); Spec 015 D15-17 stays OPEN until the suite passes on such a build.
- Docker images use floating tags.
- Not deployment-ready: no deployment target exists; Spec 011 `release-readiness.md` §4 checks remain unverified.
  Release and deployment each require separate explicit owner approval.

## 8. Not in the repository (owner's machine only)
Updated 2026-10-25: C-0 (`8449d19`) and D1 (`1f76839`) are now committed and on GitHub `main` (VERIFIED 2026-10-25, `git ls-remote`).
The 11 Monitoring archive paths were committed in `66a923b` (roadmap 7.4). Still only on the owner's machine,
untracked: the 32 never-commit paths (roadmap 7.1: `.claude` agent and settings files, `EDMS-BUG-AUDIT.md`,
historical Spec 004/006/009/010 files, the Spec 011 pre-rebuild archive). A local backup exists outside the
repository (roadmap 8.4, 8.5; not off-machine). `EDMS-BUG-AUDIT.md` and
`.claude/settings.json` are never-commit paths (roadmap 7.1); RECOMMENDATION, not an owner decision: do not share or
quote them without an owner decision (roadmap 7.3). Ask the owner if you need them.
2026-10-30: also local-only and unpublished (roadmap 14.6): `.claude/agents/haiku-lookup.md` (same class as the two
never-commit agent files), the raw DEV audit `specs/015-…/evidence/opdb015-DEV-20261027T1442Z.txt` (its summary is
committed), the git-ignored `.specify/feature.json` (F8) and `generate_master_data.py`.

## 9. Open decisions
Spec 011 §31 BC-D2 (O-02) and BC-D9; roadmap §2, §8.3 and §13 (Phase 4 stays BLOCKED); Spec 012 gate 1.2; Spec 013
PO-1..PO-6; Spec 014 ND-*. Added 2026-10-25: C-0 closure records (roadmap F15);
D2 line endings for the parked archives' checksums (roadmap F16); production credentials and Compose invocation
(BR-010).

## 10. Development environment security (2026-10-25, `3fe2f6b`)
- The dev compose files now require `DB_PASSWORD`, `REDIS_PASSWORD`, `RABBITMQ_USER` and `RABBITMQ_PASSWORD` (no
  defaults), a git-ignored `secrets/redis-auth.conf` for Redis, and publish datastore and debug ports on `127.0.0.1`
  only. API documentation needs `API_DOCS_ENABLED=true` (local runs only). Setup:
  `docs/deployment/environment-variables.md`.
- Static configuration tests and offline unit tests only (roadmap 14.2). The Redis password file, its permissions,
  Redis authentication and the healthchecks have not been run anywhere. INFERENCE (the images' documented
  first-start behaviour; not checked against the live volumes): existing volumes keep their old database password
  and RabbitMQ users, so align them before switching. Production is unchanged (BR-010).

## 11. Reconciliation (2026-10-31, appended)
- Spec 011 gates passed; Spec 011 is **not** declared closed; owner closure recommendation: Spec 011 `decisions.md`
  REC-D17. Phase 4 stays BLOCKED; Go-Live is blocked by SEC-01 and GF-01..GF-04 (Spec 011 `release-readiness.md`
  §6.1) and the external prerequisites of its §4.
- Deferred items were transferred, not resolved: Ledger items to Spec 012 `decisions.md` §6, Monitoring items to
  Spec 013 `decisions.md` §9; O-01 waits for the owner (REC-D4).
- Section 9 additions: REC-D4 (O-01), REC-D7 (C-0 interrupt proof), REC-D8 (a) (evidence preservation), REC-D15
  (`8e7209c` unverified). Consolidated guide: `maintainer-handover.md`.
- Owner decisions later on 2026-10-31 (Spec 011 `decisions.md` §33): O-01 stays in Spec 013 with a dependency on DEC-07
  (Spec 012); C-0 stays RECORDED and §24.9 OPEN; the `8e7209c` gap is accepted; EV-BC-13 needs durable preservation;
  Spec 011 is not ready to close (REC-D23).
- Later owner decisions on 2026-10-31 (Spec 011 `decisions.md` §34): C-0 / §24.9 is closed on existing retained
  Surefire reports (REC-D26); EV-BC-13 is closed by the accepted copy
  `D:\AlmanaraEDMS\spec011-evidence\baseline-closure-20261025\` and the count reconciliation (REC-D24, REC-D25). Spec 011
  is not declared closed; recommendation REC-D27 (replaces REC-D23).
- Go-Live remediation (2026-10-31, owner authorization; working tree, uncommitted): SEC-01 and GF-01..GF-04 remediated
  and verified, CLOSED (Spec 011 `decisions.md` §35, `evidence.md` EV-GL-1..EV-GL-10, `release-readiness.md` §7). New
  setting `GOVERNMENT_FILE_RETENTION_PERIOD` (unset = no government file can be purged). Spec 011 formal closure,
  release-readiness §4 prerequisites (incl. real R2), Phase 4 and deployment are unchanged.
- Final Go-Live remediation (2026-10-31, owner decisions; working tree, uncommitted): `GOVERNMENT_FILE_RETENTION_PERIOD`
  is removed again (no retention gate); new migrations V35 (`roles.system_key`, stops if a custom role holds
  `SHIPMENT_PURGE`) and V36 (`government_file_storage_cleanups`), not applied to DEV; new optional setting
  `app.government-files.storage-cleanup.retry-interval-ms` (default 60000). Spec 011 `decisions.md` §36.
