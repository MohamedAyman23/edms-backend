# Feature Specification: F3 — Authentication Throttling Hardening

**Feature Branch**: none (work on `main`; no branches are created for this feature)

**Created**: 2026-10-07

**Status**: Approved design — ready for planning

**Input**: F3 audit of brute-force, password-spraying and password-reset abuse on `/api/v1/auth/**` (Product
Edition security hardening, after F1, F2, F4 and F5), plus the approved decisions recorded below.

## Context

Security hardening history on `main`: `ccddab3` (inactive grants, Redis fail-closed for JWT checks), `3467457`
(F1 default-deny CRUD), `27fdabf` (F2 privilege escalation), `dbd4b31` (F4 audit integrity), `0e2b702` (F5
configuration). F3 adds abuse throttling in front of the unauthenticated auth endpoints. It does not change the
authenticated request path (JWT → Redis `jti` blacklist → DB security lookup → authorities → `@PreAuthorize`).

### Audit findings (verified)

| ID | Finding | Evidence |
|---|---|---|
| F3-1 | Unlimited login attempts: no per-account, per-IP or per-pair limit; every attempt runs BCrypt. | `AuthController.login` calls `AuthService.authenticate` → `AuthenticationManager.authenticate` directly; no throttle anywhere (`SECURITY-HANDOFF.md` F3). Failures only write a `LOGIN_FAILURE` audit row. |
| F3-2 | Unlimited forgot-password requests: each call for a real, enabled account invalidates prior tokens, creates a token and sends an email. | `AuthController.forgotPassword` → `PasswordResetService.createResetToken` (token + `PASSWORD_RESET_REQUESTED` audit + `sendAfterCommit`). Response is already a generic 202. |
| F3-3 | Unlimited reset-password attempts. | `AuthController.resetPassword` → `PasswordResetService.resetPassword`; no limit. Token is 256-bit random and SHA-256 hashed, so guessing is not practical, but the endpoint is free to hammer. |
| F3-4 | Login username length is unbounded at the API, while the column is `VARCHAR(50)`. | `LoginRequest` has only `@NotBlank`; `User.username` is `length = 50` (`V1__initial_schema.sql`); `AuthService` truncates the audited name to 50. |

Existing building blocks: `StringRedisTemplate` (as in `TokenBlacklistService`), `TokenHasher.sha256Hex`,
`ClientInfo.from(request)` (IP = `getRemoteAddr()`; F5 pinned `server.forward-headers-strategy=none`),
`AuditLogService.logSecurityEventInNewTransaction`, `GlobalExceptionHandler`.

## Approved decisions

1. **Scope**: login brute-force/password-spraying protection, forgot-password abuse protection, loose
   reset-password abuse protection.
2. **Out of scope**: DB account lock/unlock (`User.account_non_locked` is not used for automatic throttling),
   403 authorization throttling, any change to JWT/refresh authorization behavior, forwarded-header trust.
3. **Mechanism**: Redis-backed temporary fixed-window counters, updated atomically by a single Lua script,
   evaluated before password verification (BCrypt).
4. **Login limits** (all limits and windows configurable):
   - username + IP: 5 attempts / 15 minutes
   - username: 20 attempts / 15 minutes
   - IP: 100 attempts / 15 minutes
5. **Keys**: SHA-256 (`TokenHasher.sha256Hex`) of username/IP/email material; no raw identifiers in Redis keys.
   Client IP is `getRemoteAddr()` only (via `ClientInfo`); forwarded headers are not trusted in F3.
6. **Successful login** clears the username-scoped counters (username + IP, username); it does NOT clear the
   IP-wide counter.
7. **Throttled login**: HTTP 429 with `Retry-After`; a generic body identical for existing and non-existing
   usernames; password verification does not run.
8. **Redis failure**: fail open — log WARN, continue with normal authentication, no in-memory fallback. Redis is
   infrastructure, not an authorization authority.
9. **Audit**: new action `LOGIN_THROTTLED`, written once when a counter crosses its threshold, not once per
   rejected request.
10. **Forgot password**: configurable per-email limit; always the generic 202; once throttled, no further
    token or email.
