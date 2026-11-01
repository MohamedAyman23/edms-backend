# Almanara EDMS — Project roadmap and continuity register

Written for: the owner, and every new Claude Code session or ChatGPT conversation that resumes work on this project.
Last updated: 2026-10-25 · HEAD at update: `66a923bda2e6613a277e7f43ae50d33ae385648d` (`main`; section 14)

**This document grants no permission.** It records state and sequence only. Every implementation, test run against
shared infrastructure, database access, migration, staging, commit, push, branch or deployment still needs the owner's
explicit authorization for that exact operation, given in the conversation and recorded in the owning spec's decision
record. A row marked "next" is a recommendation, not an approval.

Spec 011 (`specs/011-shipment-document-auto-generation/`) is the current active workstream and remains authoritative for
its own scope, decisions, evidence and gates. This register links to it and never restates or overrides it. Later
workstreams (Ledger, monitoring, notifications) get their own specs (012 onward); this register points to each.

This roadmap is a continuity index and planning register. It does not replace the evidence and decision records of the
owning spec: where they differ, the owning record is authoritative and the difference is handled by section 10.

## 1. How to read this

Evidence labels:

| Label | Meaning |
|---|---|
| VERIFIED (date) | checked in the named session with a stated read-only command |
| RECORDED (ID) | stated by an evidence row or a commit; not re-run when this file was updated |
| INFERENCE | reasoned from records; not checked directly |
| UNVERIFIED-ENV | depends on infrastructure, credentials or third parties not available locally |
| OWNER | an owner statement or decision given in conversation |

Status values: NOT STARTED, IN PROGRESS, AWAITING OWNER, BLOCKED (by the named row or decision), DONE (evidence
named), DEFERRED (owner decision named).

## 2. Current position

| Item | Value |
|---|---|
| Go-live status (2026-11-01) | v1 production hardening done locally: every assessment issue is closed or handed to owner, legal or operations in [go-live-closure.md](go-live-closure.md). Next: the deploy steps in `docs/deployment/production-runbook.md` (VM, TLS, restore drill, UAT, RC on an eligible JDK). Not pushed |
| Phase | 0 — Baseline, reconciliation and continuity; baseline committed and on GitHub `main` (sections 13 and 14) |
| Active task | 2026-10-30: Spec 015 and the test harness committed on top of `d472d05` and published to GitHub `main` (section 14.6); Spec 015 D15-17 OPEN for the committed tree (no eligible Java 21 runtime); 32 never-commit paths plus the 2026-10-30 local-only paths (14.6) untracked |
| Next recommended action | Rerun the agreed Spec 015 suite on an eligible Java 21 build once one is available (D15-17, 14.6); C-0 closure records (0.2); an authorized operator's runtime check of the dev security changes before the shared environment uses them (section 14.2). Each needs separate explicit owner approval |
| Authorized? | 2026-10-30: the owner authorized completing, verifying, committing and pushing the current baseline to GitHub `main` under stated gates (section 14.6). No release, tag, deployment, persistent-database access, Java/Docker change or reapplication of parked work is authorized |
| Awaiting owner | D2 line-ending handling (also for the parked archives' checksums, F16); C-0 closure records (0.2, F15); production credentials and Compose invocation (BR-010); handling of the 32 never-commit paths; Phase 4 (stays BLOCKED); the gates above; an eligible Java 21 build for D15-17 (14.6); a LICENSE (none exists; 14.6); the disposition of the 2026-10-30 local-only paths (14.6) |
| Current workstream | Baseline closure completed (section 14). Ledger (Spec 012), Monitoring (Spec 013) and Notification Center (Spec 014) are deferred by the owner (2026-10-25): plans kept, nothing active (the Monitoring implementation is parked, section 14.3) |

## 3. Phase register

The phases are the owner's six-phase plan (Phase 0 audit; Phases 1-6). Phase details are in section 4.

Ordering rules:
- Explicit dependencies ("BLOCKED by" in this table and the arrows of section 5) are mandatory.
- The order of independent milestones (for example 0.2, 0.3, 1.1, 2.1, 3.1) is a recommendation, not a mandatory
  sequence and not an authorization. The owner chooses which independent milestone is pursued next.
- Owner sequencing (2026-10-22, Spec 013 `decisions.md`): Ledger (1.x), then Notification Center (3.x), then the
  design-only SaaS milestone 6.0, then the return to Monitoring (2.2), then Core closure (4), the Almanara baseline
  and deployment (5), and SaaS implementation and deployment (6). The only "BLOCKED by" it adds is 2.2 on 6.0; it
  changes no Phase 4 or Phase 5 criterion or gate.
- A read-only milestone authorizes nothing beyond reading. In particular the Ledger assessment 1.1 does not authorize
  implementation, decision-record edits, database access, migration, reset or deployment.
- C-0 closure (0.2) and stale-record reconciliation (0.3) are separate tasks, each with its own required approvals.

| ID | Milestone | Status | Completion criteria | Evidence | Authority / gate |
|---|---|---|---|---|---|
| 0.1 | Read-only Phase 0 audit | DONE | inventory, count reconciliation, protected/parked/never-commit manifest, Core status, plan reported | VERIFIED 2026-10-21 (session report; key facts in section 8) | owner reviewed |
| 0.2 | C-0 strengthened shutdown test closed | IN PROGRESS: test file committed alone as `8449d19` (VERIFIED, `git log`) and on GitHub `main` (VERIFIED 2026-10-25, `git ls-remote`); Spec 011 evidence row and `execution-plan.md` §24.9 closure not recorded (F15) | evidence row appended in Spec 011; test file committed alone; `execution-plan.md` §24.9 residual marked closed | RECORDED: existing local surefire report (5 run, 0 failures/errors/skipped, written 2026-10-21 22:47:40, after the source edit at 22:46:09), read during Phase 0; not re-run and not new evidence; no evidence row yet | two distinct explicit owner authorizations: one for the evidence row, one for the commit |
| 0.3 | Stale records reconciled | NOT STARTED | each follow-up F1-F9 (section 8.3) corrected append-only or explicitly left by the owner | — | owner approval per record |
| 0.4 | This roadmap created and reviewed | AWAITING OWNER (review of corrections) | file reviewed; pointers in `CLAUDE.md` and `docs/DOCUMENTATION-INDEX.md`; review corrections applied | created 2026-10-21 (`git diff --check`, `git status` checked); owner review in conversation 2026-10-21; corrections applied to this file only. Not committed | owner approvals of 2026-10-21: three documentation changes; then roadmap-file corrections only |
| 1.1 | Ledger impact assessment (read-only) | NOT STARTED | answers the eight questions of section 4.1.2 | — | read-only; no code, record or database change |
| 1.2 | Ledger decision gate | BLOCKED by 1.1 | owner decisions on reopening DEC-01, DEC-04, DEC-06, retention, Flyway target; recorded append-only | — | owner |
| 1.3 | Ledger implementation (new spec, expected 012) | BLOCKED by 1.2 | focused and regression tests green; diff reviewed; no database touched | — | owner approval of the exact scope |
| 1.4 | V33 (or successor) applied to DEV | BLOCKED by 1.3 | verified backup; apply log; OPDB-1 rerun | — | separate authorization naming the database and operation |
| 2.1 | Monitoring gap assessment | DONE (reported in conversation, 2026-10-22) | dependency, version source, exposure, security and metric gaps listed | Assessment reported in the conversation on 2026-10-22; no separately written or independently verified report exists (roadmap F12); key facts in Spec 013 `spec.md` section 2. Historical, superseded by the 2026-10-22 working-tree configuration (see 4.2): RECORDED: Actuator and `micrometer-registry-prometheus` (C-13 `ce57a6f`); `/actuator/prometheus` requires `SYSTEM_METRICS_READ` (EV-R20-16) | read-only |
| 2.2 | Monitoring completion | DEFERRED (Spec 011 §31 BC-D7, section 13); implementation PARKED 2026-10-25 under `specs/013-monitoring-platform-operations/parked-impl/` (archive committed in `66a923b`; not compiled, not active, not approved for reapplication; its patch does not apply to `1f76839`; section 14.3); resumes only after 6.0 (BLOCKED by 6.0); not release-ready | smallest config/code change; endpoint-security tests; operations doc | Reported implementation inventory: Spec 013 `spec.md` section 3; MON-D5/MON-D6 gaps, PO-3 open; historical test reports: Spec 013 `evidence.md` section 2; fresh run pending separate authorization (roadmap F11); MON-H0 PENDING-CONFIRMATION | owner scope approval; no new dependency without approval; owner decision PO-3; separate authorization of the fresh run; separate commit authorization |
| 3.1 | Notification architecture proposal | NOT STARTED | reuse analysis of `email/` and `common/outbox`; channel/provider abstraction; status model; preferences | VERIFIED 2026-10-21 (Phase 0, case-insensitive search for "notification" under `src/main/java`: no file): no notification module | read-only |
| 3.2 | Notification implementation (in-app, email) | BLOCKED by 3.1 | tests per section 4.3 item 9; existing email delivery unchanged | — | owner scope approval |
| 3.3 | SMS and WhatsApp providers | BLOCKED by 3.1 and provider decision | provider, account, consent, templates and cost confirmed; authorized live test | UNVERIFIED-ENV | owner, per provider |
| 4 | Evidence-based Core closure | BLOCKED by 0.2, 1.x, 2.x, 3.x | checklist of section 4.4, every item classified | — | owner review |
| 5.1 | `almanara-edms` branch prepared | BLOCKED by 4 | proposed contents and exact commands reviewed | — | owner |
| 5.2 | Branch created and pushed | BLOCKED by 5.1 | commit IDs and remote state recorded | — | separate branch and push authorization |
| 5.3 | Almanara server deployment | BLOCKED by 5.2 and infrastructure | `release-readiness.md` section 4 rows evidenced; smoke tests; rollback plan; deployed version recorded | UNVERIFIED-ENV (no target exists: decisions 30 ENV-D1) | separate deployment authorization |
| 6.0 | SaaS requirements/discovery and architecture design (design only; before the return to Monitoring 2.2) | NOT STARTED | owner-supplied requirements recorded; architecture design proposed and reviewed; every decision that needs product requirements not yet supplied recorded as unresolved | — | owner; design and documentation only: no SaaS implementation, tenant provisioning, speculative tenancy decision, Phase 6 completion or SaaS deployment |
| 6 | SaaS implementation and deployment (separate branch; after 5.3, based on 6.0) | DEFERRED | owner supplies requirements | BR-031 deferred | owner |

## 4. Phase details

### 4.0 Phase 0 — Baseline, reconciliation and continuity

Objective: establish the exact repository state, reconcile remaining files, close C-0, keep records consistent, and
keep this register current. Read-only except where a milestone is separately authorized.

#### 4.0.1 Spec 011 workstream (current, authoritative in its own records)

| Item | State | Source |
|---|---|---|
| Commit groups C-A, C-0..C-13 | committed: C-A `5f54fab`; C-0 `83f24d6` .. C-12 `9ffca42`; C-13 `ce57a6f`; SECURITY-HANDOFF §7a `a135ff9` | RECORDED EV-R21-8, EV-R21-10 |
| C-B (BR-015 policy notes) | committed `eefc550` | VERIFIED 2026-10-21 (`git show eefc550`: BR-015 row and the SECURITY-HANDOFF note only) |
| G-RELEASE, PC-DRY | PASS | RECORDED EV-R21-4, EV-R21-5 |
| PC-VERIFY | PASS at `a135ff9`: 279 classes, 2,678 tests, 0 failures/errors/skips, Flyway max 32, 0 V33 rows | RECORDED EV-R21-11 |
| Push of `main` to `eefc550` | done; previously authorized by the owner | OWNER (RM-D3). VERIFIED once, during the Phase 0 audit on 2026-10-21 (time of day not recorded): `git ls-remote origin refs/heads/main` returned `eefc5502…`. This shows the remote tip at that check only; it grants no permission for future pushes, releases or deployment. Not yet recorded in Spec 011 records (F1) |
| Deployment | not authorized; no production, staging or UAT environment exists | OWNER decisions 30 ENV-D1; `release-readiness.md` 4.1; readiness of any future target is UNVERIFIED-ENV |
| Open owner items | E2E-D11 (scraper token handling), E2E-D14 (recorded residuals); E2E-D11 follow-up: Spec 013 PO-3 (Spec 011 record unchanged) | `decisions.md` section 28 |
| Residual | C-0 shutdown-test evidence gap (closed by 0.2 once authorized) | `execution-plan.md` §24.9 |
| Push of `main` to `1f76839` | performed 2026-10-25 under owner authorization given in the conversation; fast-forward `8add10d..1f76839` | OWNER (conversation, 2026-10-25); push event REPORTED (push output in the 2026-10-25 session); remote presence VERIFIED 2026-10-25: `git ls-remote origin refs/heads/main` returned `1f76839a…` (remote tip at that check only). Not recorded in Spec 011 records (F1, F15) |

#### 4.0.2 C-0 closure (milestone 0.2)

The working-tree change to `OutboxFastPathAsyncTest.java` (+34/−6, test only) captures the worker thread that reached
the broker call, asserts it ends after `shutdownFastPath()` and asserts the WARN line "Interrupted while waiting for the
broker confirmation". Existing local output: 5 run, 0 failures (RECORDED: surefire report written 2026-10-21 22:47:40,
read during Phase 0; not re-run, and neither the Phase 0 audit nor the roadmap work produced new test evidence).
Pending, as two distinct operations each needing its own explicit owner authorization: (1) an evidence row in Spec 011
`evidence.md`; (2) a separate `test(outbox)` commit of that one file. Neither is performed by roadmap work. Do not redo
the test work.
Update 2026-10-25: operation (2) is done as `8449d19` (section 14.4); operation (1) is still pending (F15).

