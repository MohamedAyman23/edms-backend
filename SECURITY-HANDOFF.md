# Security hardening handoff — Product Edition

Bootstrap for the next security session. Read this before touching auth code.

## 1. State (verified 2026-10-07; superseded in part by §7, updated 2026-10-10)

- Branch `main`, HEAD `a827954`. **Nothing pushed.**
- Security history: `c882b20` → `d596c46` → `ccddab3` → `3467457` (F1) → `27fdabf` (F2) → `dbd4b31` (F4) →
  `0e2b702` (F5) → `a827954` (F3).
- No tracked file is modified and nothing is staged. Four untracked items are intentional and must be
  preserved. Never stage, edit or delete them unless explicitly asked:
  `EDMS-BUG-AUDIT.md`, `SECURITY-HANDOFF.md` (this file), `specs/004-document-engine-hardening/`,
  `specs/006-email-delivery-hardening/`.
- Each security commit compiles and passes its targeted tests on its own.
- The full suite (`mvn -q test`, 1308 tests, 0 failures) was last run before F1. It has not been run since;
  each later fix ran only targeted tests and targeted regressions.

## 2. Completed work

### `d596c46` fix(auth): close session revocation gaps (fixes 1–3)

- **Fix 1 — termination:** both `EmployeeService` termination paths (`update` to TERMINATED, `terminate`) call
  `SessionRevocationService.revokeAllSessions`. Access tokens are rejected at once (`tokensValidAfter`), refresh
  tokens are revoked, and re-enabling the user cannot bring old sessions back.
- **Fix 2 — logout with Redis down:** `AuthService.logout` revokes the refresh-token family even when the Redis
  blacklist write fails, then answers 503 instead of pretending success.
- **Fix 3 — refresh vs revocation race:** `RefreshTokenService.rotate` share-locks the user row
  (`RefreshTokenRepository.lockOwnerForShare`) before the token row, matching the order revocation uses
  (users, then refresh_tokens). It also rejects a session whose first token was created at or before
  `tokensValidAfter` (`isFamilyRevokedByUser`, `min(created_at)` per family, no migration).
- Tests: `EmployeeServiceTerminationSessionTest`, `AuthServiceLogoutTest`, `AuthControllerErrorStatusTest`
  (503 case), `RefreshTokenRevocationRacePostgresTest` (both race orderings + termination/re-enable). The race
  tests were shown to fail without fix 3.

### `ccddab3` fix(auth): ignore inactive grants and fail closed with 503 on Redis outage (Phase 0 A/B)

- **A:** `AppUserPrincipal.from` ignores inactive (soft-deleted) roles and permissions; `active=false` makes the
  user disabled even when `enabled=true`. JPQL queries and schema unchanged.
- **B:** `JwtAuthenticationFilter` catches only `DataAccessException` around the blacklist check: it logs, does
  not authenticate, marks the request, and continues. `AuthenticationUnavailableEntryPoint` (registered in
  `SecurityConfig`) answers 503 with the `ApiError` body for marked requests (written directly, no `sendError`,
  so no `/error` re-dispatch) and keeps the default 403 otherwise. Login, refresh and logout still run during an
  outage. Before this fix, a Redis outage produced a bare 403 on every request carrying a token (verified on real
  Tomcat), and logout never reached the controller.
- Request path: JWT validation → Redis `jti` blacklist → DB security lookup (user + roles + permissions) →
  enabled/active/locked/`tokensValidAfter` checks → authorities → `@PreAuthorize`.
- Tests: `AppUserPrincipalTest`, `JwtAuthenticationFilterTest`, `AuthenticationUnavailableEntryPointTest`,
  `SecurityRedisOutageFlowTest` (real `SecurityConfig` + filter + `AuthController`/`AuthService`).

### `3467457` fix(auth): default-deny CRUD endpoints (F1)

- The 7 `AbstractCrudController` handlers are `@PreAuthorize("denyAll()")`. A handler a subclass forgets to
  override is denied instead of open to any authenticated user. Subclass overrides keep their own permission.
