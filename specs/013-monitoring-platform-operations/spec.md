# Spec 013 — Monitoring and Platform Operations

**Status update (2026-10-25):** DEFERRED — not part of the current version (Spec 011 §31 BC-D7). Planning documents only. The implementation described in section 3 was never committed and is not in the repository.

**Status (2026-10-22):** the monitoring changes for roadmap 2.2 are present only in the uncommitted working
tree. The reported configuration does not meet MON-D5 (authenticated AND network-restricted), and `/actuator/info`
exposure is unresolved against MON-D6 (PO-3e). Evidence is REPORTED only. Nothing is committed, released or
deployed; the workstream is not release-ready. The current anonymous management-port configuration is not an
accepted security architecture. The Platform Operations screen is a proposed direction only (RM-D4, MON-D8).
Monitoring implementation is deferred by the owner's project sequencing decision ([decisions.md](decisions.md)):
it resumes after the Ledger (Spec 012), the Notification Center and the design-only SaaS requirements/discovery
and architecture milestone (roadmap 6.0), and is then reassessed against the resulting SaaS architecture. SaaS
implementation and deployment (roadmap 6) stay after the Almanara deployment; Monitoring remains a Core closure (4)
requirement, and the release gates in section 8 are unchanged.

## 1. Purpose and scope
Roadmap milestones 2.1 (monitoring gap assessment) and 2.2 (monitoring completion), and RM-D4 as proposed future
scope. Decisions: [decisions.md](decisions.md). Evidence: [evidence.md](evidence.md). Roadmap:
`specs/000-project-roadmap/roadmap.md` sections 3, 4.2, 4.2.1 and 6.

## 2. Assessment 2.1 (conversation-reported, 2026-10-22)
Reported in the conversation; no separately written or independently verified report exists (roadmap F12).
Starting point: roadmap 4.2, state of 2026-10-21. Reported gaps: actuator served on 8080 behind
`SYSTEM_METRICS_READ`; no liveness/readiness split; no custom outbox, document-generation, email or DLQ metrics; no
common metric tag; no build information; scraper access undecided (E2E-D11).

## 3. Working-tree implementation (source-level observations, verified by reading on 2026-10-22; uncommitted)
- `src/main/resources/application.properties`: `management.server.port=8081`; `management.server.address=127.0.0.1`;
  `management.endpoints.web.exposure.include=health,info,prometheus`; `management.endpoint.health.show-details=never`
  and `show-components=never`; `management.endpoint.health.probes.enabled=true`; liveness group `livenessState`;
  readiness group `readinessState,db,redis`; `management.metrics.tags.application=almanara-edms`; HTTP histogram
  opt-in via `METRICS_HTTP_HISTOGRAM_ENABLED` (default `false`); `app.metrics.outbox.sample-interval-ms=30000`.