### 4.1 Phase 1 — Ledger / C-7 re-entry

#### 4.1.1 Scope and history

- The Ledger is the **C-7 bulk-generation request ledger** (durable per-request identity and outcomes), not a
  financial ledger (OWNER, RM-D1).
- Parked artifacts (C-7, 15 paths, section 7.2; committed under `specs/012-bulk-generation-ledger/parked-c7/` in
  `c130e27` with `SHA256SUMS.txt`, VERIFIED 2026-10-25 `git show --name-status`): V33, `BulkGenerationLedger`, `BulkAcceptanceService`,
  `BulkItemProtocol` and their tests. No committed code references them (VERIFIED 2026-10-21, `git grep`).
- History to reconcile explicitly and never overwrite: DEC-01 (best-effort duplicate prevention for v1, no durable
  ledger), DEC-10 (V33 and the ledger parked), DEV-D3 and DEV-D3a (V33 not applied, `spring.flyway.target=32`
  unchanged), Spec 011 tasks L-00 (re-plan from the archived Amendment A/B, with DEC-04 and DEC-06 answered) and O-02
  (retire the ledger). Any new decision is appended.
- V33 creates `bulk_generation_requests`, `bulk_generation_items`, `bulk_generation_events`, guard functions and
  triggers that refuse DELETE and TRUNCATE (VERIFIED 2026-10-21, read of the file).

#### 4.1.2 Impact assessment questions (milestone 1.1, read-only)

1. What is implemented and what is missing (schema, entities, services, persistence, APIs, authorization,
   idempotency/concurrency, failure handling, tests).
2. Effect on `spring.flyway.target=32`; whether a target change is required.
3. Which schema objects V33 introduces and how it relates to V29-V32.
4. Whether existing database histories are compatible with the migration path.
5. Whether a database reset or rebuild is technically necessary, and the alternatives. Do not infer a reset from V33
   being unapplied.
6. Deployment, rollback, compatibility and data-integrity implications.
7. Which files must change and which parked files stay untouched.
8. Which design decisions still need the owner.

#### 4.1.3 Constraints

- RECORDED: no V33 row in DEV at its last recorded check (EV-R21-3) or in the disposable IT database of the PC-VERIFY
  run (EV-R21-11); no other database exists (OWNER, decisions 30 ENV-D1). Not re-checked by Phase 0. INFERENCE: V33
  could still be revised before its first application; 1.1 must confirm against the migration constraints before
  relying on it.
- V33 forbids DELETE and TRUNCATE at the database level; retention (DEC-06) and any dev reset (DB-1) must be decided
  before it is applied anywhere.
- Decision gate 1.2 is mandatory. Revisiting the Ledger grants no database access, migration, data deletion or
  deployment. No source or decision-record change before the owner authorizes the scope.

### 4.2 Phase 2 — Health and performance monitoring

Objective: verify and complete the existing integration; do not add a duplicate stack.

- Present (VERIFIED 2026-10-21 by reading `pom.xml`, `application.properties` and `SecurityConfig.java`):
  `spring-boot-starter-actuator`; `micrometer-registry-prometheus` with no explicit version (RECORDED: added by C-13
  under E2E-D11; INFERENCE: version managed by the Spring Boot 4.1.1 BOM; effective version not checked);
  `management.endpoints.web.exposure.include=health,info,prometheus`; `/actuator/health` permitted to all;
  `/actuator/prometheus` and `/actuator/info` require `SYSTEM_METRICS_READ`. Runtime behavior: RECORDED EV-R20-16 only.