11. **Reset password**: loose configurable per-IP limit only; token security/design unchanged.
12. **Validation**: `@Size(max = 50)` on `LoginRequest.username` (matches the column and the existing audit
    truncation).
13. **Implementation shape**: new `LoginThrottleService` (security service package); minimal `AuthController`
    wiring; `AuthService` and `PasswordResetService` unchanged; no Flyway migration; reuse existing Redis,
    `TokenHasher`, `ClientInfo` and audit infrastructure.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Login brute force and password spraying are throttled (Priority: P1)

An attacker repeatedly trying passwords for one account (from one or many IPs), or many accounts from one IP,
is rejected with 429 once a limit is reached, without the server running BCrypt for the rejected attempts.
Legitimate users who log in successfully are not penalized by their earlier typos.

**Why this priority**: Online password guessing is unlimited today and each attempt costs a BCrypt hash.

**Independent Test**: `LoginThrottleService` against a real Redis (Testcontainers) plus a controller-level
MockMvc test with a mocked `AuthService` verifying that a throttled request never reaches it.

**Acceptance Scenarios**:

1. **Given** 5 attempts for username `u` from IP `A` within 15 minutes, **When** a 6th attempt is made from
   `A`, **Then** the response is 429 with `Retry-After` (seconds until the window resets, ≥ 1), and
   `AuthService.authenticate` / BCrypt is not invoked.
2. **Given** 20 attempts for `u` spread over several IPs in the window, **When** another attempt for `u`
   arrives from a fresh IP, **Then** it is 429.
3. **Given** 100 attempts from IP `A` across many usernames in the window, **When** another attempt arrives
   from `A`, **Then** it is 429.
4. **Given** a throttled username that does not exist and a throttled username that exists, **Then** both 429
   responses have the same status, headers (apart from the `Retry-After` value) and body.
5. **Given** 4 failed attempts for `u` from `A`, **When** the 5th attempt succeeds, **Then** the username + IP
   and username counters for `u` are deleted and the IP counter for `A` is not.
6. **Given** a window has expired (TTL elapsed), **When** a new attempt arrives, **Then** counting restarts
   at 1 and the attempt is allowed.

---

### User Story 2 - Throttling is consistent across instances and under concurrency (Priority: P1)

Parallel requests and multiple application instances sharing one Redis cannot exceed a limit.

**Why this priority**: A check-then-increment design lets concurrent bursts slip through; per-node state lets
attackers spread across instances.

**Independent Test**: Real Redis; N concurrent calls to the throttle check, and two `LoginThrottleService`
instances (separate templates/connection factories) pointed at the same Redis.

**Acceptance Scenarios**:

1. **Given** limit 5 and 50 concurrent attempts for the same username + IP, **Then** exactly 5 are allowed.
2. **Given** two service instances sharing Redis, **When** attempts alternate between them, **Then** the
   combined count is enforced (6th attempt rejected regardless of instance).

---

### User Story 3 - A Redis outage does not lock users out (Priority: P1)

If Redis is unreachable, login proceeds normally (unthrottled) and a WARN is logged.

**Why this priority**: Throttling is a defense layer; it must not turn a cache outage into a login outage.
(Authenticated requests keep their existing fail-closed 503 behavior from `ccddab3`; F3 does not change it.)

**Independent Test**: Throttle service with a Redis template whose calls throw `DataAccessException`
(`RedisConnectionFailureException`); controller test with that service.

**Acceptance Scenarios**:

1. **Given** Redis is down, **When** a login with valid credentials is made, **Then** it succeeds (200) and a
   WARN is logged; no 429 and no 503 is produced by the throttle.
2. **Given** Redis is down, **When** the success-path counter reset fails, **Then** the login still returns 200.
3. **Given** Redis is down, **Then** no in-memory counters are kept (subsequent attempts are not throttled
   locally).

---

### User Story 4 - Throttling is audited without flooding the audit log (Priority: P2)

Security staff can see when an account or IP hit a limit, with one audit row per crossing, not per request.

**Independent Test**: Real Redis + mocked `AuditLogService`; exceed a limit by many requests.

**Acceptance Scenarios**:

1. **Given** the username + IP limit is 5, **When** attempts 6..30 are made in the same window, **Then**
   exactly one `LOGIN_THROTTLED` event is recorded for that counter.
