# Administrator and operations guide — Almanara EDMS backend

Version 1.0, 2026-10-19 (branch `main`, HEAD `cc32464` plus uncommitted work). Status of every procedure:
**[VT]** verified by an automated test, **[OBS]** observed in this repository (files, configuration) but not executed
as a procedure, **[NT]** not tested here. Legend: [documentation index](../DOCUMENTATION-INDEX.md#status-legend).
Existing deployment pages ([docker setup](../deployment/docker-setup.md),
[environment variables](../deployment/environment-variables.md)) remain valid where they agree with this guide; this
guide wins where they differ.

> **Safety rules that apply to every procedure here.** Never run a migration, a test or a "quick check" against a
> database you are not prepared to lose without an explicit decision. **Flyway has no target pin (since 2026-10-25):**
> when Flyway is enabled and startup reaches the migration step, pending migrations discovered at
> `classpath:db/migration` may be applied to the connected database, so **starting the application against a
> non-disposable database can be a database-changing action** (section 5.1). Files elsewhere in the repository, such
> as the parked V33 under `specs/012-bulk-generation-ledger/parked-c7/`, are not migrations; never copy one into
> `src/main/resources/db/migration` without an approved scope. Never override a Flyway setting outside the rule in
> section 5.1. Never paste secret values into tickets or logs.

## 1. Components and dependencies

| Component | Version / image (repository) | Required | Used for |
|---|---|---|---|
| Java runtime | 21 (`eclipse-temurin:21-jre-jammy` in `Dockerfile.prod`) | yes | the application (`java -jar app.jar`, port 8080) |
| PostgreSQL | 16 (`postgres:16-alpine` in compose) | yes | all data, schema `edms` |
| Redis | 7 (`redis:7-alpine`) | yes | caches, access-token blacklist, sign-in throttling (without it sign-in returns 503) |
| RabbitMQ | 4.0 management (`rabbitmq:4.0-management-alpine`) | yes for background work | document generation and email delivery queues |
| Cloudflare R2 | S3 API | yes (the app refuses to start without `R2_ENDPOINT`, `R2_ACCESS_KEY`, `R2_SECRET_KEY`; `R2_BUCKET` has a default in `dev` only) | templates, generated files, government files, signature images |
| Microsoft Graph | tenant app registration | for email | sending mail |
| LibreOffice | `libreoffice-core/-writer/-calc` installed in the image | for PDF output | Office → PDF conversion |

[OBS] from `Dockerfile.prod`, compose files and `application*.properties`.

## 2. Configuration

### 2.1 Profiles
`dev` (compose default; shows SQL; Hibernate `validate` in the properties, but the compose files set `SPRING_JPA_HIBERNATE_DDL_AUTO=none`; Hikari pool 20), `prod` (`ddl-auto=none`; Swagger/OpenAPI off;
WARN logging; Hikari default pool 10), base `application.properties` (shared; Swagger/OpenAPI off unless
`API_DOCS_ENABLED=true`, which no compose file sets). The `dev` profile refuses to start, naming the variable, when
`DB_PASSWORD`, `REDIS_PASSWORD`, `RABBITMQ_USER` or `RABBITMQ_PASSWORD` is missing or blank (DevCredentialsGuard,
CredentialConfigurationTest [VT]). [OBS]

### 2.2 Environment variables (keys only)

| Variable | Profiles | Purpose | Default |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | all | `dev` or `prod` | compose: `dev` |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | dev, prod | PostgreSQL connection (`?currentSchema=edms`) | dev: localhost, 5432, user `almanara`, no password default; prod: none |
| `REDIS_HOST`, `REDIS_PORT` | all | Redis | localhost, 6379 (prod: none) |
| `REDIS_PASSWORD` | dev (prod pending review) | Redis password; the dev compose Redis reads the same value from `secrets/redis-auth.conf` | none (must be set) |
| `RABBITMQ_HOST`, `RABBITMQ_PORT` | all | RabbitMQ | localhost, 5672 |
| `RABBITMQ_USER`, `RABBITMQ_PASSWORD` | all | RabbitMQ credentials; never `guest` | none (must be set) |
| `API_DOCS_ENABLED` | dev, default | Swagger UI and `/v3/api-docs` for a local run | `false` (prod: always off) |
| `JWT_SECRET` | all | HMAC key for access tokens | none (must be set) |
| `R2_ENDPOINT`, `R2_ACCESS_KEY`, `R2_SECRET_KEY`, `R2_BUCKET` | dev, prod | object storage; no defaults for the keys (R2StorageConfigurationTest [VT]) | dev bucket `almanara-documents` |
| `GRAPH_TENANT_ID`, `GRAPH_CLIENT_ID`, `GRAPH_CLIENT_SECRET`, `GRAPH_SENDER_EMAIL`, `GRAPH_BOUNCE_EMAIL` | dev, prod | Microsoft Graph mail | bounce in dev: `bounces@almanaraeg.com` |
| `CORS_ALLOWED_ORIGINS` | prod | allowed browser origins | dev: localhost 3000/4200/5173 |
| `FILE_MAX_SIZE`, `FILE_MAX_REQUEST_SIZE` | all | upload limits | 10MB, 12MB |
| `LIBREOFFICE_BINARY` | all | path of `soffice` | `soffice` |
| `NUMBERING_ZONE` | all | time zone of numbering periods | `Africa/Cairo` |
| `LIBREOFFICE_TIMEOUT_SECONDS` | (compose) | PDF conversion timeout in seconds (`app.libreoffice.timeout-seconds`, default 120; both compose files set 120). A value below 1 stops the application at startup (DOC-GAP-09 fixed 2026-10-20) [VT] | — |

### 2.3 Application tuning keys (`application.properties`)

| Key | Default | Meaning |
|---|---|---|
| `app.jwt.access-token-ttl-minutes` / `app.jwt.refresh-token-ttl-days` / `app.jwt.refresh-token-max-session-days` | 30 / 7 / 30 | access token, refresh idle window, absolute session cap |
| `app.jwt.refresh-reuse-grace-seconds` | 10 | grace before a rotated refresh token counts as reuse |
| `app.jwt.refresh-purge-cron` | `0 30 3 * * *` | purge of old refresh tokens |
| `app.auth.throttle.*` | see SRS FR-SEC-07 | sign-in and reset limits |
| `app.libreoffice.timeout-seconds` / `max-concurrent` / `acquire-timeout-ms` | 120 / 2 / 1000 | PDF conversion |
| `app.document.max-selected-rows` / `max-child-rows` / `max-expanded-rows` / `max-rendered-rows` | 5000 / 5000 / 10000 / 50000 | generation row limits |
| `app.document.presigned-url.max-seconds` | 3600 | longest download link |
| `app.outbox.confirm-timeout-ms` | 5000 | broker confirmation wait |
| `app.outbox.fast-path.threads` / `queue-capacity` | 2 / 500 | after-commit publisher pool (AUD-27) |
| `app.bulk.max-concurrent-requests` | 4 | bulk requests per instance (503 above it) |
| `app.bulk.item-lock-timeout-ms` / `item-statement-timeout-ms` | 5000 / 15000 | bulk item bounds; lock must be below statement (startup check) |
| `app.email.worker.concurrency` / `max-concurrency` / `prefetch` | 2 / 4 / (code default) | email worker |
| `app.email.processing-lease-minutes` / `recovery-interval-ms` / `max-attempts` | 30 / 60000 / 5 | email crash recovery |
| `app.email.max-recipients` / `max-attachments` / `max-attachment-bytes` / `max-body-chars` | 50 / 10 / 3145728 / 500000 | email request limits |

All values above are positive integers; a value below 1 (or a lock bound not below the statement bound) stops the
application at startup [VT for the `app.bulk.*` and `app.outbox.fast-path.*` keys].

## 3. Starting and stopping

### 3.1 Local / development (compose) [OBS, NT here]
`docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d` starts PostgreSQL, Redis, RabbitMQ and the app
(port 8080, debug 5005). **The dev compose mounts `./src` and the dev image runs `mvn spring-boot:run`**, so the
migration files under `src/main/resources/db/migration` in this checkout are what Flyway discovers at
`classpath:db/migration` at startup (section 5). PostgreSQL 5432, Redis 6379, RabbitMQ 5672/15672 and the debug port
5005 are published on 127.0.0.1 only (BR-010); the app port 8080 stays reachable. The dev overlay requires
`DB_PASSWORD`, `REDIS_PASSWORD`, `RABBITMQ_USER` and `RABBITMQ_PASSWORD` (no defaults) and starts Redis with the
password from `secrets/redis-auth.conf` ([environment variables](../deployment/environment-variables.md));
configuration checked by ComposeCredentialsTest [VT], runtime behavior not yet verified [NT]. Existing
volumes keep their original database password and RabbitMQ users: align them before switching (operator task).
The base file's own credential defaults and the prod overlay are unchanged, pending the production review.

### 3.2 Production [OBS, NT]
`Dockerfile.prod` builds with `mvn package -DskipTests` (tests do not run in the image build) and runs
`java -jar app.jar`. `docker-compose.prod.yml` reads `.env.prod`. **Whether production combines the base and prod
compose files is unresolved (BR-010)**, which decides whether the datastores' ports are published. Before starting a v1
build, complete the deploy checklist (section 5.3).

### 3.3 Health
`GET /actuator/health` (public) is the compose healthcheck (`curl -f http://localhost:8080/actuator/health`). [OBS]

## 4. Access administration

### 4.1 First administrator [VT: AuthBootstrapRegistrationPostgresTest]
On a new, empty database call `POST /api/v1/auth/register` once (username 3-50, email, full name, password ≥ 8). The
account becomes ADMINISTRATOR. Any later registration is refused (403). Do this immediately after the first start of a
new installation: until then anyone who can reach the API can claim the administrator account.

### 4.2 Users, roles, permissions [VT]
Through the API ([user manual 3](../user-manual/user-manual.md#3-administration)). Seeded roles and their permissions:
[roles and permissions](../security/roles-and-permissions.md). The ADMINISTRATOR role cannot be modified. The deleted
list and purge of generated documents need two permissions that are not seeded (DOC-GAP-01): do not create them
without the owner's decision. Before the first v1 start, operator check B1 in
`specs/011-shipment-document-auto-generation/operator-handoff-db-status.md` lists any HR-assignable role that holds a
permission HR may no longer assign (DOC-GAP-11); checks B4-B6 list permissions created or renamed at runtime, the
generated-document purge permissions, and active users who already hold a system-level permission through an
HR-assignable role; check B7 lists roles whose name doubled as a `ROLE_*` authority and the users who lose that ability
when v1 starts (DL-20). Renaming a permission that a role holds is refused (400) from v1 on (DL-15). To edit the MANAGEMENT
role, send `hrAssignable=false` in the same `PUT` (DOC-GAP-12).

### 4.3 Disable access quickly [VT]
Disable or lock the user (`PATCH /users/{id}/status`), terminate the employee (also revokes sessions), or ask the user
to call logout-all. Rotating `JWT_SECRET` invalidates every access token at once (refresh tokens are stored hashed and
stay valid; users then need a new access token via refresh) [NT].

## 5. Database and migration safety

### 5.1 Rules [VT: FlywayTargetGuardTest, FlywayTargetPostgresTest, FlywayValidationPolicyConfigTest, ComposeFlywayOverridesTest]
- Flyway runs at startup (`spring.flyway.enabled=true`, schema `edms`, `validate-on-migrate=true`,
  `baseline-on-migrate=false`, `out-of-order=false`).
- **No target pin** (Spec 011 §31 BC-D3, 2026-10-25): `spring.flyway.target` is set in no properties file or profile
  (FlywayTargetGuardTest). When Flyway is enabled and startup reaches the migration step, Flyway discovers migrations
  at `classpath:db/migration` and may apply pending ones to the connected database; the chain is V1-V32. Validation
  runs first (`validate-on-migrate=true`); a validation error that is not ignored, or a failed migration, is expected
  to make startup fail. With `ignore-migration-patterns=*:future` (FlywayValidationPolicyConfigTest), applied migrations
  newer than any discovered migration are ignored by validation rather than reported. The Ledger migration V33 had no
  row in DEV at the read-only check of 2026-10-25 (EV-BC-1) and is parked in
  `specs/012-bulk-generation-ledger/parked-c7/`, which is not on that classpath location; it is not applied and not
  restored (BC-D4). Flyway's `migrate` does not roll back an applied migration; reversing one needs a separately
  reviewed change (for example a new forward migration or manual DDL). This project has only versioned `V` migrations
  and no undo scripts.
- **Flyway configuration policy and tested Compose constraints.** *Operational policy (not technically enforced
  everywhere):* Flyway is configured in `application*.properties`; the only other approved Flyway entries are the three
  Compose environment entries listed below, which restate values already in `application.properties`. Do not set any
  other `spring.flyway.*`, `SPRING_FLYWAY_*` or `FLYWAY_*` value through environment variables, JVM system properties,
  command-line arguments or any other configuration source without the owner's approval.
  *Test-enforced, for the surfaces the tests read:* ComposeFlywayOverridesTest asserts that the app service
  environment of `docker-compose.yml`, `docker-compose.dev.yml` and `docker-compose.prod.yml` produces no Flyway
  violation, where the only permitted Flyway entries are `SPRING_FLYWAY_ENABLED=true`,
  `SPRING_FLYWAY_LOCATIONS=classpath:db/migration` and `SPRING_FLYWAY_BASELINE_ON_MIGRATE=false` (its own checks show
  the detector also flags relaxed key spellings, `SPRING_APPLICATION_JSON`, `SPRING_CONFIG_ADDITIONAL_LOCATION`,
  `JAVA_TOOL_OPTIONS`, a wrong value for a permitted key, and Flyway settings embedded in values such as `MAVEN_OPTS` or
  `JAVA_OPTS`); that the app service declares no `command` or `entrypoint`; that the project root holds exactly those
  three compose files and `Dockerfile.dev`/`Dockerfile.prod`; and that the Dockerfiles contain none of its listed
  Flyway or config override tokens. FlywayTargetGuardTest asserts that the test JVM itself has no `SPRING_FLYWAY_*` or
  `FLYWAY_*` environment variable or system property. These tests do not read the environment, JVM arguments, launch
  commands, `.env` files or other configuration sources of a real deployment; those have not been inspected.
- If you remove or rename a migration file, stale copies may remain in build output (`target/classes`) and still be
  discovered; in that case run `mvn clean` to remove the stale output. FlywayTargetGuardTest checks that the migration
  file paths on the test classpath match those in `src/main/resources/db/migration` (names only, not contents). Neither
  replaces checking the runtime classpath and the database's `flyway_schema_history`.
- Never edit an applied migration (checksums), never run `flyway clean`, `repair` or `baseline` against a database you
  care about.

### 5.2 Status checks of non-disposable databases (Spec 011 OPDB-1) [NT; owner/operator action]
Before releasing Spec 011, the **named database operator** runs the read-only procedure in
`specs/011-shipment-document-auto-generation/operator-handoff-db-status.md` on every non-disposable database (versions
29-33, checksums, presence of the V31 column and the V33 tables) and returns the results to the owner. If any target
database already has V33, release is blocked until the owner decides on a successor migration. Expected checksums of
V29-V32 are recorded there.

### 5.3 Deploy checklist (keys only) [OBS]
1. No `SPRING_FLYWAY_*` key other than the three allowed values; no `FLYWAY_*`, `SPRING_APPLICATION_JSON`,
   `SPRING_CONFIG_*`, `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS`, `_JAVA_OPTIONS` in `.env.prod` or the runtime environment.
2. Any `APP_BULK_*` / `APP_OUTBOX_*` value is a positive integer, item lock timeout below item statement timeout.
3. The Hikari pool size in use is recorded next to `app.bulk.max-concurrent-requests` (the bound assumes 10).
4. OPDB-1 evidence exists for the target database.

### 5.4 Backups [UK]
No backup or restore procedure exists in the repository. Define one before production use; it is outside what this
documentation can verify.

## 6. Monitoring

| What | Where | Status |
|---|---|---|
| Liveness | `GET /actuator/health` | OBS |
| Metrics | `GET /actuator/prometheus` (needs a user with `SYSTEM_METRICS_READ`; Prometheus text format from `micrometer-registry-prometheus`) | VT (ActuatorAuthorizationTest, E2eFindingsRegressionIT on the real endpoint) |
| Build info | `GET /actuator/info` (`SYSTEM_METRICS_READ`) | VT |
| Logs | stdout, pattern `logging.pattern.console`; level INFO (base), DEBUG (dev), WARN (prod) | OBS |

Useful log lines to alert on (text from the code): "Immediate publish of outbox message … not started" (fast-path
queue full; the poller delivers), "Failed to publish outbox message" (broker problem), "Document moved to DLQ", "Email
delivery retries exhausted", "Refresh token reuse detected". [OBS]

## 7. Diagnostics and recovery

| Symptom | Mechanism (verified) | Operator action |
|---|---|---|
| Documents stay PROCESSING | generation message waits in the outbox; the poller retries every 5 s, FAILED rows are retried after 1 h, after 5 failed publishes the document is marked FAILED | check RabbitMQ; when back, delivery resumes by itself [VT]; users can requeue FAILED documents |
| A document lands in the DLQ | the DLQ listener marks its outbox row FAILED; the row is republished after 1 h (up to 5 attempts, the consumer ignores a stale or finished one), then the document is marked FAILED | inspect the log for the cause [VI: the DLQ listener has no test; the recoverer is VT, DocumentGenerationFailureRecovererTest] |
| Emails not sent | QUEUED/PROCESSING emails are retried (1-5 s back-off), a worker crash is recovered after the 30-minute lease, FAILED after 5 attempts | check Graph credentials and the log; there is no API to resend a FAILED email (DOC-GAP-05) [VT] |
| Sign-in answers 503 | Redis unavailable; sign-in fails closed | restore Redis [VT] |
| Bulk generation answers 503 | instance at `app.bulk.max-concurrent-requests` | expected under load; clients retry after 5 s [VT] |
| Startup fails on Flyway validation | a migration file differs from the applied checksum (a migration above the target does **not** fail startup; it is skipped) | do not repair; escalate to the owner (section 5) [VT for the validation policy] |
| Startup fails with an `app.*` value error | a tuning value below 1 or lock ≥ statement bound | correct the value [VT] |
| PDF conversion fails | LibreOffice missing or timing out (120 s, 2 at a time) | check `LIBREOFFICE_BINARY` and the image [VT for conversion] |

Read-only SQL for diagnosis (run only as a read-only role, never write) [NT]:

```sql
SELECT status, count(*) FROM edms.outbox_messages GROUP BY status;
SELECT status, generation_status, count(*) FROM edms.generated_documents WHERE is_active GROUP BY 1, 2;
SELECT status, count(*) FROM edms.email_messages GROUP BY status;
```

## 8. Testing an installation safely

The test suite migrates and may clean its database: run it only against throwaway containers, exactly as `README.md`
("Running the tests") describes (`edms-it-postgres` on 127.0.0.1:55432, `edms-it-redis` on 56379, RabbitMQ pointed at a
closed port). The last full run: 2592 tests, 0 failures (Spec 011 evidence EV-R18-14). [VT]

## 9. Not covered (unknown here)

Production topology, scaling, TLS termination and reverse proxy (`server.forward-headers-strategy=none`), backups,
log shipping, alerting, secret rotation procedures, the client application's deployment.