- `CountryController` now overrides `listDeleted` (`COUNTRY_VIEW_DELETED`) and `purge` (`COUNTRY_PURGE`).
  Before the fix any authenticated user could list deleted countries and permanently purge them.
- Tests: `CrudEndpointAuthorizationTest` (MockMvc with the real security chain; needs
  `@EnableSpringDataWebSupport` for `Pageable`) and `ControllerAuthorizationGuardTest` (reflection guard: every
  production handler has `@PreAuthorize` except an explicit `AuthController` allowlist, and no CRUD controller
  leaves a base handler un-overridden).
- Targeted run: 5 classes, 26 tests, 0 failures, 0 skipped. The old behavior was reproduced (purge without
  permission → 204; the guard named exactly `CountryController#listDeleted` and `#purge`) before restoring the
  fix. The commit contains exactly the 4 reviewed files.

### `27fdabf` fix(auth): prevent privilege escalation (F2)

- Completed and tested. Do not reimplement unless a new concrete issue is found.

### `dbd4b31` fix(audit): harden audit integrity and security events (F4)

- Audit actor comes from the authenticated `AppUserPrincipal`; `created_by` comes from the authenticated request
  context.
- Audit writes are synchronous and transactional. The refresh-token reuse audit survives an outer rollback.
- IP is `request.getRemoteAddr()`; forwarded headers are not trusted.
- `LOGIN_FAILURE` does not reveal whether the account exists.
- Audit FK uses `ON DELETE SET NULL`; self-purge fails closed.

### `0e2b702` security: harden product configuration (F5)

- Swagger/OpenAPI disabled in production.
- `/actuator/prometheus` and `/actuator/info` require `SYSTEM_METRICS_READ`; `/actuator/health` stays public.
- `server.forward-headers-strategy=none`; no separate management port.
- 36 targeted tests passed.

### `a827954` security: add authentication throttling and lockout hardening (F3)

- Limits: username+IP 5/15 min; username 20/15 min; IP 100/15 min; forgot-password 3/hour per submitted email;
  reset-password 30/15 min per IP.
- Fixed-window Redis counters with an atomic Lua increment. Throttling runs before BCrypt. The key uses the exact
  submitted username/email. IP comes from `getRemoteAddr()`.
- Redis outage fails open with a WARN log; no in-memory fallback.
- A successful login clears the username+IP and username counters, not the IP counter.
- 429 is generic and carries `Retry-After`. `LOGIN_THROTTLED` is audited only when a counter crosses its
  threshold.
- Out of scope: DB account lockout, session revocation, progressive backoff, Flyway migration.
- Verified: Redis throttle 12/12, controller 8/8, Redis outage 1/1, wiring 1/1, existing regressions 40/40,
  compile, `git diff --check`, concurrency (only 5 concurrent attempts admitted for username+IP), final review.

## 3. Architecture decisions (Product Edition)

1. Product Edition first. SaaS is deferred: no `tenant_id`, RLS, `@TenantId`, `TenantContext`, `tid` claim or
   tenant membership until a separate SaaS phase.
2. Keep one DB security lookup per request. At current traffic it costs ~1 ms on requests that already hit the
   DB, and it gives immediate revocation with no extra moving parts.
3. PostgreSQL is the only security source of truth. The Redis `jti` blacklist is security state and fails
   closed (503). Business caches are optimization only and never an authorization authority.
4. No security caching or distributed permission synchronization now. Optimize only after profiling shows a
   real need (for example, the security query taking a large share of DB load or a high p95).
5. No microservice extraction for security reasons; stay a modular monolith.

## 4. Remaining findings (priority order)

F1–F5 are done; do not re-audit or reimplement them unless a new concrete issue is found. Do not widen the
scope of the items below. Each one is its own audit, design approval and commit.