- State 2026-10-22 (configuration VERIFIED by reading the uncommitted working tree; no runtime claim): actuator is served on a separate management port (`management.server.port=8081`; default `management.server.address=127.0.0.1`; the base compose file sets `MANAGEMENT_SERVER_ADDRESS: 0.0.0.0` inside the container and publishes no 8081). `SecurityConfig.managementFilterChain` permits `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness`, `/actuator/prometheus` and `/actuator/info` anonymously on 8081 and denies every other path; on 8080 the rules above are unchanged but actuator is not served there. This arrangement does not satisfy MON-D5 (authenticated AND network-restricted), and `/actuator/info` exposure is unresolved against MON-D6 (PO-3e). Network isolation, effective reachability, TLS, credentials, and deployment behavior remain UNVERIFIED-ENV.
- To assess (2.1): effective version and its source; what is enabled versus exposed; gaps in health/readiness, API
  latency and error rates, JVM/resources, connection pool and database metrics, background jobs, outbox and delivery
  workers; health-detail exposure; protection of credentials, configuration and operational detail.
- To complete (2.2): smallest compatible configuration or code change; focused tests and configuration checks;
  documentation of collection, exposure and viewing in the intended deployment.
- Open: E2E-D11 (scraper uses a JWT, or a network-restricted management port). Any new dependency needs the owner's
  approval after the exact gap is shown.
- Owner decision 2026-10-22 (Spec 013 MON-D2, MON-D5): a separate, network-restricted management path is preferred
  over a scraper holding an EDMS JWT, and the path must be both authenticated and network-restricted; a separate port
  alone is insufficient. The mechanism is open (PO-3, PO-3a..PO-3g).
- State 2026-10-25 (VERIFIED 2026-10-25 by `git show HEAD:` of `SecurityConfig.java` and `application.properties`):
  the 2026-10-22 implementation described above is no longer in the active source. It is parked (section 14.3),
  and HEAD has the earlier model: `/actuator/health` public on 8080, `/actuator/prometheus` and `/actuator/info`
  require `SYSTEM_METRICS_READ`, no management port. The 2026-10-22 bullet above describes the parked
  implementation, not HEAD.

#### 4.2.1 Proposed: Platform Operations monitoring screen (RM-D4)

**Status: PROPOSED direction (OWNER, 2026-10-22).** Not approved for implementation and not a production or release
approval. Nothing in this subsection exists in the code base. Recording it authorizes no source, configuration,
Compose, schema, migration or deployment change.

Proposed direction (OWNER, 2026-10-22):
1. The human-facing monitoring interface is a dedicated **Platform Operations** screen inside EDMS.
2. The first version is read-only and shows only approved, low-cardinality operational indicators (for example
   application and dependency health, pending outbox work, processing latency, email-delivery outcomes, DLQ counts),
   and only where the existing instrumentation supports them.
3. Platform-wide access uses a dedicated platform identity and authorization model, separate from the company-level
   `ADMINISTRATOR` role and the `SYSTEM_METRICS_READ` permission. No such identity, role or permission exists; a
   `PLATFORM_SUPER_ADMIN` role is not assumed.
4. The browser never calls management port 8081. That endpoint stays private and protected; the trusted server-side
   path from the monitoring data source to the screen must be designed and secured explicitly.
5. The screen shows no tenant-sensitive information, document contents, credentials, tokens or sensitive exception
   details.
6. Grafana may remain an optional internal operations tool if justified; it is not the proposed primary UI for
   platform administrators.

Repository facts relevant to it (VERIFIED 2026-10-22 by reading the working tree; the monitoring changes are
uncommitted and have no evidence record, see F10 and F11):
- Seeded roles (V3): ADMINISTRATOR (holds every permission), SALES, DOCUMENTATION, LOGISTICS, FINANCE, MANAGEMENT. No
  platform role or permission and no tenant model exist; tenancy appears only in code comments (BR-031 deferred;
  constitution: no speculative tenancy).
- `SYSTEM_METRICS_READ` (V23) is held by ADMINISTRATOR and can be granted through role administration (HR cannot
  onboard it: `RoleService.NEVER_ONBOARDABLE_PERMISSIONS`). It is a company-level permission.
- Working tree (uncommitted): actuator is served on a separate management port (`management.server.port=8081`,
  `management.server.address=127.0.0.1`; the base compose file sets `MANAGEMENT_SERVER_ADDRESS: 0.0.0.0` and publishes
  no 8081). `SecurityConfig.managementFilterChain` currently permits `/actuator/health`, `/actuator/health/liveness`,
  `/actuator/health/readiness`, `/actuator/prometheus` and `/actuator/info` **anonymously** on 8081 and denies every
  other path. Custom metrics: `edms_outbox_pending`, `edms_outbox_pending_oldest_age_seconds`,
  `edms_outbox_publish_total`, `edms_document_generation_seconds`, `edms_email_delivery_total`,
  `edms_document_dlq_received_total` (`docs/operations/admin-operations-guide.md` section 6.4).
- Two read-only security reviews in conversation on 2026-10-22 found the anonymous 8081 model unsuitable for this
  target and recommended authenticated scraping; no decision on them is recorded (PO-3).
- No Prometheus or Grafana configuration or service and no Platform Operations endpoint or screen exist in this
  repository.
- Not verified: runtime network isolation, TLS, credentials and end-to-end behaviour (UNVERIFIED-ENV; no deployment
  target exists).
- Note 2026-10-25: the working-tree facts in this list now describe the parked implementation (section 14.3), not
  HEAD.

Open decisions (OWNER; none is decided by recording RM-D4):

| ID | Open decision |
|---|---|
| PO-1 | Platform identity: authentication, MFA, session controls and authorization enforcement, and how platform identity is kept apart from company/tenant role administration. Depends on the tenancy and platform-authorization design (Phase 6, BR-031); whether any platform identity is built before Phase 6 is part of this decision |
| PO-2 | Monitoring data source and path: whether Prometheus is used, where it runs, and how EDMS consumes monitoring data server-side |
| PO-3 | Final security of management port 8081: authentication, TLS, network isolation and operational verification (confirms or replaces the current anonymous working-tree model; relates to E2E-D11) |
| PO-4 | Exact dashboard indicators, data retention, audit events and any future administrative actions |
| PO-5 | Integration with existing EDMS navigation and tenancy boundaries |
| PO-6 | Required tests, acceptance criteria and release gates |

Placement (updated 2026-10-22): Spec 013, assigned by the owner (MON-D1); Spec 012 remains the expected Ledger spec.
No milestone row is added until the owner schedules the screen. PO-1..PO-6 and their sub-identifiers are maintained
in Spec 013 `decisions.md`; the direction text and table above remain the original proposal record. Its data path depends on PO-3 (and milestone 2.2);
its access model depends on PO-1.

### 4.3 Phase 3 — Notification Center

Objective: a reusable notification subsystem with selectable channels: in-app/system, email, SMS, WhatsApp.

Before proposing: inspect the existing email, outbox, persistence and delivery-worker infrastructure (`email/`,
`common/outbox`, RabbitMQ fast path); reuse it; no duplicate worker or outbox. A concise architecture and change-set
proposal (3.1) needs the owner's approval before implementation.

Requirements:
1. Separate notification intent and domain logic from channel-specific providers.
2. A consistent channel/provider abstraction and a clear delivery status model.
3. Channel selection through documented configuration and/or a user-preference model that fits the architecture.
4. Respect recipient preferences, authorization and channel availability.
5. Credentials only in deployment secrets or environment configuration.
6. Providers replaceable and testable without live delivery in unit tests.
7. Idempotency, duplicate sends, timeouts, retry limits, rate limiting, failure recovery, auditability, sensitive content.
8. Existing email delivery and outbox/worker behavior unchanged.
9. Tests for channel selection, delivery state, failure handling, retries, authorization and edge cases.
10. SMS and WhatsApp: verify provider/API, account prerequisites, consent, opt-in/template rules and cost before choosing.
11. Real SMS or WhatsApp delivery is not claimed until a provider is configured and an authorized integration test
    proves it.

Related: BR-015 policy decided for document generation; email delivery for deactivated initiators is not decided.

### 4.4 Phase 4 — Evidence-based Core closure

After Phases 1-3 are implemented and reviewed, a checklist covering: Ledger correctness and migration compatibility;
document, workflow and business functionality; Notification Center and existing email delivery; authorization,
access control and data integrity; security and concurrency guarantees; focused and regression suites; build/package;
monitoring configuration and endpoint security; migration and deployment documentation; known bugs, release blockers
and closure decisions (`BUG-REGISTRY.md`). Each item is classified Implemented, Locally verified, Environment-dependent
and unverified, Release-blocking, or Deferred by owner decision. Passing builds or local tests are not production
readiness; existing release gates and infrastructure evidence still apply.

### 4.5 Phase 5 — `almanara-edms` baseline and deployment

Only after the Core closure report is approved:
1. Verify the source commit and complete working-tree state.
2. Review every file proposed for inclusion.
3. Reconcile parked, protected and never-commit paths (section 7); none included without a disposition change and
   authorization.