2. **Given** a new window after expiry, **When** the limit is crossed again, **Then** one new event is recorded.

---

### User Story 5 - Forgot-password cannot be used to spam mailboxes (Priority: P1)

Repeated forgot-password requests for one email stop generating tokens and emails once the limit is reached,
while the caller always receives the same generic 202.

**Independent Test**: Controller test with real Redis (or the throttle service) and a mocked
`PasswordResetService`.

**Acceptance Scenarios**:

1. **Given** the per-email limit has been reached, **When** another request for that email arrives, **Then**
   the response is 202 with the same (empty) body and `PasswordResetService.createResetToken` is not called.
2. **Given** requests for an unknown email, **Then** responses are 202 both before and after the limit.
3. **Given** Redis is down, **Then** the request proceeds as today (202, service called) and a WARN is logged.

---

### User Story 6 - Reset-password has a loose per-IP abuse limit (Priority: P3)

**Acceptance Scenarios**:

1. **Given** the per-IP reset limit has been reached, **When** another reset request arrives from that IP,
   **Then** the response is 429 with `Retry-After` and `PasswordResetService.resetPassword` is not called.
2. **Given** the limit has not been reached, **Then** behavior is unchanged (valid token → 200; invalid →
   existing error).

---

### User Story 7 - Over-long login usernames are rejected early (Priority: P3)

**Acceptance Scenarios**:

1. **Given** a login request with a 51-character username, **Then** the response is 400 (existing validation
   format), no throttle counter is incremented and authentication is not invoked.
2. **Given** a 50-character username, **Then** validation passes.

### Edge Cases

- Username key material is exactly as submitted (not lower-cased or trimmed): username lookup is
  case-sensitive, so a case variant is a different (usually non-existent) account and cannot be used to guess
  the real account's password.
- Email key material for forgot-password is exactly as submitted too: the email lookup is case-sensitive, so
  only the exact stored address can trigger a reset email.
- IPv6 and IPv4 addresses are hashed as returned by `getRemoteAddr()`; no prefix aggregation in F3.
- Rejected attempts still increment the counters (all keys are incremented in the same script); the fixed
  window TTL is set only when a key is created, so rejected traffic never extends a window.
- When several login counters are exceeded, `Retry-After` is the longest remaining TTL among the exceeded
  counters, rounded up to whole seconds.
- The IP-wide counter counts all attempts, including successful ones; offices behind one NAT share it
  (100 / 15 min is the configurable default for that reason).
- An unauthenticated attacker can deliberately exhaust a victim's username counter (temporary lockout of that
  username for at most one window). This is the accepted trade-off of username-scoped limits; no DB lock is
  involved and it clears automatically.
- `/register` (bootstrap admin only), `/refresh`, `/logout`, `/logout-all` are not throttled in F3.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: A new `LoginThrottleService` MUST, before authentication, atomically (one Lua script via
  `StringRedisTemplate.execute(RedisScript, ...)`) increment the three login counters, set each key's expiry to
  its window only when the key is new, and return the counts and remaining TTLs. The request is rejected if any
  count exceeds its limit.
- **FR-002**: Redis keys MUST be namespaced (e.g. `auth:throttle:login:uip:<sha256>`,
  `auth:throttle:login:u:<sha256>`, `auth:throttle:login:ip:<sha256>`, `auth:throttle:forgot:email:<sha256>`,
  `auth:throttle:reset:ip:<sha256>`) with hash input from `TokenHasher.sha256Hex`; the username + IP key hashes
  both parts together with an unambiguous separator. No raw username, email or IP appears in any key.
- **FR-003**: `AuthController.login` MUST call the throttle check before `AuthService.authenticate`, using
  `ClientInfo.from(http).ipAddress()`. On rejection it MUST NOT call `AuthService` (so no user lookup and no
  BCrypt run).
- **FR-004**: A rejected login MUST return HTTP 429 with a `Retry-After` header (integer seconds ≥ 1) and a
  fixed generic `ApiError` body (e.g. "Too many login attempts. Try again later."), independent of whether the
  username exists. The 429 mapping MUST go through `GlobalExceptionHandler` (a dedicated exception, or a
  `ResponseStatusException` whose handler propagates the `Retry-After` header).