| ID | Finding | Notes |
|---|---|---|
| **F7** | Cache-key correctness | `ShipmentService` `shipmentList` key is `Objects.hash(filters, search, pageable)` (32-bit; can collide). **Proposed next, together with F8.** **Update 2026-10-10 (superseded; the "proposed next" wording is stale): committed as `982371c`. `ListCacheKeyTest` passed 13/13 after the UTF-16 change, but the 19/19 regression set ran before that change and was not repeated, so post-change regression coverage is not established (BUG-REGISTRY.md §3; Spec 009 handoff §2a).** |
| **F8** | Inactive assignment correctness | `UserService.validateAndGetRoles`, `EmployeeService.createLinkedUser` and `RoleService.validateAndGetPermissions` accept inactive role/permission ids (`findAllById`). Effect already neutralized by Phase 0 A. Re-check against F2 changes. **Update 2026-10-10 (superseded; the re-check note is stale): committed as `d720043`; 20/20 targeted and 22/22 regression tests, and 5 new tests that fail with the filter disabled (Spec 009 handoff §2a; BUG-REGISTRY.md §3).** |
| F6 | Password-reset email | Legacy `GraphEmailService` inserts template values unescaped; escape them or move reset onto the new email pipeline. **Update 2026-10-10: escaping on the legacy send path was committed as BR-022 (`623a747`); per the user, the old frontend design that passed HTML in variables was intentionally removed and the frontend follows the backend contract (user report, not verified from Git); see §7.** |
| F9 | Error handling | `GlobalExceptionHandler` returns `IllegalArgumentException`/`IllegalStateException` messages verbatim. Needs a domain-exception design, because app code relies on those messages. **Update 2026-10-10: committed as BR-008 (`ed793f4`); about 202 unmigrated call sites now return a generic message by design; see §7.** |

These notes date from before F2–F5; verify each against current code before designing.

### Deferred observations (policy decision or later)

- **Queued work after revocation:** document generation and email delivery run without re-checking that the
  initiator is still active. **Update 2026-10-11 (BR-015, user policy):** accepted asynchronous work belongs to the
  company, not the individual employee; a validly authorized and accepted document-generation job continues if its
  initiator is later disabled or terminated, and no execution-time active-user check will be added to cancel it.
  Request-time authorization stays; no service identity or broader worker privilege. Email delivery was not named in
  the decision. Documentation only, no code change; see `BUG-REGISTRY.md` BR-015.
- **401 vs 403:** unauthenticated requests get 403. Changing it affects the frontend.
- **JWT:** HMAC without `kid` (no key rotation). Access-token lifetime is a policy decision, out of scope.
- **Filter double registration:** `JwtAuthenticationFilter` is a `@Component`, so Boot also registers it as a
  servlet filter. It runs once per request (`OncePerRequestFilter`); safe today.
- **Principal:** `AppUserPrincipal` carries the password hash; `User.roles` and `Role.permissions` are EAGER.
- **Signature ownership:** keyed by username (`getAuthentication().getName()` passed as "userId").
- **403 auditing:** deferred from F4.
- **Out of scope so far:** CORS (already environment-configured), RabbitMQ/Redis ports exposed in compose
  (infrastructure).

Do not assume every deferred observation becomes the next task.

## 5. Next action

Proposed: F7/F8 (cache-key and inactive-assignment correctness). Not started. Audit the exact code paths first,
report VERIFIED vs INFERENCE, propose the smallest design, and wait for approval. Do not implement F6/F7/F8/F9
before approval.

**Superseded 2026-10-10:** F7 (`982371c`) and F8 (`d720043`) are committed, as are F6 (legacy-path escaping, BR-022 `623a747`) and F9 (BR-008 `ed793f4`); see the dated notes on the F6-F9 rows in §4. The paragraph above is kept as historical context. Current status and next actions: §7 and `BUG-REGISTRY.md` §4.

## 6. Mandatory workflow

`audit/inspect → report VERIFIED vs INFERENCE → approve design → minimal implementation → targeted regression
tests → targeted test run → final diff review → isolated commit`