4. Exclude credentials, private data, local configuration, generated output and temporary or unrelated files.
5. Create a branch named exactly `almanara-edms` from the approved baseline.
6. Verify ancestry, intended diff, build/test evidence and working-tree status.
7. Present branch contents and exact Git commands for review.
8. Create and push only after explicit authorization.
9. Record commit IDs, remote branch state and verification results.

`main` history stays intact: no force-push, reset, rebase or unrelated merge.

Deployment, after publication and explicit deployment approval: environment configuration and secrets; database and
migration compatibility (OPDB-1 on any new database before the first v1 start); sequencing; health checks; smoke
tests and post-deployment verification; rollback plan; evidence of the deployed version. External prerequisites:
`release-readiness.md` section 4 and 4.1, all UNVERIFIED-ENV until evidenced on the real target.

### 4.6 Phase 6 — SaaS (later, separate branch)

Not part of Core closure. Two milestones (owner decision 2026-10-22, Spec 013 `decisions.md`):

- **6.0 Requirements/discovery and architecture design (design only), before Monitoring implementation resumes
  (2.2).** The owner defines requirements; to be defined with the owner: tenant lifecycle and administration;
  isolation and authorization model; tenant-aware data access, storage, jobs, caching and observability; usage,
  audit, error and resource dashboards; load, stress, endurance and concurrency testing; security and cross-tenant
  tests; capacity limits, quotas, rate limiting, alerting and incident diagnostics. Platform-wide versus
  tenant-specific visibility is designed explicitly. Nothing is invented before the owner's requirements
  (constitution: no speculative tenancy; BR-031): any architecture decision that needs product requirements not yet
  supplied is recorded as unresolved until the owner supplies them. 6.0 authorizes no SaaS implementation, tenant
  provisioning, speculative tenancy decision, Phase 6 completion or SaaS deployment, and changes no Phase 4 or
  Phase 5 criterion.
- **6 Implementation and deployment.** After the Almanara baseline is reviewed, published and deployed, propose a
  separate SaaS branch and implementation plan based on the 6.0 design; implementation and deployment each need
  separate authorization.

## 5. Dependency map

```
0.2 C-0 closure (independent, small) ───────────────────────────┐
0.3 stale records (independent)  ───────────────────────────────┤
1.1 Ledger assessment (read-only)                               │
   → 1.2 gate: reopen DEC-01 (BE→DR) + DEC-04 + DEC-06 + target │
   → L-00 re-plan → 1.3 implement → 1.4 (separate auth) V33 DEV ├→ 4 closure → 5.1/5.2 `almanara-edms` → 5.3 deploy → 6
6.0 SaaS design (design only) → 2.2 monitoring (E2E-D11)        │
3.1 → 3.2/3.3 notifications (provider decision before 3.3)      │
   may use only metrics already in the committed codebase       │
   (not uncommitted 2.2 work); no dependency on 2.2 ────────────┘
6.0 SaaS design ────────────────────────────────────────────────────────────────────────────────────────────────────→ 6
```

2.1 is done (reported). 6.0 has no arrow into 4 or 5; 6 still follows 5.3. Owner sequencing (section 3): 1.x, then
3.x, then 6.0, then 2.2.

## 6. Owner decisions

Roadmap-level decisions (this register):

| ID | Decision | State | Source |
|---|---|---|---|
| RM-D1 | The Ledger is the C-7 bulk-generation request ledger, not a financial ledger. Its design and migration decisions (section 4.1) remain open | DECIDED (meaning only) | OWNER, 2026-10-21 |
| RM-D2 | C-0 evidence row and commit of the strengthened test (two distinct operations) | OPEN — each pending its own explicit authorization; neither approved | — |
| RM-D3 | Push of `main` at `eefc550` was previously authorized and verified; no reconfirmation needed. Covers that push only; no future push, release or deployment | RECORDED | OWNER, 2026-10-21; VERIFIED once by `git ls-remote` during the Phase 0 audit, 2026-10-21. Documentation reconciliation: F1 |
| RM-D4 | Platform Operations monitoring screen: proposed direction recorded in section 4.2.1. Not approved for implementation; open decisions PO-1..PO-6; follow-up and open decisions owned by Spec 013 | PROPOSED | OWNER, 2026-10-22 |

Open decisions owned by other records (links, not copies): E2E-D11 and E2E-D14 (`specs/011-…/decisions.md` §28; E2E-D11 follow-up: Spec 013 `decisions.md` PO-3);
DEC-01, DEC-04, DEC-06 if the Ledger is reopened (`decisions.md` §2, §4); DEC-07 / O-01 (deferred); DEC-05 / O-03
(grants); BR-013, BR-038 and the UNVERIFIED rows of `BUG-REGISTRY.md`.

## 7. Repository constraints

Rules: `CLAUDE.md` (git safety, workflow) and `.specify/memory/constitution.md` apply. No path below is staged, edited,
deleted, moved or reclassified without an explicit, reviewed disposition change. Exact lists:
`specs/011-shipment-document-auto-generation/commit-plan/commit-groups.md` ("C-7" and "Never committed").

### 7.1 Never-commit (32 untracked paths)

| Paths | Count |
|---|---|
| `.claude/agents/opus-reviewer.md`, `.claude/agents/sonnet-implementer.md`, `.claude/settings.json` | 3 |
| `EDMS-BUG-AUDIT.md` | 1 |
| `specs/004-document-engine-hardening/handoff.md`, `specs/006-email-delivery-hardening/handoff.md` | 2 |
| `specs/009-remote-main-integration/` (all files) | 9 |
| `specs/010-post-merge-integration-hardening/commit-plan/*.patch`, `specs/010-…/session-handoff.md` | 9 |
| `specs/011-shipment-document-auto-generation/archive/2026-10-15-pre-rebuild/` (CP-1a) | 8 |

### 7.2 Parked C-7 (15 paths, untracked until committed under `specs/012-bulk-generation-ledger/parked-c7/` in `c130e27`; original locations below; blob IDs in `D:\AlmanaraEDMS\spec011-evidence\tools\X.blobs`)

- `src/main/resources/db/migration/V33__create_bulk_generation_ledger.sql`
- `src/main/java/com/almanara/edms/document/engine/ledger/BulkGenerationLedger.java`
- `src/main/java/com/almanara/edms/document/engine/service/BulkAcceptanceService.java`
- `src/main/java/com/almanara/edms/document/engine/service/BulkItemProtocol.java`
- `src/test/java/com/almanara/edms/document/engine/ledger/BulkGenerationLedgerPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/ledger/BulkGenerationLedgerSchemaPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkAcceptancePostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkAcceptanceServiceTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkAcceptanceUncertainOutcomeTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkItemProtocolPostgresTest.java`
- `src/test/java/com/almanara/edms/document/engine/service/BulkItemProtocolTest.java`
- `src/test/java/com/almanara/edms/evidence/BulkItemProtocolApplicationPathPostgresTest.java`
- `src/test/java/com/almanara/edms/evidence/BulkItemProtocolGateLockOrderPostgresTest.java`
- `src/test/java/com/almanara/edms/evidence/GateProtocolScratchPostgresTest.java`
- `src/test/java/com/almanara/edms/migration/FlywayTargetAlreadyAtV33ParkedPostgresTest.java`

### 7.3 Other constraints

- `spring.flyway.target=32` only in `application.properties` (release-readiness G-RELEASE criterion 8). Superseded:
  the pin was removed in `a7e9315` (section 13).
- The development database (`almanara_edms_dev`) is touched only under an authorization naming it and the operation.
- `.specify/feature.json` is Spec Kit tool state; not changed without the owner's decision (F8).
- `EDMS-BUG-AUDIT.md` and `.claude/settings.json` are never-commit paths (7.1). VERIFIED 2026-10-25 (read-only
  counts; content not reproduced): `EDMS-BUG-AUDIT.md` names a third-party GitHub account and links to absolute
  paths on the owner's machine; `.claude/settings.json` holds the owner's local permission settings.
  RECOMMENDATION, not an owner decision: do not copy them to shared locations or quote them without an owner
  decision.

### 7.4 Parked Monitoring archive (11 paths, untracked until committed in `66a923b`; section 14.3)

Under `specs/013-monitoring-platform-operations/parked-impl/`: `README.md`, `SHA256SUMS.txt`,
`monitoring-tracked.patch`, and copies of `src/main/java/com/almanara/edms/common/outbox/service/OutboxMetrics.java`
and seven tests (`ComposeManagementPortTest`, `ManagementEndpointSecurityTest`, `OutboxMetricsTest`,
`OutboxPublishMetricsTest`, `DocumentGenerationDlqMetricsTest`, `DocumentGenerationMetricsTest`,
`EmailDeliveryMetricsTest`) under their original `src/` paths. Committed in `66a923b` as preservation material (owner
decision, 2026-10-25). Not compiled (Maven builds only `src/`), not active, and not approved for reapplication.

## 8. Repository state