- **FR-005**: After a successful `AuthService.authenticate`, the controller MUST ask `LoginThrottleService` to
  delete the username + IP and username counters for that username. The IP counter MUST NOT be cleared.
- **FR-006**: Any Redis failure (`DataAccessException`, including connection failures and timeouts) in check,
  reset or forgot/reset throttling MUST be caught inside the throttle service, logged at WARN (without raw
  username/email), and treated as "allowed". No in-memory fallback.
- **FR-007**: `LOGIN_THROTTLED` MUST be recorded via `AuditLogService.logSecurityEventInNewTransaction` only
  when a counter value equals limit + 1 (the first rejected attempt of that window), at most once per counter
  per window. Entity type `Authentication`; entity id = attempted username truncated to 50 for username-scoped
  counters (consistent with `LOGIN_FAILURE`), or a fixed marker for the IP counter; the crossed scope
  (`USERNAME_IP`, `USERNAME`, `IP`) recorded in the event detail. Audit failure MUST NOT change the 429.
- **FR-008**: `AuthController.forgotPassword` MUST consult a per-email counter (atomic increment with window
  expiry). If the limit is exceeded it MUST return 202 without calling `PasswordResetService.createResetToken`
  (no token, no email, no audit row); otherwise behavior is unchanged. The response is always 202 with no body.
- **FR-009**: `AuthController.resetPassword` MUST consult a per-IP counter. If exceeded it MUST return 429 with
  `Retry-After` and not call `PasswordResetService.resetPassword`. Token generation, hashing, expiry and
  single-use rules are unchanged.
- **FR-010**: `LoginRequest.username` MUST carry `@Size(max = 50)`. `@Valid` runs before the controller body,
  so over-long requests touch neither the counters nor authentication.
- **FR-011**: All limits and windows MUST be configurable properties under one prefix (e.g.
  `app.auth.throttle.*`, bound with `@ConfigurationProperties` or `@Value`), with these defaults:

  | Counter | Default limit | Default window |
  |---|---|---|
  | login username + IP | 5 | 15 min |
  | login username | 20 | 15 min |
  | login IP | 100 | 15 min |
  | forgot-password per submitted email | 3 | 1 h |
  | reset-password per IP | 30 | 15 min |
- **FR-012**: `User.account_non_locked` MUST NOT be read or written by the throttle. `AuthService`,
  `PasswordResetService`, `JwtAuthenticationFilter`, `SecurityConfig` filter rules and the refresh/logout flows
  MUST be unchanged. No Flyway migration.
- **FR-013**: The obsolete hint in `ClientInfo` ("set server.forward-headers-strategy=native") MAY be corrected
  to reflect F5 (`none`); `ClientInfo` behavior MUST NOT change.

### Verification Requirements

Redis-backed tests use a Redis Testcontainer (`GenericContainer` with a `redis:7` image) annotated
`@Testcontainers(disabledWithoutDocker = true)`; controller tests use MockMvc with the real
`GlobalExceptionHandler` and validation.

- **VR-001** (threshold): each login counter rejects exactly at limit + 1 (US1 scenarios 1–3).
- **VR-002** (atomicity/concurrency): 50 concurrent checks against limit 5 allow exactly 5 (US2.1).
- **VR-003** (multi-instance): two service instances on one Redis enforce a combined count (US2.2).
- **VR-004** (TTL): with a short configured window (e.g. 1–2 s), the counter resets after expiry; rejected
  attempts do not extend the TTL (US1.6).
- **VR-005** (success reset): success deletes username + IP and username keys, keeps the IP key (US1.5).
- **VR-006** (Redis outage): check, reset and forgot/reset counters fail open with WARN; login and
  forgot-password proceed (US3, US5.3).
- **VR-007** (hashed keys): scan Redis keys after attempts; none contains the raw username, email or IP, and
  each matches the namespaced `<sha256 hex>` pattern.
- **VR-008** (HTTP contract): 429 + `Retry-After` (integer ≥ 1) + generic body for throttled login and reset.
- **VR-009** (no BCrypt): with the throttle rejecting, `AuthService.authenticate` (and therefore
  `AuthenticationManager` / `PasswordEncoder`) is never invoked — verified with Mockito `never()`.
