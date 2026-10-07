# Feature Specification: F5 — Security Configuration Hardening

**Feature Branch**: none (work on `main`; no branches are created for this feature)

**Created**: 2026-10-07

**Status**: Approved design — ready for planning

**Input**: F5 audit of Swagger/OpenAPI exposure, actuator/Prometheus authorization and forwarded-header/proxy
trust (Product Edition security hardening, after F1, F2 and F4), plus the approved decisions recorded below.

## Context

Security hardening history on `main`: `d596c46` (session revocation), `ccddab3` (inactive grants, Redis
fail-closed), `3467457` (F1 default-deny CRUD), `27fdabf` (F2 privilege escalation), `dbd4b31` (F4 audit
integrity). F5 is configuration-only hardening; it does not change the request path
(JWT → Redis `jti` blacklist → DB security lookup → authorities → `@PreAuthorize`).

### Audit findings (verified)

| ID | Finding | Evidence |
|---|---|---|
| F5-1 | Swagger UI and the OpenAPI spec are served unauthenticated in every profile, including prod. | `springdoc-openapi-starter-webmvc-ui` is a runtime dependency (`pom.xml`); no `springdoc.*` property in `application.properties`, `-dev` or `-prod`; `SecurityConfig` permits `/v3/api-docs/**` and `/swagger-ui/**`; `OpenApiConfig` has no profile condition. |
| F5-2 | `/actuator/prometheus` (and `/actuator/info`) are readable by any authenticated user, even one with no permissions. | `management.endpoints.web.exposure.include=health,info,prometheus` (`application.properties`), not overridden; no management port; `SecurityConfig` permits only `/actuator/health`, everything else falls under `anyRequest().authenticated()`; no metrics permission exists. |
| F5-3 | Proxy trust is not configured explicitly. | No `server.forward-headers-strategy`, `server.tomcat.remoteip.*` or `ForwardedHeaderFilter`. Today the client IP is the TCP peer (not spoofable; `ClientInfo` and `AuditLogService` use only `getRemoteAddr()`), but Spring Boot auto-enables native forwarded-header handling when it detects a cloud platform, which would implicitly trust `X-Forwarded-For` from private-range peers. |

## Approved decisions

1. **Swagger/OpenAPI**: enabled in dev; disabled in prod with `springdoc.api-docs.enabled=false` and
   `springdoc.swagger-ui.enabled=false`.
2. **Actuator**: keep Prometheus. Add a dedicated `SYSTEM_METRICS_READ` permission granted only to
   `ADMINISTRATOR`. `/actuator/prometheus` and `/actuator/info` require it; `/actuator/health` stays public.
   No separate management port.
3. **Forwarded headers**: the production proxy topology is unknown, so set
   `server.forward-headers-strategy=none` explicitly. Do not configure Cloudflare, nginx or load-balancer trust.
4. **Tests**: targeted regression tests for all three areas, using the real `SecurityConfig` / actuator
   integration where practical, plus a rerun of the relevant existing security regression tests.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Production does not publish the API map (Priority: P1)

An unauthenticated visitor to a production deployment cannot download the OpenAPI document or open Swagger UI.
Developers keep Swagger in dev.

**Why this priority**: It removes free reconnaissance of every endpoint, schema and auth scheme from the public
production surface, with a two-line configuration change.

**Independent Test**: Load the real prod property files and assert both springdoc flags are `false`; with the
real `SecurityConfig` and springdoc disabled, `/v3/api-docs` and `/swagger-ui/index.html` are not served.

**Acceptance Scenarios**:

1. **Given** the `prod` profile, **When** an unauthenticated client requests `/v3/api-docs`, **Then** no OpenAPI
   document is returned (404, never 200 with a body).
2. **Given** the `prod` profile, **When** an unauthenticated client requests `/swagger-ui/index.html`,
   **Then** Swagger UI is not served.
3. **Given** the `dev` profile, **When** a client requests `/v3/api-docs`, **Then** the OpenAPI document is
   served as today.

---

### User Story 2 - Only administrators can read operational metrics (Priority: P1)

Prometheus scraping and `/actuator/info` require the `SYSTEM_METRICS_READ` permission, held only by
`ADMINISTRATOR`. Container health checks keep working without credentials.