- Keep changes minimal; preserve unrelated working-tree changes.
- Stage explicit paths only. Never `git add .` or `git add -A`.
- Never push, amend, reset or stash unless explicitly requested.
- Commit only when asked, with the user's exact message and no Co-Authored-By trailer.
- Prefer targeted inspection over broad repository scans.
- After each fix, add a regression test that reproduces the old vulnerability when practical.
- Do not run the full test suite unless specifically justified.
- A commit must build on its own: if a test depends on uncommitted work, commit that work first.
- Practical notes: when temporarily reverting code to reproduce a bug, update the file timestamp after restoring
  it, or Maven may skip recompiling; Spring web-context tests need `@EnableSpringDataWebSupport` for `Pageable`.

## 7. Update 2026-10-10 (after commit `65acc08`)

Sections 1–6 above are the 2026-10-07 bootstrap and are kept as written. `BUG-REGISTRY.md` is the tracking source for the items below (evidence tags V/R/I/P; user-reported items are marked as such).

**State (verified from Git on 2026-10-10).** Branch `main`, HEAD `65acc08`, 13 commits above `9b879bd`; the index and stash are empty and no tracked file is modified. No push was made in this work; the remote state was not re-checked. Seven untracked entries are intentionally preserved and must not be staged, edited or deleted unless explicitly asked: `BUG-REGISTRY.md`, `EDMS-BUG-AUDIT.md`, `SECURITY-HANDOFF.md` (this file), `specs/004-document-engine-hardening/`, `specs/006-email-delivery-hardening/`, `specs/009-remote-main-integration/`, and `specs/010-post-merge-integration-hardening/commit-plan/` (8 patch files, kept until the user decides). The full suite has not been run; each commit ran `mvn -q test-compile` and targeted tests on the combined working tree (not on each isolated commit).

**Committed in this series** (`git log 9b879bd..65acc08`): `3cb1ea4` BR-021 (V25 audit columns for password-reset tokens), `d0d1e58` BR-043 (`template_versions.definition` as text), `b57bbc5` BR-039 (inactive-duplicate email lookups only), `e391720` BR-014 (shipment cache eviction), `f5e100a` BR-011 and BR-030(a) (413 for oversized uploads, 400 for unconvertible parameters), `623a747` BR-022 (legacy email escaping), `3f1596c` BR-024 (read authority for linked shipments/customers), `ed793f4` BR-008 (client-safe error messages), `0009b9a` BR-012 (deactivated numbering refused), `0ffbb96` BR-037 (unsupported `spring.flyway.repair` removed), `90390b5` BR-034 (integration-test documentation), `95771e1` BR-044 (Flyway default ignored-migration pattern), `65acc08` BR-045 (Compose no longer disables Flyway validation).

**BR-022 contract note.** The backend fix is `623a747`: template `variables` on the legacy send path are plain text and are escaped. Per the user's report of 2026-10-10, the earlier frontend design that passed HTML in `variables` was the source of the incompatibility; it was intentionally removed, and the frontend is expected to follow the backend contract rather than the backend accommodating the old design. This is attributed to the user's report: no frontend code or removal commit is in this repository, so it is not verified from Git, and no end-to-end verification is recorded.

### BR-009 — Cloudflare R2 credentials (production-blocking, tier B1)

**PARTIALLY RESOLVED — USER-REPORTED; APPLICATION VERIFICATION PENDING.** The user reported on 2026-10-10 that the old Cloudflare R2 API key was revoked/removed in Cloudflare and that replacement credentials were generated. This is a user statement, not independently verified. The old key remains in git history (`0cc2772`; removed from config in `18ed966`), which is acceptable only while it is revoked.

