# Spec 014 — Notification Center phased plan (proposal, revised 2026-10-22)

Status: **PROPOSAL ONLY.** Each phase needs its own owner scope approval; approving this plan approves none of them.
Labels and baseline as in [spec.md](spec.md); design and decisions in [decisions.md](decisions.md). Every phase below
assumes the recommended Design B (decisions.md section 2.3) and is INFERENCE until approved.

## 1. Principles

- Committed baseline only: no phase reads, extends or depends on uncommitted Monitoring 2.2 code (`OutboxMetrics`,
  meter changes in the outbox and email workers, `SecurityConfig` and `application.properties` hunks).
- Use touch points that are clean in the working tree (decisions.md section 1.4). A phase that must touch a file with
  uncommitted changes stops for owner direction first; if approved, only its own hunks are staged.
- New configuration keys use `@Value` defaults in code until the Monitoring changes to `application.properties` are
  committed, so that file is not edited alongside them.
- No migration, Flyway target, guard-test or C-7 / V33 change before ND-12 is decided.
- No new broker, scheduler, cache, service or library; any new dependency (an SMS/WhatsApp client) needs owner approval.
- Minimal change (constitution VII): each phase builds only what its acceptance criteria need.

## 2. Dependencies

```
M1 proposal ──owner review──> essential decisions ND-01, 02, 09, 11, 17 ──┐
                              ND-12 = (a) after P-01 / (b) early C-7 / (c) V34 now ──┴──> M2 in-app core
                              ND-12 = (d) ───────────────────────────────> M2-alt email-only interim (optional)
M2 ──> ND-03, 04, 05, 07, 08 ──> M3 settings, preferences, email channel
M3 ──> ND-13 (after Monitoring is committed), ND-14, ND-15, ND-18 ──> M4 SMS / WhatsApp
```

Roadmap mapping: M1 = 3.1; M2-alt, M2, M3 = 3.2; M4 = 3.3 (provider decision before 3.3). Owner sequencing (RECORDED)
puts Notification Center before 6.0 and the return to 2.2. M4 needs the Monitoring changes to `OutboxMessagePublisher`
and `SecurityConfig` committed first (ND-13, ND-15), so it cannot be scheduled before the return to 2.2 unless the owner
directs otherwise. M2 and M3 do not depend on 2.2.

## 3. Phases

### M1 — Architecture proposal (this deliverable)
Scope: `spec.md`, `decisions.md`, `plan.md`. Acceptance: spec.md section 6.1. Verification: self-review for consistency
and scope; an independent `opus-reviewer` pass on request.

### M2-alt — Migration-free interim: email notifications only (only if ND-12 = d)
Scope (indicative): leaf `notification` module (ND-11); events published by the producers chosen under ND-01 after a
successful conditional transition (ND-17); initiator resolved to a `User` (active, has email); routing from
`system_settings` keys through a typed, validated service writing through the audited CRUD path (S1); email through
`EmailService.queue`; code templates.
Limits stated to the owner: no inbox, no read state, no user preferences, no notification record beyond
`email_messages`.
Acceptance (proposed):
- AC-ALT-1 One email per real transition: replaying the source message (redelivery) after a successful transition
  queues no second email.
- AC-ALT-2 No email for an inactive user or a user without an address; the skip is logged with the reason.
- AC-ALT-3 A disabled routing setting sends nothing; an invalid setting value is treated as disabled.
- AC-ALT-4 Email module files unchanged; existing email tests pass unchanged.
Carry-over: producers, resolver, routing service and email adapter are reused by M2/M3.

### M2 — Notification core and in-app inbox
Scope (indicative): leaf `notification` module; notification and recipient tables (number and target per ND-12) with a
unique dedup key, a partial unread index and a creation-time index; producers per ND-01/ND-17; initiator resolver
(unless ND-02 says otherwise) with a synchronous fan-out cap; inbox API under `/api/v1/…` (paths not fixed): keyset list,
capped unread count, mark one read, mark all read; batched retention purge (ND-10); architecture test that no module
imports `notification` (ND-11).

Acceptance (proposed, measurable):
- AC-M2-1 Idempotency: the same source event delivered twice (and concurrently from two threads) yields exactly one
  notification and one recipient row (Testcontainers).
- AC-M2-2 Ownership: list, count, mark-read and mark-all-read of another user's notification are refused (404 by id) in
  authorization tests for every endpoint.
- AC-M2-3 Business-path cost: a notifying transition adds exactly 1 notification insert + 1 insert per recipient,
  asserted by statement counting; no network call inside the transaction.
- AC-M2-4 Fan-out cap: a resolver returning more recipients than the cap does not write them synchronously (behavior
  above the cap per ND-02; at minimum logged and refused, never silently truncated).
- AC-M2-5 Query plans: unread count uses the partial index and list uses the creation-time index (EXPLAIN asserted in a
  Testcontainers test); list issues a constant number of statements per page.
- AC-M2-6 Consistency: unread count equals the number of unread rows (capped) after mark-one, mark-all and concurrent
  mark calls.
- AC-M2-7 Failure behavior matches ND-17 (rollback together, or savepoint isolation) in a test that forces the
  notification insert to fail.
- AC-M2-8 Existing email, outbox and document-generation suites pass unchanged; no email-module or Monitoring-touched
  file changed.
- AC-M2-9 Notification text contains only the reference and approved fields (test per event type).