**Why this priority**: Any account, including one with zero permissions, can currently read internal endpoint
inventory, error rates, pool and JVM state, and failed-login trends.

**Independent Test**: MockMvc with the real `SecurityConfig`, the real JWT filter chain and the actuator
endpoints (or, if the actuator auto-configuration is impractical in a slice test, stub handlers mapped at the
exact actuator paths): check the status codes below for each caller type.

**Acceptance Scenarios**:

1. **Given** no token, **When** `/actuator/prometheus` or `/actuator/info` is requested, **Then** access is
   denied (current unauthenticated status, 403) and no metrics are returned.
2. **Given** an authenticated user without `SYSTEM_METRICS_READ`, **When** `/actuator/prometheus` or
   `/actuator/info` is requested, **Then** the response is 403.
3. **Given** an authenticated user holding `SYSTEM_METRICS_READ`, **When** `/actuator/prometheus` or
   `/actuator/info` is requested, **Then** the response is 200.
4. **Given** no token, **When** `/actuator/health` is requested, **Then** the response is 200 with status only
   (no component details), as today.
5. **Given** a fresh database migrated by Flyway, **Then** `SYSTEM_METRICS_READ` exists and is granted to
   `ADMINISTRATOR` and to no other seeded role.

---

### User Story 3 - Client IP trust is explicit (Priority: P2)

Forwarded headers are never trusted implicitly. The recorded client IP stays the TCP peer until a proxy topology
is approved and configured (future work, also a prerequisite for F3 per-IP throttling).

**Why this priority**: Behavior today is already safe; this pins it so platform auto-detection cannot silently
introduce `X-Forwarded-For` trust.

**Independent Test**: Assert the effective `server.forward-headers-strategy` is `none` for the base, dev and
prod property sets; optionally, an embedded-server test shows a spoofed `X-Forwarded-For` does not change
`getRemoteAddr()`.

**Acceptance Scenarios**:

1. **Given** any profile (default, dev, prod), **Then** `server.forward-headers-strategy` resolves to `none`.
2. **Given** a request with `X-Forwarded-For: 6.6.6.6` from a direct peer, **When** the audit IP or
   `ClientInfo` IP is captured, **Then** it is the peer address, not `6.6.6.6` (already covered for audit by
   `AuditLogServiceIdentityTest`; must keep passing).

### Edge Cases

- `/actuator/health/**` sub-paths (liveness/readiness groups) are not opened by this change; only the exact
  `/actuator/health` path stays public, as today.
- A soft-deleted (inactive) `SYSTEM_METRICS_READ` permission grants nothing (Phase 0 A behavior); no special
  handling is needed.
- `/actuator/prometheus` must stay exposed (decision 2); removing it from `exposure.include` is not acceptable.
- The F1 `ControllerAuthorizationGuardTest` covers controllers only; actuator endpoints are protected by the
  filter-chain rule, so the new actuator test is their guard.
- F2 still applies: a caller can only grant `SYSTEM_METRICS_READ` (via role edits or assignment) if they hold it.
- The springdoc permit-all matchers in `SecurityConfig` may stay: with springdoc disabled in prod those paths
  are not mapped. Removing them is out of scope unless needed for a test to pass.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: `application-prod.properties` MUST set `springdoc.api-docs.enabled=false` and
  `springdoc.swagger-ui.enabled=false`. Dev and base profiles MUST NOT disable springdoc.
- **FR-002**: A new Flyway migration (next free `V<n>__...` version at implementation time; currently the latest
  committed migration is `V18`) MUST insert the `SYSTEM_METRICS_READ` permission and grant it to
  `ADMINISTRATOR` only, following the existing permission-seed pattern (e.g. `V9__create_finance_module.sql`)
  and be idempotent with respect to existing rows.
- **FR-003**: `SecurityConfig` MUST require authority `SYSTEM_METRICS_READ` for `/actuator/prometheus` and
  `/actuator/info`, declared before `anyRequest().authenticated()`.
- **FR-004**: `/actuator/health` MUST remain `permitAll`, with no change to health detail exposure.
- **FR-005**: `management.endpoints.web.exposure.include` MUST keep `health,info,prometheus`; no separate
  management port is introduced.