- Configuration variable names expected (names only; no value was read): `R2_ENDPOINT`, `R2_ACCESS_KEY`, `R2_SECRET_KEY`, `R2_BUCKET`. They are env placeholders in the dev and prod properties files and are passed through `docker-compose.yml` and `docker-compose.dev.yml`. No env file is tracked, and `.gitignore` excludes `.env`, `.env.local`, `.env.prod` and `*.env`.
- **Standalone R2 check — PASSED, USER-REPORTED EXECUTION (2026-10-10; not independently witnessed).** A temporary single-file Java program (AWS SDK v2.50.2, same client settings as `R2Config`; no application, database or Spring) was run by the user in their own PowerShell with the endpoint, bucket and keys typed at prompts. Reported sanitized output: `KEY=r2-check/a7c48206-f5ae-4966-9a4b-133db5382bef.txt`, `PUT=ok GET=ok MATCH=yes DELETE=ok ABSENT=yes`, exit code 0. The temporary test object was deleted and its absence was confirmed by the program's HEAD request (explicit not-found). The temporary program, classpath file and helper script were removed from the session scratchpad (outside the repository).
- **Still not verified:** that the running `edms-app` container (or any application instance) uses the replacement credentials, and an upload/read/delete through the application path; that the old key is rejected (revocation is user-reported only); that dev and prod hold separate credentials. The standalone check shows only that the credentials the user entered (understood to be the replacement credentials) can put, get, delete and head an object in the bucket.
- **Application-path check (not run; the standalone credential check above has passed):** put the new `R2_ACCESS_KEY` and `R2_SECRET_KEY` in the target environment env file only (never in git), recreate the app container, upload, download and delete a small throwaway file through the authenticated API, and record pass or fail with date and environment name only. Confirm in Cloudflare that the old key is gone; do not test the old secret. Never write a key or secret value into this file, the registry, logs or commit messages.
- Stays B1 until the application-path check passes and the old-key and dev/prod-separation points are evidenced. Note: recreating the dev `app` container starts the current source against `almanara_edms_dev` with Flyway enabled and would apply any pending migrations (see BUG-REGISTRY.md BR-045); do that only after the dev-database decision.

### Flyway validation (BR-044, BR-045) — committed, not closed

Removed `spring.flyway.ignore-migration-patterns=*:missing,*:ignored` from the three properties files (`95771e1`) and `SPRING_FLYWAY_VALIDATE_ON_MIGRATE: false` from `docker-compose.yml` and `docker-compose.dev.yml` (`65acc08`), restoring `validate-on-migrate=true` and Flyway's default `*:future`. Guard tests: `FlywayValidationPolicyConfigTest` (3/3), `ComposeFlywayOverridesTest` (4/4). A temporary disposable-PostgreSQL test (deleted) showed a skipped lower version, an applied version missing from the code and a checksum mismatch fail under the defaults, and a database ahead of the code passes.

- **Not verified:** the shared development database has not been shown to pass validation and was not accessed. An authorized person must check it (read-only, or on a restored copy) before the Compose change reaches any shared environment. If validation fails, investigate the specific migration; never run `flyway repair`, delete migration history or disable validation to get past it.
- **Rollback caveat:** `*:future` lets an older application version start against a newer database; it is not a guarantee that rollback is safe.

### Still open (see `BUG-REGISTRY.md`)

- **BR-010:** the production Compose invocation is unresolved (whether base and prod files are combined decides datastore port exposure and whether BR-045 reaches prod).
- **BR-030(b):** the `expirySeconds` format/source-type rule is undecided; only (a) is committed.
- **BR-039:** only the lookup fix is committed; the partial unique index design and duplicate-data checks need approval and no shared data was inspected.
- **Housekeeping:** the `spring.flyway.repair` placeholder in `META-INF/additional-spring-configuration-metadata.json` is an IDE-hint entry with no runtime effect (left in place); two anonymous Docker volumes (ids starting `5eb318b30a73` and `540dcdeaee79`) were left by a disposable integration-test run, ownership inferred from timing and not verified, not removed.
- **Spec 011** (shipment document auto-generation) is on hold. *(Superseded by §7a.)*

## 7a. Update 2026-10-19 — Spec 011 (BR-042): security-relevant state (recorded 2026-10-19 on the uncommitted working tree)

- **Access:** bulk generation and retry-all require `DOCUMENT_GENERATE` + `SHIPMENT_READ` (method security, before
  any lookup, so the 403 is the same for existing and unknown shipments), then a strict check that the caller holds the
  read authority of every table the shipment contributes (403 listing authority names only; a table with no registered
  authority is a generic 403). Under the seed grants only ADMINISTRATOR passes. No role, permission or grant was added
  or changed. Verified over HTTP with real seed roles (`ShipmentBulkAuthorizationIT`).