### M3 — Administrator settings, user preferences, email channel
Scope (indicative): availability from configuration with startup validation (ND-03); administrator enablement,
routing overrides, mandatory flags and lowered limits (S1 or S2 per ND-04), audited; user preferences (ND-07); delivery
table; email adapter calling `EmailService.queue` and linking the delivery to `email_messages.id` (ND-08); re-drive of
FAILED deliveries.

Acceptance (proposed, measurable):
- AC-M3-1 Effective-channel computation follows decisions.md section 3.5 for every combination of available, enabled,
  routed, mandatory, preference, contact point, consent and active (table-driven test, every row asserted).
- AC-M3-2 Enabling an unavailable channel is rejected (4xx); a disabled or unavailable channel yields SKIPPED with the
  specific reason.
- AC-M3-3 Startup fails when a channel is declared available and its secret is missing.
- AC-M3-4 Settings changes require the settings authority and produce an audit record (test reads the audit log).
- AC-M3-5 An email notification produces exactly one `email_messages` row and one outbox event; the delivery shows
  QUEUED, SENDING, ACCEPTED and FAILED as the email row moves; `EmailDeliveryWorker`, `JpaEmailDeliveryStore`,
  `EmailDeliveryFailureRecoverer`, `GraphEmailSender` and the legacy path are unchanged (diff check).
- AC-M3-6 Email failure leaves the in-app row and other deliveries unchanged.
- AC-M3-7 Re-drive is allowed only for FAILED deliveries and only with the re-drive authority.

### M4 — SMS and WhatsApp (one provider at a time)
Prerequisites: ND-13, ND-14, ND-15, ND-18; owner approval of any new dependency; Monitoring committed.
Scope (indicative): provider interface and adapter per channel; delivery store with claim/lease, worker, queue, DLQ,
stale-lease recovery (email pattern); outbox hand-off through module-contributed routes; contact points with verified
consent; receipts by signed webhook (ACCEPTED → DELIVERED/UNDELIVERED); per-channel rate and cost limits.
Acceptance (proposed): fake-provider unit tests for success, retryable and permanent failures, throttling, receipts
(including out-of-order and duplicate receipts) and limits; no send without recorded consent; webhook signature
rejection test; per R11, **no claim of real delivery until an authorized integration test against a configured provider
passes** (UNVERIFIED-ENV until then).

## 4. Verification strategy (M2 onward)

- Plain unit tests for resolution, deduplication, effective-channel selection, failure classification and status
  mapping, with fake channel/provider adapters (R6).
- `@Testcontainers(disabledWithoutDocker = true)` for repositories, conditional updates, `ON CONFLICT` deduplication,
  query plans and the migration; a skipped container test is reported as skipped, not passed.
- Authorization tests per endpoint (ownership; settings and re-drive authority).
- Architecture test: no module imports `notification` (ND-11).
- Regression: existing email delivery, outbox and document-generation suites; `FlywayTargetGuardTest` as changed under
  ND-12.
- Then `mvn -DskipTests compile` and `git diff --check`; review the final diff for unintended IDE reformatting.
- In this working tree the parked V33 is present: any local database test after a Flyway target change would apply it.
  ND-12 must state how M2 tests run without applying V33.

## 5. Measurements to collect before scaling decisions

No traffic figures exist and none are assumed (decisions.md section 4). Collect, in a test or target environment once
authorized: active sessions and the polling interval; recipients per event; added transaction time per notifying
transition; unread rows per user (99th percentile); inbox table growth per month; external sends per channel per hour;
provider throttling and failure rates; queue depth during a provider outage; pool size and saturation in the target
environment. Each measurement maps to a decision in decisions.md section 2.3 ("evidence that would change the
recommendation").

## 6. Risks and safeguards

| Risk | Safeguard |
|---|---|
| Mixing with uncommitted Monitoring hunks | Clean touch points; stop before touching a modified file; stage own hunks only |
| Migration coupling with parked V33 | No persistent phase before ND-12; no change to C-7 files; M2-alt as the migration-free option |
| Constitution I | Explicit, narrow exception for a leaf module (ND-11), enforced by an architecture test |
| Notification write breaks a business transition | Plain inserts with `ON CONFLICT DO NOTHING`; producers only after a successful conditional update; failure test (AC-M2-7) |
| Document-engine regression (constitution V) | Owner confirmation (ND-17); focused tests on the touched transitions |
| Fan-out in business transactions | Synchronous cap; asynchronous expansion before permission-based recipients |
| Notification floods from bulk operations | One notification per bulk request; caps (ND-16) |
| Unaudited settings writes | Notification settings written only through the audited CRUD path, never `setValue` |
| Coarse settings authority enables cost-bearing channels | ND-04: S2 with a dedicated authority if required |
| Sensitive data in notifications or provider payloads | Reference plus approved fields only; re-authorize on open |
| Secrets in configuration or database | Environment only; missing secret fails startup; settings service refuses secret-like keys |
| Provider cost and consent violations | M4 gates: consent proof, limits, owner approval per provider |
| Untracked roadmap | The roadmap holding R1–R11 is untracked; recording it is outside this spec's scope |

## 7. Authorization boundary

Requires separate owner approval: each phase's scope (M2-alt, M2, M3, M4); ND-01..ND-19; any migration, Flyway target or
guard change; any edit to files carrying uncommitted changes; new dependencies; configuration changes; running tests,
builds, Docker or database commands; roadmap updates; commits and pushes; provider accounts, credentials and live
tests.
