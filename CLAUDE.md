# Almanara EDMS — backend

Export Documentation Management System: master data, orders, shipments, finance, HR, and generation of export documents (Excel/Word/PDF) from templates.

## Stack
- Java 21, Spring Boot 4.1 (Hibernate 7, Jackson 3 `tools.jackson.*`), Maven 3.9 — no wrapper, use `mvn`.
- PostgreSQL 16 (schema `edms`), Flyway, Redis (cache, JWT blacklist), RabbitMQ (document generation, email), Cloudflare R2 via AWS S3 SDK, LibreOffice for PDF conversion.
- Dev environment is Windows; containers are Linux (see `docker-compose*.yml`, `Dockerfile.*`).

## Architecture
Modular monolith, one Maven module, root package `com.almanara.edms`.
- `common`: base entity/repository/CRUD service/controller, config, exceptions, outbox, filtering.
- Master data (flat packages: `bank`, `customer`, `port`, …) and layered feature modules (`document`, `finance`, `hr`, `order`, `shipment`, `security`, `reporting`, `email`, `file`, `settings`, `audit`).
- **Document Engine (`document/engine` + `document/template`, `numbering`, `generated`, `selection`, `signature`) is core infrastructure.** Treat changes there as high-risk.

### Boundaries
- Do not add new cross-module dependencies. Existing cycles (customer↔order, document↔finance) and `common` → feature imports are known debt; do not deepen them.
- Feature-specific types do not belong in `common`.

## Conventions
- Entities extend `BaseEntity` (UUID id, auditing, `@Version`, soft delete via `is_active`). Delete = soft, purge = hard; referenced master data must not be removed.
- CRUD via `AbstractCrudService` / `AbstractCrudController`; filterable/searchable/sortable fields are explicit whitelists.
- DTOs are records named `XxxRequest` / `XxxResponse`; MapStruct mappers ignore id/audit fields.
- Constructor injection (Lombok `@RequiredArgsConstructor`). Lombok does not copy `@Value` to constructor params — write the constructor explicitly when a param needs `@Value`.
- REST under `/api/v1/...`; every endpoint has `@PreAuthorize("hasAuthority('RESOURCE_ACTION')")`.
- Time-dependent logic takes an injected `Clock`; never rely on server default time zone.
- Counters/sequences: one atomic SQL statement (e.g. `UPDATE … RETURNING`), never read-modify-write.

## Database / Flyway
- Schema changes only through a new migration `V{n}__description.sql` in `src/main/resources/db/migration`. Never edit an applied migration.
- `ddl-auto=validate`: entities and migrations must match.
- `out-of-order=false` + `ignore-migration-patterns=*:missing,*:ignored`: a migration numbered below one already applied is **silently skipped**. Check the highest existing version (including untracked files) before numbering, and call out deployment-order dependencies.
- Data migrations must preserve existing business data (e.g. issued numbers must never repeat).

## Document generation correctness
- Flow: API → DB + outbox → RabbitMQ → `DocumentGenerationConsumer` → render → optional PDF → R2 → status. Allowed status transitions are defined in `GeneratedDocumentService.validateStatusTransition`; keep every status change consistent with it.
- Renderers are two-pass: expand repeating blocks, then fill using the **final block coordinates recorded during expansion** — never recompute from template metadata afterwards.
- Excel formulas: copy/shift with POI's formula parser and shifter, never regex. Never heuristically rewrite native formulas; aggregates over blocks use explicit `{{formula:…@table.field…}}` tokens.
- External processes (LibreOffice) must have enforced timeouts and must not block on output.
- Every engine change needs a focused regression test that builds the template in memory (POI) and asserts the output, including multiple blocks, multi-row blocks, and zero records where relevant.

## Security & tenancy
- No multi-tenancy yet (no `tenant_id`). Do not introduce tenancy speculatively, and do not add new global assumptions to queries, cache keys, or R2 storage keys — keep them centrally constructed so scoping can be added later.
- Permission checks are per endpoint; owner-scoped resources (e.g. signatures) must stay owner-checked. New user-owned data needs ownership checks, not just permissions.
- `DataFetcherService.TABLE_ENTITY_MAP` exposes tables to document generation for anyone with `DOCUMENT_GENERATE`; adding a table is a security decision. Never expose security/user tables.
- Never commit secrets; configuration comes from environment variables.

## Testing
- JUnit 5, Mockito, AssertJ; prefer plain unit tests without a Spring context.
- DB-specific SQL/migrations: Testcontainers with `@Testcontainers(disabledWithoutDocker = true)`. **A skipped test is not a pass** — report skips.
- Commands: `mvn -q test -Dtest=ClassA,ClassB`, `mvn -DskipTests compile`, `git diff --check`.
- `NoClassDefFoundError` naming a bare class usually means the IDE wrote stale classes into `target/` — run `mvn clean`.

## Git safety
- The working tree often holds the user's uncommitted work. Never reset, restore, stash, checkout, or overwrite changes you did not make.
- Stage explicit paths only (no `git add .` / `-A`). For files mixing user changes and yours, stage only your hunks.
- Never commit or push unless explicitly asked.
- The IDE may reformat files on save; review diffs for unintended changes before reporting or committing.

## Workflow
1. Targeted inspection of only the files involved — no broad repository scans.
2. Short plan; ask when a decision belongs to the user.
3. Smallest change that fixes the root cause; no unrelated refactors or speculative architecture.
4. Focused tests → regression tests for the touched area → compile → `git diff --check`.
5. Review the final diff; report results, skipped tests, and anything unverified.

Keep responses concise and minimize context use.