- **Known limitation (D-G):** the strict check and the table resolution are two reads; a party or port linked to the
  shipment between them enters the snapshot unchecked. Narrow; accepted and recorded.
- **Custom values:** never rendered as a shipment field (excluded from basic fields, rejected as a requested field);
  their audit stores keys and a SHA-256 digest only.
- **Resource bounds (DEC-08b):** at most 4 concurrent bulk requests per instance (503 + `Retry-After: 5`; nothing
  is written and the orchestrator does not run, after the strict check has read the shipment's tables); bulk item transactions run with `SET LOCAL lock_timeout` 5 s and `statement_timeout` 15 s. The
  shared outbox fast path (manual, bulk, email) now publishes from a bounded pool of its own instead of the committing
  thread (AUD-27: it held a second pool connection for the broker confirmation; a burst could exhaust the pool).
- **Test-only exposure fix (O6):** `LibreOfficeExternalImageContainerTest` binds its image server to loopback; the
  JVM's Private-profile inbound Allow rule had made the old wildcard listener LAN-reachable while the test ran. No host
  firewall setting was changed.
- **Database state (2026-10-21):** the local development database `almanara_edms_dev` was inspected read-only
  (OPDB-1) and migrated to V32 under the owner's authorization; V33 was not applied and stays parked
  (`spring.flyway.target=32`). The owner states that no production, staging or UAT database exists at present; none was
  inspected. Before a v1 build first starts on any real target database, an authorized operator must run OPDB-1 on it
  (`specs/011-shipment-document-auto-generation/opdb1/RUN-SHEET.md`).
- **Not verified:** effective grants and the V31/V33 status of any future target database (operator handoff
  `specs/011-shipment-document-auto-generation/operator-handoff-db-status.md`); `.env.prod` and deploy-time overrides
  of `spring.flyway.*` (deploy checklist in the Spec 011 execution plan, section 18).

## 8. Update 2026-10-11 — Jackson dependency pins (committed in `09be728`; see `BUG-REGISTRY.md` BR-033, BR-046)

This 2026-10-11 update supplements the dated 2026-10-10 snapshot in §7; live Git status, not that snapshot, determines the current repository state.

Numbering note: this work extends **BR-033** (dependency advisories) and adds **BR-046**. It is not BR-034, which stays the committed `*IT` documentation item.

- **Pins (committed in `09be728` on `main` (`fix(security): pin Jackson BOMs to patched versions`), `pom.xml` only):** `<jackson-bom.version>3.1.7</jackson-bom.version>` (Jackson 3, fixes the exposure to CVE-2026-89407 / GHSA-p6pp-m3f8-5c89) and `<jackson-2-bom.version>2.21.7</jackson-2-bom.version>` (Spring Boot 4.1.0 manages 2.21.4 and 3.1.4). Regression test `src/test/java/com/almanara/edms/common/config/JacksonNumericStringCveTest.java` was added in the same commit; its version assertion is the guard.
- **Resolved versions (verified, `mvn dependency:tree`):** Jackson 2 core, databind, jsr310, YAML 2.21.7 (annotations 2.21); Jackson 3 core, databind 3.1.7.
- **Tests (verified):** full suite 1,711 tests, 0 failures/errors/skips; targeted Excel/JWT/email/CVE set 386, green; 40 `*IT` tests green on disposable PostgreSQL 16 and Redis 7 (RabbitMQ not started; containers removed; `almanara_edms_dev` and the `edms-*` containers untouched).
- **OSV scope (verified):** API queries for the seven Jackson artifacts above returned no advisories. Control: databind 2.21.4 returned 9 distinct advisory IDs (the earlier audit counted 11 matches; not reconciled). The rest of the dependency tree was not re-scanned and is not claimed clean.
- **Remaining Jackson 2 (BR-046):** third-party consumer `jjwt-jackson` (verified in the resolved dependency tree) and, from the earlier audit and not re-verified in the 2026-10-11 review, `azure-core`, `swagger-core-jakarta` (springdoc) and `jwks-rsa`; application classes `ExcelTemplateMetadataService`, `RuntimeValuesConverter`. Recommendation: no full Jackson 3 migration now. Reachability is inference; the JWT parse order is unresolved.
- **Coverage limitation (verified):** no test references `RuntimeValuesConverter`; `ShipmentDocumentIT.documentLinksToShipmentAndUnsyncFreezesShipmentData` exercises the write path only, so the converter read path and a round trip are not demonstrably covered.
- **BR-033 Option B (2026-10-11; working tree only, NOT committed, NOT pushed; `pom.xml` is the only changed file):** parent `spring-boot-starter-parent` 4.1.0 to 4.1.1 and `<tomcat.version>11.0.25</tomcat.version>` (Boot 4.1.1 manages Tomcat 11.0.24, below the 11.0.25 fix). The Jackson pins above are unchanged and must stay: Boot 4.1.1's own Jackson 3.1.5 and 2.21.5 still match OSV advisories. Verified: tree shows Tomcat core, EL and WebSocket 11.0.25, Jackson 3.1.7 and 2.21.7; compile exit 0; full suite 1,711 tests, 0 failures/errors/skips; `*IT` 40 tests, 0 failures/errors/skips on disposable PostgreSQL/Redis; `JacksonNumericStringCveTest` 3/3 in the full run. Not verified: no full-tree OSV rescan after the upgrade; Tomcat behaviour in Dev/Production. Still open: `amqp-client` 5.30.0 (10 advisories), Batik 1.14, Xalan 2.7.2, and reachability of the remaining version matches. The historical `dependencies.md` is missing; the assessment was rebuilt from the current tree. BR-033 stays UNVERIFIED, not closed. Details: `BUG-REGISTRY.md` BR-033.
- **State:** the pins and `JacksonNumericStringCveTest.java` are committed in `09be728` on `main` (`fix(security): pin Jackson BOMs to patched versions`), not pushed. This documentation is separate from that dependency-fix commit. Its current state is not recorded here: `git status` shows whether it is staged or modified, and `git log -- BUG-REGISTRY.md SECURITY-HANDOFF.md` shows whether it has been committed.

## 9. Update 2026-10-31 — Go-Live security blockers and the historical R2 key (documentation only)

Source: owner instruction of 2026-10-31, recorded in Spec 011 `decisions.md` §32 (REC-D10..REC-D12) with evidence
EV-REC-5 and EV-REC-6. Sections 1-8 are unchanged. Nothing was implemented.

- **SEC-01 (Go-Live blocker).** The current HEAD exposes actuator as section 2 (F5) and line 80 describe:
  `/actuator/health` anonymous on the application port 8080; `/actuator/prometheus` and `/actuator/info` gated only by
  `SYSTEM_METRICS_READ`, a company-level permission seeded to `ADMINISTRATOR` (V23) and grantable by role
  administration; no network restriction; the prod overlay publishes 8080. Owner requirement: before Go-Live, these
  endpoints are fully secured; future metrics/monitoring access is Platform Admin only (not Tenant Admin, Company
  Admin or ordinary users), with least privilege and network restriction. No temporary role may be invented and no
  control weakened, and the exposure is not deferred because the platform identity (Spec 013 PO-1) does not exist
  yet. Next: a remediation plan compatible with PO-1, separately authorized.
- **GF-01..GF-04 (Go-Live blockers; owner policy).** GF-01 file-name validation and orphan uploads; GF-02 a Shipment
  Permanent Purge must retain its Government Files, references and audit/retention history until legal or
  contractual retention expires; GF-03 concurrent rename/delete; GF-04 Soft Delete keeps the R2 object and only marks
  the record inactive, physical deletion needs retention expiry and authorized clearance. The current code deletes the
  R2 object on soft delete and purge and cascades government-file rows from the Shipment (EV-REC-6). Detail:
  Spec 011 `release-readiness.md` §6.1.
- **Historical R2 key (BR-009).** Owner statement of 2026-10-31: the key disclosed in Git history (`0cc2772`) is
  revoked and the repository is private. Not independently verified. History is not rewritten and nothing is
  force-pushed.

### Go-Live blocker remediation (2026-10-31, appended; the bullets above are kept as written)

- **SEC-01: CLOSED (working tree, uncommitted).** `/actuator` and `/actuator/**` are denied to every company user,
  including `ADMINISTRATOR` and holders of `SYSTEM_METRICS_READ` (which now opens nothing). Only the status-only
  `/actuator/health` is served, anonymously, to a loopback TCP peer (the compose healthcheck); forwarded headers stay
  untrusted. Web exposure is `health` only. Verified by unit matrix, real HTTP including a real non-loopback
  connection, and the DEV compose topology (Spec 011 `evidence.md` EV-GL-1..5). Consequence: no metrics scrape until a
  Platform Admin path exists (Spec 013 PO-1/PO-3).
- **GF-01..GF-04: CLOSED (working tree, uncommitted).** Name validation before storage; the stored object is deleted
  when the upload's transaction rolls back; Shipment purge refused while any government file exists (shipment row
  lock shared with upload); file row lock for rename/delete/purge; Soft Delete keeps the object; purge needs
  soft-deleted + `SHIPMENT_PURGE` + expired `GOVERNMENT_FILE_RETENTION_PERIOD` (unset = never). Verified on real
  PostgreSQL with the local-file-system store, not on R2 (EV-GL-6, -7, -10). Decisions: Spec 011 §35.