### 8.1 Snapshot (VERIFIED 2026-10-21, Phase 0 audit, read-only; time of day not recorded)

Commands: `git rev-parse`, `git status --porcelain=v1 -uall`, `git diff --cached --stat`, `git ls-remote origin
refs/heads/main`.

- Branch `main`, HEAD `eefc5502ac32684267390c9a7068b744bc85aa2c`; `origin/main` equal; 0 ahead / 0 behind.
- Remote `origin/main` = `eefc5502…` (ls-remote). The local `upstream/main` ref (`c25c88f`, 2026-08-22) is stale
  because it was never fetched; it is not evidence of remote state.
- Nothing staged. One tracked modification: `src/test/java/com/almanara/edms/common/outbox/service/
  OutboxFastPathAsyncTest.java` (C-0, section 4.0.2).
- 47 untracked paths = 15 C-7 (7.2) + 32 never-commit (7.1).
- Milestone 0.4 then added this file and changed `CLAUDE.md` and `docs/DOCUMENTATION-INDEX.md`; the 48 paths above
  were confirmed unchanged afterwards (SHA-256 comparison). Before the review corrections (2026-10-21) branch, HEAD and
  the 51 status entries were re-checked and matched; nothing staged.

### 8.2 Historical counts (reconciliation)

| Count | Source | Meaning |
|---|---|---|
| 49 tracked modified | `evidence.md` EV-R17-1 .. EV-R19-16, `execution-plan.md` line 828, HEAD `cc32464` | tracked files before any Spec 011 commit (with 154 untracked entries, 245 paths); a different set from today |
| 49 paths | EV-R21-11 (PC-VERIFY at `a135ff9`) | INFERENCE: 15 C-7 + 32 never-commit + 2 C-B files (`BUG-REGISTRY.md`, `SECURITY-HANDOFF.md`) |
| 47 untracked | VERIFIED 2026-10-21 | after `eefc550` committed C-B: 15 C-7 + 32 never-commit |
| 48 paths | VERIFIED 2026-10-21 | 47 untracked + the C-0 test modification (made 22:46, after `eefc550`) |

### 8.3 Known stale records — follow-ups (each needs its own review and authorization; none is fixed here)

| ID | Record | Issue | Suggested handling |
|---|---|---|---|
| F1 | Spec 011 `execution-plan.md` §24.9; `evidence.md` | says "Push / release / deployment: not authorized"; the previously authorized push of `eefc550` (RM-D3) and its ls-remote verification are not recorded | documentation reconciliation only: append a dated record of that push and its verification, only after separately authorized work on those records. Implies no authorization for future pushes, releases or deployment |
| F2 | Spec 011 `release-readiness.md` header | states HEAD `5f54fab` | append a dated status note |
| F3 | Spec 011 `execution-plan.md` §24.9 residual | C-0 shutdown-test gap still listed open | close with milestone 0.2 |
| F4 | Spec 011 `tasks.md` | 3 checked / 27 unchecked, behind the gate records | checkboxes only on owner instruction, or a header pointer to §24.9 |
| F5 | Spec 011 `spec.md` title/status | "IMPLEMENTED, UNCOMMITTED — not released" | status line: committed and pushed; not deployed |
| F6 | `BUG-REGISTRY.md` BR-042 | status predates the commits | registry update |
| F7 | `docs/DOCUMENTATION-INDEX.md` header | describes HEAD `cc32464` plus an uncommitted tree | refresh at Phase 4 |
| F8 | `.specify/feature.json` | points to spec 010 | owner decision (affects `/speckit-*` commands) |
| F9 | Phase 0 audit report | exists only in the conversation | key facts kept here (sections 8.1, 8.2) |
| F10 | This roadmap, section 2, section 3 rows 2.1/2.2 and the E2E-D11 references (found 2026-10-22) | predate the 2026-10-22 monitoring work: assessment 2.1, the uncommitted implementation, owner instructions given in conversation, and two read-only security reviews; row 2.1 still says `/actuator/prometheus` requires `SYSTEM_METRICS_READ`, while the working tree serves it anonymously on 8081 | owner review, then update the rows from recorded evidence — HANDLED 2026-10-22: edits applied to sections 2, 3, 4.0.1, 4.2, 4.2.1 and 6 and checked — REOPENED 2026-10-22: the 2.2 gate had dropped "owner scope approval; no new dependency without approval" (restored), and the recorded sequencing conflicted with sections 3-5 (roadmap F14) — HANDLED again 2026-10-22: 2.2 gate restored and F14 reconciled in sections 2, 3, 4.6 and 5 and Spec 013 `decisions.md` and `spec.md`; checked |
| F11 | Performance-tracking implementation (working tree, found 2026-10-22) | its changes and test runs exist only in the conversation and the uncommitted tree; no spec and no evidence record | record evidence in an owning spec once one is assigned — owning spec assigned (Spec 013); REPORTED runs listed in its `evidence.md` section 2; closes only when a fresh, separately authorized run under a source-file hash manifest is recorded there (MON-D7) — 2026-10-25: implementation parked (section 14.3); stays open |
| F12 (roadmap) | Milestone 2.1 assessment (2026-10-22) | reported only in the conversation; no separately written or independently verified assessment report exists | key facts kept in Spec 013 `spec.md` section 2 |
| F13 (roadmap) | System documents describing the previous actuator access model (not yet corrected) | `docs/requirements/SRS.md` FR-OPS-01, NFR-OBS-01 (8080 access with `SYSTEM_METRICS_READ`); `SECURITY-HANDOFF.md` lines 80–81 (`SYSTEM_METRICS_READ` gate; "no separate management port"); `docs/traceability/feature-inventory.md` FEAT-09 and `docs/traceability/traceability-matrices.md` FR-OPS-01 (old endpoint mapping); `docs/security/roles-and-permissions.md` (`SYSTEM_METRICS_READ` described as actuator access; the V23 seed history is not rewritten); `docs/development/setup-guide.md` Step 4 (`curl http://localhost:8080/actuator/health`, reported to return 404 in the working tree) | reconcile after PO-3 is decided; setup guide only under a separate authorization — 2026-10-25: INFERENCE (the listed documents were not re-read): while Monitoring is parked, HEAD again uses the model these documents describe (section 4.2); reconcile only if Monitoring is reapplied |
| F14 (roadmap) | Owner project sequencing of 2026-10-22 (Spec 013 `decisions.md`) versus sections 3 (rows 4 and 6), 4.4, 4.6 and 5 (found 2026-10-22) | as first recorded, the sequence placed SaaS work before the return to Monitoring, while row 4 makes Core closure depend on 2.x and section 4.6 and row 6 placed all SaaS work after the Almanara deployment; together a cycle | owner decision 2026-10-22 (Option C): a separate design-only milestone 6.0 (SaaS requirements/discovery and architecture design; no SaaS implementation, tenant provisioning, speculative tenancy decision, Phase 6 completion or deployment) precedes the return to Monitoring (2.2); SaaS implementation and deployment (6) stay after 5.3; Phase 4 blockers and Phase 5 criteria unchanged; Monitoring stays a Core closure requirement. Reconcile sections 2, 3, 4.6 and 5 and Spec 013 `decisions.md` and `spec.md` — HANDLED 2026-10-22: reconciled as described and checked (no cycle in section 3 and section 5 dependencies) |
| F15 (roadmap) | Spec 011 `decisions.md` §31 BC-D7 and section 13 of this file (found 2026-10-25) | record C-0 (0.2) as deferred and excluded; the owner authorized the C-0 commit in the conversation on 2026-10-25 (`8449d19`, on GitHub `main`). The Spec 011 evidence row and `execution-plan.md` §24.9 closure (F3) are still missing | owner decision, then an append-only record in Spec 011 (separate authorization); this file is not authoritative for it |
| F16 (roadmap) | `SHA256SUMS.txt` of the parked archives (`parked-c7/`, `parked-impl/`) (found 2026-10-25) | checksums are of working-tree bytes; with `core.autocrlf=true` a fresh checkout can change line endings and fail them (the `parked-c7` working tree mixes CRLF and LF; `parked-impl` is LF). Git blob IDs (in `parked-impl/README.md`) do not depend on line endings | owner decision on D2 line-ending handling (for example a `.gitattributes` rule for the archives) |
| F17 (roadmap) | Generated requirement documents `docs/requirements/api-catalogue.md`, `data-model.md` and `validation-rules.md`, and their index counts (found 2026-10-27; Spec 015 D15-19) | known-stale for Spec 015: V34 `numbering_configurations.number_format`, its CHECK and `uk_numbering_dashed_code`; the `numberFormat` and `numberingFormat` DTO fields; handler line references. The generator is not identified in the repository records (UNKNOWN); the files name only their method | identify the generator, then regenerate the three files from the committed Spec 015 tree; never hand-edit them. Recorded 2026-10-29 as the D15-19 closure condition of Spec 015 (separate review and authorization) |