- **FR-006**: `server.forward-headers-strategy=none` MUST be set explicitly in `application.properties` (and
  therefore effective in every profile unless a profile overrides it; no profile may override it in F5).
- **FR-007**: No Cloudflare, nginx, load-balancer or `server.tomcat.remoteip.*` trust configuration may be
  added in F5.
- **FR-008**: Existing behavior outside these paths MUST be unchanged: `/api/v1/auth/**` stays public, every
  other request stays authenticated, the 503 Redis-outage entry point and default 403 are unchanged.

### Verification Requirements

- **VR-001**: New `ActuatorAuthorizationTest` (MockMvc, real `SecurityConfig`, `JwtAuthenticationFilter`,
  `AuthenticationUnavailableEntryPoint`): the scenarios of User Story 2 (anonymous, no permission, with
  permission, public health).
- **VR-002**: New `SecurityConfigurationPropertiesTest`: loads the real `application.properties`,
  `application-dev.properties` and `application-prod.properties` and asserts FR-001, FR-005 and FR-006 for the
  effective prod and dev property sets.
- **VR-003**: A springdoc check proving the prod flags actually disable the endpoints with the real
  `SecurityConfig` (404 for `/v3/api-docs` when disabled); may be combined with VR-002's test class if a web
  slice with springdoc auto-configuration is practical, otherwise documented as covered by VR-002.
- **VR-004**: Migration check: a PostgreSQL/Testcontainers test (or an extension of an existing Flyway-backed
  test) asserting `SYSTEM_METRICS_READ` exists and is granted only to `ADMINISTRATOR` (User Story 2,
  scenario 5).
- **VR-005**: Where practical, each new test is shown to fail against the pre-F5 configuration before the fix
  is applied (old-code reproduction), as done for F1, F2 and F4.
- **VR-006**: Rerun the relevant existing security regression tests: `CrudEndpointAuthorizationTest`,
  `ControllerAuthorizationGuardTest`, `SecurityRedisOutageFlowTest`, `AuthenticationUnavailableEntryPointTest`,
  `JwtAuthenticationFilterTest`, `AuditLogServiceIdentityTest`.
- **VR-007**: Run only targeted tests (no full suite unless a targeted failure indicates a broader regression),
  then `mvn -DskipTests compile` and `git diff --check`.

### Change Boundaries

- Expected files: `application.properties`, `application-prod.properties`, `SecurityConfig.java`, one new
  migration, and the new test classes. Nothing else unless a test proves it necessary.
- Preserve unrelated working-tree changes. Do not modify `SECURITY-HANDOFF.md`, `EDMS-BUG-AUDIT.md`,
  `specs/004-document-engine-hardening/` or `specs/006-email-delivery-hardening/`.
- Stage explicit paths only (never `git add .` / `-A`); commit only when asked; never push.
- Out of scope: F3 throttling/lockout and 403 auditing, proxy trust configuration, JWT lifetime, CORS, Docker
  port exposure of RabbitMQ/Redis, SaaS/tenant work.

### Key Entities

- **Permission `SYSTEM_METRICS_READ`**: read access to operational metrics (`/actuator/prometheus`) and build
  info (`/actuator/info`). Seeded to `ADMINISTRATOR` only.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In prod configuration, 0 unauthenticated requests receive an OpenAPI document or Swagger UI.
- **SC-002**: 0 callers without `SYSTEM_METRICS_READ` can read `/actuator/prometheus` or `/actuator/info`;
  administrators and `/actuator/health` checks are unaffected.
- **SC-003**: `server.forward-headers-strategy` is `none` in every profile, and spoofed `X-Forwarded-For`
  never changes the recorded client IP.
- **SC-004**: All new and listed existing targeted tests pass; `git diff --check` is clean.

## Assumptions

- The production proxy topology is unknown; once it is known, trusted-proxy configuration is a separate,
  approved change (required before F3 per-IP throttling).
- Whatever scrapes Prometheus (if anything) can authenticate as a user holding `SYSTEM_METRICS_READ`; no
  scraper credentials are provisioned by F5.
- The container health check (`curl -f http://localhost:8080/actuator/health`) keeps working because health
  stays public.
- The next free migration version is determined at implementation time (untracked feature work may add
  migrations).