### Final Go-Live remediation (2026-10-31, appended; the bullets above are kept as written)

- **System-role identity.** The `ADMINISTRATOR` role is identified by the immutable `roles.system_key` (V35), not by
  its display name: the database refuses any change of the key and any delete of the system role; no API sets it.
  The display name may change; the role's permissions, HR flag and existence stay protected.
- **`SHIPMENT_PURGE`** is held by the system role only: no role API (create, update, add, patch, remove) leaves it on a
  custom role, whoever the caller is, and HR onboarding refuses any role carrying it. V35 stops, naming the roles, if a
  deployed database already has a custom role holding it (owner remediation; not inspected anywhere: UNKNOWN).
- **Government Files.** The retention gate and `GOVERNMENT_FILE_RETENTION_PERIOD` are removed (owner decision); a
  Shipment purge removes all its files; objects are deleted only after the commit, through durable records retried
  with backoff (V36). Lifecycle operations are audited without file names or content. Verified on real PostgreSQL with
  the local-file-system store, not on R2. Detail: Spec 011 `decisions.md` §36, `evidence.md` EV-FGL-1..EV-FGL-10.

### Government File storage-cleanup hardening (2026-10-31, appended; the bullets above are kept as written)

- **SEC-01 unchanged.** The cleanup's signals are log markers (`GF_STORAGE_CLEANUP_*`) and meters that stay in the
  meter registry; no actuator, Prometheus or other endpoint was opened. Serving metrics still needs a Platform Admin
  path (Spec 013); until then alerting is log-based (runbook §2), and no alert is operational until configured and
  tested in the log platform.
- **No new administrative surface.** Cleanup rows have no API or UI; inspection and re-drive are SQL through the
  environment's change process (runbook §3, §4). No application role, including `ADMINISTRATOR`, can reach them.
- **Logs and audit** carry ids, reasons, counts and exception class names only: never a storage key, file name, file
  content or credential (the store's error message stays in the access-controlled `last_error` column).
- **R2 calls are bounded** by explicit timeouts (`app.r2.*`, defaults 5 s connect, 60 s per attempt, 120 s per call
  including SDK retries). Not verified against the real R2 endpoint.
- **V37:** a shipment row with Government File rows can no longer be deleted directly (FK `ON DELETE RESTRICT`), so a
  manual or tooling delete cannot drop file rows without their cleanup records. Detail: Spec 011 `decisions.md` §37,
  `government-file-storage-cleanup-runbook.md`, `release-notes-v37-v38.md`.