### 8.4 Snapshot (VERIFIED 2026-10-25, read-only; time of day not recorded)

Commands: `git rev-parse`, `git rev-list --left-right --count`, `git status --porcelain=v1 -uall`, `git diff
--cached`, `git ls-remote origin refs/heads/main`, `sha256sum -c`.

- Branch `main`, HEAD `1f76839a7eeaad1d4fb0fa8ce6f32fc23feb4cc2`; local `origin/main` equal; 0 ahead / 0 behind;
  remote `refs/heads/main` = `1f76839a…` (ls-remote).
- Nothing staged; no tracked modification.
- 43 untracked paths = 32 never-commit (7.1) + 11 Monitoring archive (7.4); SHA-256 of all 43 unchanged against the
  manifest taken before the three 2026-10-25 commits. `parked-impl/SHA256SUMS.txt` (10 files) and the Spec 011
  archive `SHA256SUMS.txt` (7 files) verify.
- Backup (not off-machine): the 43 paths copied with relative paths to
  `D:\AlmanaraEDMS\untracked-backup-2026-10-25-1f76839\` (outside the repository) with `MANIFEST.sha256`;
  43/43 verified.

### 8.5 Snapshot after `66a923b` (VERIFIED 2026-10-25, read-only; time of day not recorded)

Commands: `git rev-parse`, `git rev-list --left-right --count`, `git status --porcelain=v1 -uall`, `git ls-remote
origin refs/heads/main`, `sha256sum -c`.

- Branch `main`, HEAD `66a923bda2e6613a277e7f43ae50d33ae385648d`; local `origin/main` equal; 0 ahead / 0 behind;
  remote `refs/heads/main` = `66a923bd…` (ls-remote).
- Nothing staged; no tracked modification before this documentation update.
- 32 untracked paths = the never-commit set (7.1), SHA-256 unchanged against the 8.4 manifest. The 11 Monitoring
  archive paths (7.4) are tracked since `66a923b`; `parked-impl/SHA256SUMS.txt` verifies 10/10 in this working tree.
- The 8.4 backup still holds all 43 paths, including the 11 now committed.

## 9. Authoritative records (links only)

| Topic | Record |
|---|---|
| Invariants and working rules | `.specify/memory/constitution.md`, `CLAUDE.md` |
| Spec 011 scope, decisions, evidence, gates | `specs/011-shipment-document-auto-generation/` `spec.md`, `decisions.md` (DEC-01/04/06/10, DEV-D3/D3a, ENV-D1-D4, E2E-D11/D14, CP-1a), `evidence.md` (EV-R21-4, -5, -8, -10, -11), `execution-plan.md` §24.9, `release-readiness.md` §2, §4 |
| Commit groups, C-7 and never-commit lists | `specs/011-…/commit-plan/commit-groups.md` |
| Ledger design history | `specs/011-…/final-plan.md` §5; `tasks.md` L-00, O-02; `archive/2026-10-15-pre-rebuild/` (read-only, untracked) |
| Database operator procedure | `specs/011-…/opdb1/RUN-SHEET.md`, `operator-handoff-db-status.md` |
| Bugs, security, deferred items | `BUG-REGISTRY.md`, `SECURITY-HANDOFF.md` |
| System description | `docs/DOCUMENTATION-INDEX.md`, `docs/requirements/SRS.md` (FR-OPS-01, NFR-OBS-01), `docs/operations/admin-operations-guide.md`, `docs/deployment/environment-variables.md` |
| Monitoring and Platform Operations | `specs/013-monitoring-platform-operations/` `spec.md`, `decisions.md` (MON-D1..MON-D9, MON-H0, PO-1..PO-6 with PO-2a and PO-3a..PO-3g), `evidence.md` |
| Evidence outside the repository | `D:\AlmanaraEDMS\spec011-evidence\` |

## 10. Update procedure

- **When:** after a milestone status change, owner decision, commit, push, gate result or newly found stale record, and
  at the end of any session that changed state.
- **What:** update section 2 and the affected section 3 rows in place; append one line to section 12 (date, milestone,
  evidence link, commit if any); refresh section 8.1 only from commands actually run, with the date; add new stale
  records to 8.3. Never delete history. Detailed evidence stays in the owning spec's `evidence.md`.
- **How:** labels from section 1 on every fact; never mark a row authorized or DONE without the owner's authorization or
  the named evidence. Never upgrade a RECORDED, INFERENCE or UNVERIFIED-ENV fact to VERIFIED without new evidence from a
  stated command; a `git ls-remote` result verifies the remote tip at that check only. The roadmap change is committed
  with that work's records or as a separate `docs(roadmap):` commit, either only under commit authorization.
- **Precedence:** when a roadmap statement conflicts with an owning spec, decision record, or evidence record, do not
  silently resolve the conflict. Identify the discrepancy, preserve the authoritative record, and obtain the required
  owner decision before changing either record. The roadmap is a continuity index and planning register, not a
  replacement for the evidence and decision records in the owning spec.

## 11. Session handoff template

```text
Project: Almanara EDMS backend. Read specs/000-project-roadmap/roadmap.md sections 2, 3 and 7 first, then CLAUDE.md.
Phase/task: <from section 2>   Next action: <from section 2>   Authorized: <yes: quote and date | no>
Verify yourself before acting (read-only): branch, HEAD versus section 2, git status count versus section 8.1,
nothing staged. Report VERIFIED versus INFERENCE and any discrepancy with the roadmap. Do not edit, run tests, touch
databases, stage, commit or push until I approve the specific task.
```

## 12. Milestone log (append-only)

| Date | Milestone | Evidence / commit |
|---|---|---|
| 2026-10-21 | Spec 011 groups C-0..C-12 committed | RECORDED EV-R21-8 (`83f24d6`..`9ffca42`) |
| 2026-10-21 | Spec 011 C-13 and SECURITY-HANDOFF §7a committed | RECORDED EV-R21-10 (`ce57a6f`, `a135ff9`) |
| 2026-10-21 | Spec 011 PC-VERIFY PASS | RECORDED EV-R21-11 |
| 2026-10-21 | C-B (BR-015 policy notes) committed | `eefc550` (VERIFIED, `git show`) |
| 2026-10-21 | `main` pushed at `eefc550` | OWNER (RM-D3); VERIFIED once by ls-remote during Phase 0 |
| 2026-10-21 | Phase 0 read-only audit reported and reviewed (0.1) | section 8 |
| 2026-10-21 | Roadmap created, not committed (0.4) | this file; `CLAUDE.md` and `docs/DOCUMENTATION-INDEX.md` pointers |
| 2026-10-21 | Roadmap reviewed by the owner; review corrections applied to this file only, not committed (0.4) | this file |
| 2026-10-22 | Platform Operations screen recorded as a proposed direction (RM-D4), open decisions PO-1..PO-6; stale records F10, F11 added; documentation only, not committed | sections 4.2.1, 6, 8.3 |
| 2026-10-22 | Spec 013 files created; F10 roadmap reconciliation applied and checked; roadmap F12 and F13 added; roadmap F11 remains open; documentation only, not committed | sections 2, 3, 4.0.1, 4.2, 4.2.1, 6, 8.3, 9; `specs/013-monitoring-platform-operations/` |
| 2026-10-22 | Spec 013 corrections: 2.2 gate restored ("owner scope approval; no new dependency without approval" kept with the new gates) and 2.2 marked deferred by owner sequencing; F10 reopened and handled again; sequencing conflict recorded and resolved as roadmap F14 (owner Option C: design-only SaaS milestone 6.0 before the return to Monitoring; Phase 4 and Phase 5 gates unchanged); roadmap F11 remains open; documentation only, not committed | sections 2, 3, 4.6, 5, 8.3; Spec 013 `decisions.md`, `spec.md` |
| 2026-10-25 | DEV read-only check: V32, no V33, no ledger tables (time-bounded) | Spec 011 EV-BC-1 |
| 2026-10-25 | C-7 relocated to `specs/012-bulk-generation-ledger/parked-c7/` (kept there); `mvn clean` | EV-BC-2, EV-BC-3 |
| 2026-10-25 | Flyway target pin removed in the working tree (Step C, uncommitted); candidate full suite 2,589/0/0/0; 11 ITs UNVERIFIED / NOT RUN | EV-BC-4..10 |
| 2026-10-25 | Baseline committed: `a7e9315`, `c130e27`, `a8bb4aa`, `8add10d` (39 paths); on GitHub `main` | commits VERIFIED (`git log`); presence on GitHub VERIFIED (ancestors of `1f76839`: `git ls-remote`, `git merge-base --is-ancestor`); push event of `8add10d` REPORTED; section 14.1 |
| 2026-10-25 | Monitoring implementation parked under `specs/013-monitoring-platform-operations/parked-impl/` (14 tracked files returned to `8add10d` content, 8 files removed from `src/`); archive checksums and patch verified before the change | section 14.3; Spec 013 `decisions.md` §7, `evidence.md` §6 |
| 2026-10-25 | `3fe2f6b` (security: loopback ports, required dev credentials, API docs off by default), `8449d19` (C-0), `1f76839` (D1) committed; pushed as fast-forward `8add10d..1f76839` | commits VERIFIED (`git log`); push event REPORTED (push output in the session); presence on GitHub VERIFIED (`git ls-remote`); sections 14.1, 14.2, 14.4 |
| 2026-10-25 | 43 untracked paths backed up outside the repository, 43/43 SHA-256 verified | section 8.4 |
| 2026-10-25 | Roadmap, `handoff.md` and Spec 013 records reconciled with the 2026-10-25 state (documentation only, uncommitted) | section 14 |
| 2026-10-25 | That reconciliation committed as `7b8ada1` (4 files) and pushed (fast-forward `1f76839..7b8ada1`) | commit VERIFIED (`git log`); push event REPORTED (push output in the session); presence on GitHub VERIFIED (ancestor of `66a923b`, `git ls-remote`) |
| 2026-10-25 | Monitoring archive (11 paths under `specs/013-monitoring-platform-operations/parked-impl/`) committed as `66a923b` and pushed (fast-forward `7b8ada1..66a923b`); preservation only, implementation stays PARKED | commit VERIFIED (`git log`); push event REPORTED (push output in the session); presence on GitHub VERIFIED (`git ls-remote`); sections 7.4, 14.3 |
| 2026-10-25 | Records updated for `66a923b` (documentation only, uncommitted at the time of writing) | sections 2, 3, 7.4, 8.5, 14 |
| 2026-10-31 | Documentation reconciliation and handover (owner instruction of 2026-10-31; documentation only, uncommitted): Spec 011 §32, transfers to Specs 012/013, Go-Live blockers SEC-01 and GF-01..GF-04, `maintainer-handover.md` | section 15; Spec 011 REC-D1..REC-D17, EV-REC-1..8 |

## 13. Direction change (2026-10-25, appended)

On 2026-10-25 the owner decided that the Ledger, the Notification Center and Performance Tracking (Monitoring) are not
part of the current system version, and that their plans are kept for a later developer (Spec 011 §31). Sections 1-12
remain as written for history; where they conflict with this section, Spec 011 §31 applies.
- Rows 1.x (Ledger), 2.2 (Monitoring completion) and 3.x (Notification Center) are deferred. Row 6.0 is not addressed
  by the owner's direction and is unchanged. Row 1.4 (V33 applied to DEV) is not to be carried out: V33 stays parked
  outside the active migration classpath and is not applied (BC-D4).
- **Phase 4 (row 4) stays BLOCKED by 0.2, 1.x, 2.x, 3.x as recorded.** Deferring those rows does not unblock it; only an
  explicit owner decision can change its blockers or criteria (Spec 013 also lists Monitoring as a Phase 4
  requirement).
- Milestone 0.2 (C-0) is deferred and excluded from the proposed baseline (BC-D7).
- The section 7.2 paths are now under `specs/012-bulk-generation-ledger/parked-c7/`, where they stay; the section 8.1
  snapshot is historical.
- The Flyway target pin is removed in the working tree (BC-D3, uncommitted); D-A item (3) is superseded; P-01 is not
  formally closed.
- Developer handoff: `handoff.md` in this folder.

## 14. State after the 2026-10-25 commits (appended)

Sections 1-13 remain as written for history; where they conflict with this section, this section records the later
state. It authorizes nothing.

### 14.1 Commit chain on `main` after `eefc550` (VERIFIED 2026-10-25, `git log`; remote tip `1f76839` by ls-remote)

| Commit | Subject | Paths |
|---|---|---|
| `a7e9315` | fix(migration): remove Flyway target pin | 3 |
| `c130e27` | docs(specs): define and park bulk-generation ledger | 18 |
| `a8bb4aa` | docs(specs): add monitoring and notification plans | 6 |
| `8add10d` | docs: finalize baseline and add developer handoff | 12 |
| `3fe2f6b` | fix(security): bind dev ports to loopback and require dev credentials | 16 |
| `8449d19` | test(outbox): assert shutdown interrupts the fast-path confirmation wait | 1 |
| `1f76839` | chore: clear compiler warnings in exception handler and tests | 21 |
| `7b8ada1` | docs: reconcile roadmap and monitoring handoff | 4 |
| `66a923b` | docs(specs): park monitoring implementation archive | 11 |

Rows `7b8ada1` and `66a923b` added after the heading's check: VERIFIED 2026-10-25 by `git log`; remote tip `66a923b` by
ls-remote.

### 14.2 Security remediation (`3fe2f6b`; BR-010)

- Source changes (VERIFIED: staged diff reviewed at commit time; files unchanged since): datastore ports in
  `docker-compose.yml` and the debug port in `docker-compose.dev.yml` bound to `127.0.0.1`; the dev overlay
  requires `DB_PASSWORD`, `REDIS_PASSWORD`, `RABBITMQ_USER`, `RABBITMQ_PASSWORD` (`${VAR:?}`) and starts Redis with
  `requirepass` from a git-ignored `secrets/redis-auth.conf`; no RabbitMQ `guest` fallback; API documentation off
  unless `API_DOCS_ENABLED=true` (always off in `prod`); a dev-profile startup guard (`DevCredentialsGuard`) names a
  missing credential.
- Tests: REPORTED in the 2026-10-25 session (temporary session logs, not an evidence-ledger row): 2,243 offline
  tests (206 classes), 0 failures, errors or skips, run once on the working tree before the commits, not per
  commit. INFERENCE: that tree's tracked content equals `1f76839` (no difference after committing; no file newer
  than the last test log). HEAD itself was not test-run. 75 classes were not run: 70 needing Docker, PostgreSQL,
  RabbitMQ, Redis or LibreOffice (including the 11 full-stack ITs) and 5 held back conservatively.
- UNVERIFIED-ENV: Compose interpolation, the Redis password-file mount and permissions, Redis enforcing the password,
  the healthchecks, and the loopback bindings on the shared host. Before the shared environment uses these
  commits, an operator must set the variables, create `secrets/redis-auth.conf`, align the existing database
  password and RabbitMQ users, recreate the containers and check them (`docs/deployment/environment-variables.md`).
  INFERENCE from the images' documented first-start behaviour; not checked against the live volumes: existing
  volumes keep their original credentials.
- Production unchanged and open (BR-010): the base file's credential defaults, the prod overlay starting Redis
  without authentication (no production environment exists), production RabbitMQ/Redis properties, and the
  unknown production Compose invocation and interpolation source.

### 14.3 Monitoring implementation parked (archive committed in `66a923b`; implementation not active)

- Location and contents: section 7.4. Base commit `8add10d`; `monitoring-tracked.patch` holds the Monitoring diffs
  of 14 tracked files; the README forbids reapplying, copying back, compiling or running it without separate,
  explicit owner approval. Integrity: Spec 013 `evidence.md` §6.
- The patch does not apply to `1f76839` (VERIFIED 2026-10-25: `git apply --check` fails at
  `src/main/resources/application.properties:76`; `docker-compose.yml`, `docs/operations/admin-operations-guide.md`,
  `application.properties` and `SecurityConfigurationPropertiesTest.java` changed after `8add10d`). Reapplying it
  needs a reviewed three-way merge under a separately approved scope.
- Still open: PO-1..PO-6 (with PO-2a, PO-3a..PO-3g), MON-D5 and MON-D6 compliance, MON-D7 fresh evidence, and the
  risks recorded for the parked implementation (Spec 013 `decisions.md` §7: MD-1..MD-6). None is resolved.
- Archive publication (OWNER, 2026-10-25): the owner approved preserving the archive on GitHub as PARKED material,
  following `parked-c7/`. Committed as `66a923b` (the 11 paths of 7.4, all added; staged content identical to the
  audited archive) and on GitHub `main` (VERIFIED, `git ls-remote`). This approves preservation only: the
  implementation is not approved, activated, compiled, run, tested or runtime-verified, and reapplying it still needs
  separate explicit owner approval and the three-way merge above.
- The README heading "must be resolved before any reapplication" is a RECOMMENDATION, not an owner decision (Spec 013
  `decisions.md` §7, §8; also stated in the `66a923b` commit message). The README was not changed, so its checksums
  stay valid.
- Known caveat (F16): `SHA256SUMS.txt` covers LF working-tree bytes; a checkout with `core.autocrlf=true` may produce
  CRLF files that fail it, while the README's Git blob IDs still match. `.gitattributes` is unchanged.

### 14.4 C-0 and D1

- C-0: `8449d19` (one file). Milestone 0.2 is not DONE: the Spec 011 evidence row and the `execution-plan.md` §24.9
  closure are not recorded (F3, F15). REPORTED in the session: 5 repeated runs (5 tests each) and outbox unit tests
  26/26 before the commit.
- D1: `1f76839` (21 files): `GlobalExceptionHandler` builds the 413 response with `CONTENT_TOO_LARGE` (body
  unchanged) and 20 test files clear compiler warnings. No evidence row exists.

### 14.5 Untracked paths

43 = 32 never-commit (7.1) + 11 Monitoring archive (7.4); all exist only on the owner's machine and in the local
backup of section 8.4. Updated after `66a923b`: the 11 archive paths are tracked; 32 never-commit paths remain
untracked, on the owner's machine and in that backup (section 8.5). Handling of `EDMS-BUG-AUDIT.md` and
`.claude/settings.json`: section 7.3 (never-commit by
the 7.1 classification; the sharing restriction there is a recommendation).

### 14.6 State after the 2026-10-30 commits (appended)

Owner authorization of 2026-10-30: complete, verify, commit and push the current baseline to GitHub `main` without
changing architecture, business rules, numbering, document generation or security boundaries; deferred specs stay
deferred. It authorizes nothing further (no release, tag, deployment, persistent database, Java/Docker change).

- **Preflight (VERIFIED 2026-10-30):** `main` at `d472d05`, one commit ahead of GitHub `main` `7ec3f60`
  (`git ls-remote`); 103 modified, 84 untracked, 1,905 ignored paths; nothing staged; Spec 015 evidence manifest
  verifies. All 103 modified and 84 untracked paths were classified before staging.
- **Commits (on top of `d472d05`; hashes in `git log`):** (1) Spec 015 production code, V34 and its tests, exactly the
  tree C1 tested on 2026-10-29; (2) loopback binding of every test container; (3) `*IT` classes on disposable
  Testcontainers; (4) the third E2E test and the two harness unit tests; (5) records and documentation. Commits 1-3
  reproduce the intermediate trees verified on 2026-10-29 (C1 on Corretto 21; the others on Oracle JDK 21.0.10,
  external historical evidence only); commit 4 yields the current tree.
- **Tests (VERIFIED 2026-10-30, non-qualifying):** full `mvn test` of the current tree in an isolated copy: 294
  classes, 2,823 tests, 0 failures, errors or skips, no zero-test class, all 12 `*IT` classes executed, all container
  ports on loopback, on Amazon Corretto 21.0.13.0.11. Evidence kept outside the repository (not retained here).
- **Java 21 gate (OPEN, BLOCKED):** owner instruction 2026-10-30: wait for a free Java 21 build officially fixing
  CVE-2026-91403 and CVE-2026-114820; no Oracle JDK, no Java/Docker change. Corretto 21.0.13.0.11 (2026-10-20)
  predates both fixes, so it is not eligible; Oracle JDK 21.0.10 is excluded. Spec 015 D15-17 is OPEN for the
  committed tree; its 2026-10-29 closure is historical and binds to C1 (Spec 015 decisions D15-17, D15-21).
- **Not published, local only (2026-10-30 dispositions; owner may revise):** the 32 never-commit paths (7.1,
  unchanged); `.claude/agents/haiku-lookup.md` (same class as the two never-commit agent files); the raw DEV audit
  `specs/015-numbering-and-download-filenames/evidence/opdb015-DEV-20261027T1442Z.txt` (its committed summary and
  manifest say it stays outside Git); the git-ignored `.specify/feature.json` (F8, owner decision) and
  `generate_master_data.py` (a one-off code scaffolder writing to fixed non-repository paths; the broad `*.py` rule of
  `.gitignore` is unchanged, and new Python files need a deliberate `git add -f`, as the tracked Spec 011 tools did).
  `.env`, `.env.prod`, `secrets/`, IDE folders, logs, archives and `target/` stay ignored and unpublished.
- **Publication checks (2026-10-30):** a regex scan of every published change (keys, tokens, private keys, URL
  credentials, user names, e-mail addresses, local paths) found no secret; the only hits are fixed test fixture
  passwords for disposable containers. One local workspace path in Spec 015 `decisions.md` U3 was generalised;
  three earlier, already-published workspace-path mentions in this file (7.2, 8.4, section 9) were left unchanged.
  No dedicated secret scanner (gitleaks or similar) is installed, so the scan is pattern-based only. The tracked
  Compose base file keeps its known development defaults (BR-010, open; no credential rotation was performed).
  No LICENSE file exists; choosing one is an owner decision. The repository's visibility was not changed (an
  unauthenticated API read returns 404: INFERENCE, private).
- **Deferred, unchanged:** Spec 012 (Ledger; V33 parked, not active), Spec 013 beyond the committed baseline, Spec 014.
  Future SaaS is not authorized; tenant-scoped numbering stays a future requirement (Spec 015 decisions §2.9).

## 15. Documentation reconciliation (2026-10-31, appended)

Sections 1-14 remain as written; where they conflict with this section, this section records the later state. It
authorizes nothing. Authoritative: Spec 011 `decisions.md` §32 (REC-D1..REC-D17) and `evidence.md` EV-REC-1..8.
Consolidated handover for a new maintainer: `maintainer-handover.md` in this folder.

- **HEAD** `8e7209c` on `main` (VERIFIED 2026-10-31, `git rev-parse`); `docker-compose.yml` modified (not part of
  this work); 34 untracked paths (EV-REC-1).
- **Spec 011:** gates passed; closure **not declared**; the owner's closure recommendation is REC-D17. Phase 4 stays
  BLOCKED; Spec 011 closure is not Go-Live.
- **Transfers (DEFERRED / OPEN, not resolved):** to Spec 012: O-02, L-00, DEC-04, DEC-06, DEC-07 and the Ledger part of
  P-01 (the Ledger is independent of the baseline, EV-REC-3). To Spec 013: E2E-D11, the advanced Prometheus scraper
  (post-Go-Live), PO-1, PO-2/2a, PO-3 (parked 8081 design), PO-4, PO-5, PO-6, MON-H0. **O-01:** destination waits for
  the owner (REC-D4).
- **Go-Live blockers (owner, 2026-10-31):** SEC-01 (current actuator access), GF-01..GF-04 (Government Files). Detail:
  Spec 011 `release-readiness.md` §6.1; `BUG-REGISTRY.md` §11.
- **Stale records of 8.3:** F1 (push record gap) recorded in Spec 011 `execution-plan.md` §25; F2 handled by
  `release-readiness.md` §6; F15 evidence row appended (EV-REC-4), the §24.9 residual stays OPEN until the owner
  accepts RECORDED execution (REC-D7); F6 note in `BUG-REGISTRY.md` §11. F3, F4, F5, F7, F8, F16, F17 unchanged.
- **D2 naming:** the evidence-directory D2 is closed (D2-CLOSE, 2026-10-22); "D2 line-ending handling" (F16, BC-D9 (c))
  stays OPEN (REC-D9).
- **Milestone 0.2 (C-0):** commit done (`8449d19`); evidence row EV-REC-4 appended; not DONE while REC-D7 is open.

**Addendum to section 15 (2026-10-31, owner decisions; Spec 011 `decisions.md` §33):** O-01 stays in Spec 013 and depends
on DEC-07 in Spec 012 (REC-D18). C-0 stays RECORDED; the §24.9 proof question is OPEN (REC-D19). The `8e7209c` gap is
accepted (REC-D20). EV-BC-13 temporary storage is not durable; 279 + 15 found versus 279 + 21 recorded, unresolved; a
separately authorized preservation step is needed (REC-D21). E2E-D14 #2 maps to GF-01 only (REC-D22). Spec 011 is
**not ready to close** (REC-D23); Phase 4 stays BLOCKED; SEC-01 and GF-01..GF-04 stay Go-Live blockers.

**Addendum to section 15 (2026-10-31, later owner decisions; Spec 011 `decisions.md` §34):** C-0 / F15 / `execution-plan.md`
§24.9 is **CLOSED** on existing retained Surefire reports, with no new test run (REC-D26, EV-REC-10; the WARN
assertion's evaluation is an accepted INFERENCE; not PC-VERIFY evidence). Milestone 0.2 therefore meets its completion
criteria (evidence row, test committed alone, §24.9 residual closed): **DONE** (the section 6 row, the section 3
residual and F3/F15 are kept as written). EV-BC-13 is **CLOSED**: reference copy
`D:\AlmanaraEDMS\spec011-evidence\baseline-closure-20261025\`, 599/599 verified, manifest SHA-256 `1fb850e0…25b8de`;
the 279 + 21 versus 279 + 15 difference is a counting method (files versus XML), no report missing (REC-D24, REC-D25,
EV-REC-9). Spec 011 is **not declared closed**; recommendation REC-D27 (replaces REC-D23). Phase 4 stays BLOCKED;
SEC-01 and GF-01..GF-04 stay Go-Live blockers.