- **VR-010** (enumeration): throttled responses for an existing and a non-existing username are identical
  apart from the `Retry-After` value.
- **VR-011** (audit once): many rejected attempts in one window produce exactly one `LOGIN_THROTTLED` call per
  crossed counter (US4).
- **VR-012** (forgot-password): after the per-email limit, response stays 202 and `createResetToken` is not
  called; unknown emails get 202 throughout (US5).
- **VR-013** (reset-password): 429 after the per-IP limit; service not called (US6).
- **VR-014** (validation): 51-character username → 400, 50 → accepted; throttle and `AuthService` not invoked
  on 400 (US7). May extend an existing DTO validation test style (`UserRequestValidationTest`).
- **VR-015**: Where practical, show the new tests fail against pre-F3 code (old-code reproduction), as for
  F1, F2, F4 and F5.
- **VR-016** (regression): rerun `AuthControllerErrorStatusTest`, `PasswordResetServiceTest`,
  `AuthServiceLogoutTest`, `AuthServiceRegisterTest`, `SecurityRedisOutageFlowTest`,
  `JwtAuthenticationFilterTest`, `AuditLogServiceIdentityTest`, `CrudEndpointAuthorizationTest`; then
  `mvn -DskipTests compile` and `git diff --check`. No full suite unless a targeted failure suggests a broader
  regression.

### Change Boundaries

- Expected files: new `LoginThrottleService` (plus its Lua script, inline or under `src/main/resources`), a
  throttle exception/handler entry if needed, a properties holder if used, `AuthController.java`,
  `LoginRequest.java`, `GlobalExceptionHandler.java` (429 + `Retry-After`), `application.properties`
  (defaults), optionally `ClientInfo.java` (comment only), and new tests. Nothing else unless a test proves it
  necessary.
- `AuthService.java` has uncommitted user changes in the working tree; F3 MUST NOT modify it.
- Preserve unrelated working-tree changes. Do not modify `SECURITY-HANDOFF.md`, `EDMS-BUG-AUDIT.md`,
  `specs/004-document-engine-hardening/`, `specs/006-email-delivery-hardening/` or other existing specs.
- Stage explicit paths only; commit only when asked; never push.
- Out of scope: DB account lock/unlock, 403 throttling/auditing, JWT/refresh changes, trusted-proxy / forwarded
  header configuration, CAPTCHA, per-IP limits on forgot-password, IP prefix aggregation.

### Key Entities

- **Throttle counter** (Redis, transient): key = namespace + SHA-256 of the material as submitted; value = attempt
  count in the current fixed window; TTL = window length set at creation.
- **Audit action `LOGIN_THROTTLED`**: security event recorded once per counter crossing; no schema change.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: No more than the configured number of login attempts per counter per window reach password
  verification, under concurrency and across instances.
- **SC-002**: 0 throttled requests invoke authentication/BCrypt; 0 throttled responses differ by username
  existence (apart from `Retry-After`).
- **SC-003**: A Redis outage causes 0 additional login or forgot-password failures.
- **SC-004**: At most one `LOGIN_THROTTLED` audit row per counter per window.
- **SC-005**: After the per-email limit, 0 additional reset emails are sent for that email in the window.
- **SC-006**: All new and listed existing targeted tests pass; `git diff --check` is clean.

## Assumptions

- Client IP is the TCP peer (`getRemoteAddr()`, F5 `forward-headers-strategy=none`); F3 does not trust
  forwarded headers. Behind a reverse proxy, the IP-based limits (login IP, login username + IP, reset-password
  per IP) may therefore apply to all clients sharing that proxy IP until trusted-proxy configuration is
  introduced (separate future work). The limits are configurable meanwhile.
- SHA-256 of usernames/emails/IPs is pseudonymization, not secrecy (low-entropy inputs); it keeps raw
  identifiers out of Redis key listings, which is the approved goal.
- Redis calls are bounded by the existing `spring.data.redis.timeout=1000ms`, so fail-open adds at most that
  latency during an outage.
- Spring Data Redis Lua scripting (`DefaultRedisScript`) is available through the existing
  `spring-boot-starter-data-redis` dependency; no new dependency is required beyond Testcontainers' generic
  container already in the test classpath.