- `src/main/java/com/almanara/edms/common/config/SecurityConfig.java`, `managementFilterChain` (`@Order(1)`, selected
  when the request's local port equals `local.management.port`): anonymous access to `/actuator/health`,
  `/actuator/health/liveness`, `/actuator/health/readiness`, `/actuator/prometheus`, `/actuator/info`; every other
  path denied. The 8080 chain's rules are unchanged; actuator is not served on 8080.
- Metric names defined in source: `edms.outbox.pending`, `edms.outbox.pending.oldest.age`, `edms.outbox.publish`
  (tags `path`, `type`, `result`), `edms.document.generation` (tag `result`), `edms.email.delivery` (tag `result`),
  `edms.document.dlq.received`. Their correctness and runtime collection are not claimed.
- `pom.xml`: `spring-boot-maven-plugin` `build-info` goal.
- `docker-compose.yml`, `docker-compose.prod.yml`: healthcheck `http://localhost:8081/actuator/health/liveness`;
  `docker-compose.yml` sets `MANAGEMENT_SERVER_ADDRESS: 0.0.0.0` inside the container; no compose file publishes 8081.
- `docs/operations/admin-operations-guide.md`: sections 1, 2.2, 3.3 and 6.

### File inventory (monitoring-related; from `git status` on 2026-10-22)
Pre-existing, unrelated changes are excluded, among them
`src/main/java/com/almanara/edms/common/web/GlobalExceptionHandler.java`, `CLAUDE.md`,
`docs/DOCUMENTATION-INDEX.md`, `specs/011-shipment-document-auto-generation/evidence.md` and other modified tests.
Modified:
- `pom.xml`; `docker-compose.yml`; `docker-compose.prod.yml`; `src/main/resources/application.properties`
- `src/main/java/com/almanara/edms/common/config/SecurityConfig.java`
- `src/main/java/com/almanara/edms/common/outbox/repository/OutboxRepository.java`
- `src/main/java/com/almanara/edms/common/outbox/service/OutboxMessagePublisher.java`
- `src/main/java/com/almanara/edms/document/engine/messaging/DocumentGenerationConsumer.java`
- `src/main/java/com/almanara/edms/document/engine/messaging/DocumentGenerationDlqListener.java`
- `src/main/java/com/almanara/edms/email/delivery/EmailDeliveryWorker.java`
- `src/main/java/com/almanara/edms/email/delivery/EmailDeliveryFailureRecoverer.java`
- `src/test/java/com/almanara/edms/common/config/SecurityConfigurationPropertiesTest.java`
- `src/test/java/com/almanara/edms/common/web/E2eFindingsRegressionIT.java`
- `docs/operations/admin-operations-guide.md`
New:
- `src/main/java/com/almanara/edms/common/outbox/service/OutboxMetrics.java`
- `src/test/java/com/almanara/edms/common/config/ManagementEndpointSecurityTest.java`
- `src/test/java/com/almanara/edms/common/config/ComposeManagementPortTest.java`
- `src/test/java/com/almanara/edms/common/outbox/service/OutboxMetricsTest.java`
- `src/test/java/com/almanara/edms/common/outbox/service/OutboxPublishMetricsTest.java`
- `src/test/java/com/almanara/edms/document/engine/messaging/DocumentGenerationMetricsTest.java`
- `src/test/java/com/almanara/edms/document/engine/messaging/DocumentGenerationDlqMetricsTest.java`
- `src/test/java/com/almanara/edms/email/delivery/EmailDeliveryMetricsTest.java`

## 4. Security gaps and unmet owner requirements
- MON-D5 not met: no authentication on 8081; network restriction relies on listener binding and Docker networking.
- MON-D6 unresolved: `/actuator/info` is anonymous on 8081; exposure policy open (PO-3e).
- `docker-compose.yml` binds the listener to `0.0.0.0` on the shared `edms-network`.
- Network isolation, effective reachability, TLS, credentials and deployment behaviour: UNVERIFIED-ENV.

## 5. Future scope (proposed only)
RM-D4 Platform Operations screen (MON-D8) and open decisions PO-1..PO-6. No UI, platform identity or monitoring data
path is approved or in scope.

## 6. Exclusions
Ledger / C-7 (expected Spec 012); UI implementation; Prometheus or Grafana services; any test run, build, Docker,
database, migration, runtime check, Git write, commit, release or deployment without separate authorization;
Spec 011 records (linked, never edited).

## 7. Related records
- `docs/requirements/SRS.md` FR-OPS-01, NFR-OBS-01 and the other documents in roadmap F13: reconciliation deferred
  until PO-3.
- `docs/development/setup-guide.md` Step 4: correction deferred until PO-3 and a separate authorization.
- E2E-D11: `specs/011-shipment-document-auto-generation/decisions.md` section 28 (unchanged).

## 8. Acceptance criteria and release gates
OPEN until PO-3 and PO-6 are decided. Gates before release readiness can be considered: PO-3 decided and implemented;
a fresh, separately authorized run recorded under a source-file hash manifest (MON-D7); deployment-level verification
by a named operator (PO-3f); separate commit authorization. No acceptance is claimed.
