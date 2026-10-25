# Almanara EDMS — backend

Export documentation system (master data, orders, shipments, finance, HR, document generation).
Modular monolith, one Maven module, root package `com.almanara.edms`.

## Environment
- Java 21, Spring Boot 4.1 (Hibernate 7, Jackson 3 `tools.jackson.*`), Maven 3.9 — no wrapper, use `mvn`.
- PostgreSQL 16 (schema `edms`), Flyway, Redis, RabbitMQ, Cloudflare R2 (AWS S3 SDK), LibreOffice (PDF).
- Dev is Windows; containers are Linux (`docker-compose*.yml`, `Dockerfile.*`).
- Commands: `mvn -q test -Dtest=ClassA,ClassB`, `mvn -DskipTests compile`, `git diff --check`.
- `NoClassDefFoundError` naming a bare class usually means stale IDE classes in `target/` — run `mvn clean`.
- The compiler can report success while embedding an "Unresolved compilation problem" (e.g. an invalid string
  escape): after editing main code, run a test that loads the class.

## Git safety
- The working tree often holds the user's uncommitted work. Never reset, restore, stash, checkout, or
  overwrite changes you did not make.
- Stage explicit paths only (no `git add .` / `-A`). For files mixing user changes and yours, stage only your hunks.
- Commit only when explicitly asked. Never push. No automatic branches, issues or pull requests.
- The IDE may reformat files on save; review diffs for unintended changes before reporting or committing.

## Workflow
1. Targeted inspection of only the files involved — no broad repository scans.
2. Short plan; ask when a decision belongs to the user.
3. Implement within the constitution's minimal-change rule.
4. Focused tests, then regression tests for the touched area, then compile, then `git diff --check`.
5. Review the final diff; report results, skipped tests, and anything unverified.

Keep responses concise and minimize context use.

## Coding mechanics
- Entities extend `BaseEntity`; CRUD goes through `AbstractCrudService` / `AbstractCrudController` with explicit
  filter/search/sort whitelists. REST lives under `/api/v1/...`.
- DTOs are records `XxxRequest` / `XxxResponse`. MapStruct mappers ignore id/audit fields, and an optional request
  field that maps to a NOT NULL column must not null it on update.
- Constructor injection (`@RequiredArgsConstructor`). Lombok does not copy `@Value` to constructor params — write
  the constructor explicitly when a param needs `@Value`.
- DB-specific tests use `@Testcontainers(disabledWithoutDocker = true)`.

## Constitution and Spec Kit
- Engineering invariants live in `.specify/memory/constitution.md`; they are not repeated here.
- Project status and next step: `specs/000-project-roadmap/roadmap.md` (grants no permissions).
- Developer handoff (baseline state, Flyway has no target pin, deferred work): `specs/000-project-roadmap/handoff.md`.
- Feature artifacts (spec, plan, tasks) live in `specs/<NNN-feature>/`.
- Spec Kit is optional: use it for new features and cross-module changes, not for small isolated bugs or small
  changes (use the workflow above). Use the minimum workflow for the change; generate optional artifacts only
  when they are useful.
- Guardrails: do not install or enable the Spec Kit git extension; `/speckit-taskstoissues` needs explicit
  approval; `/speckit-implement` must not modify `.gitignore` or `.dockerignore` (skip that generated step).
- Git safety above always takes precedence: no branches, commits, pushes or GitHub issues unless asked.
