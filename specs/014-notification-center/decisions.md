# Spec 014 — Notification Center architecture assessment and decision register (proposal, revised 2026-10-22)

Status: **PROPOSAL ONLY. No decision below is made.** Every `RC-xx` is a recommendation (INFERENCE) awaiting owner
review; every `ND-xx` is an OPEN DECISION. Nothing here authorizes implementation, a migration, a dependency, a
provider or a configuration change. Labels as defined in [spec.md](spec.md).

Contents: 1 baseline evidence · 2 architecture comparison and recommendation · 3 detailed design recommendations ·
4 performance and scalability · 5 maintainability (change matrix) · 6 constraints (Flyway, module boundaries) ·
7 open owner decisions · 8 traceability.

## 1. Baseline evidence (VERIFIED at HEAD `eefc550`, 2026-10-22, unless labelled otherwise)

### 1.1 Outbox (`common/outbox`)
- `OutboxMessagePublisher.enqueue(aggregateId, type, payload)` stores an `OutboxMessage` (PENDING → SENT | FAILED) in
  the caller's transaction; after commit a bounded pool (`app.outbox.fast-path.threads` default 2, queue 500) publishes
  it with broker confirmation; the poller (`publishPendingMessages`, every 5 s, 100 rows, `FOR UPDATE SKIP LOCKED`)
  delivers what the fast path did not; every 10 min, FAILED rows last updated over an hour ago are reset to
  PENDING while below `MAX_OUTBOX_ATTEMPTS = 5`; SENT rows are purged after 30 days.
- Routing is a static map `ROUTES` in `common` that imports feature payload types (`DocumentGenerationMessage`,
  `EmailDeliveryMessage`).
- The outbox guarantees broker hand-off, not end delivery; end delivery is each consumer's responsibility.

### 1.2 Email delivery (`email/`)
- Current path: `EmailController` (`POST /api/v1/emails`, `EMAIL_SEND`) → `EmailService.queue(QueueCommand)`:
  sanitizes HTML (`EmailHtmlSanitizer`), stores `EmailMessage` (QUEUED → PROCESSING → SENT | FAILED) with recipients
  and attachment snapshots, and enqueues `EmailDeliveryMessage(messageId, emailId)` (id only) in the same transaction.
  `EmailService.queue` performs no authorization itself; the controller does.
- `EmailDeliveryWorker` (container `emailDeliveryContainerFactory`: configurable prefetch, concurrency and exponential
  back-off; recoverer `EmailDeliveryFailureRecoverer` → DLQ): claim (conditional QUEUED → PROCESSING) → `EmailSender.send`
  → `markSent`; permanent `EmailDeliveryException` → FAILED; retryable → `release`, rethrow, container retry.
- `JpaEmailDeliveryStore.recoverStaleProcessing` re-queues PROCESSING past a lease (default 30 min) or fails after
  `app.email.max-attempts` (default 5).
- `EmailSender` is a provider interface (`GraphEmailSender` only). Email SENT means the provider accepted the message;
  no delivery-receipt handling exists (VERIFIED: no receipt code; that Graph `sendMail` gives acceptance only is
  INFERENCE).
- Legacy path still present: `EmailSendController`, `EmailQueueListener`, `GraphEmailService` (`{{placeholder}}`
  templates over `email_templates`, HTML-escaped variables; used by `PasswordResetService`).
- `EMAIL_READ_OWN`, `EMAIL_READ_ALL`, `EMAIL_RETRY` are seeded by V18 but used by no committed code.
- BR-015 (RECORDED, `BUG-REGISTRY.md`): the "accepted asynchronous work continues" policy covers document generation;
  **email delivery for deactivated initiators is not decided**.

### 1.3 Business transitions that could produce events
- `GeneratedDocumentService.markGenerationFailed(id, attempt, error)` returns whether it changed the document
  (conditional on PROCESSING and the attempt); called from `DocumentGenerationConsumer`,
  `DocumentGenerationFailureRecoverer` and `OutboxMessagePublisher`. `DocumentGenerationTransactionService` sets
  COMPLETED. `JpaEmailDeliveryStore.markSent` / `markFailed` are conditional repository updates.
- The only application event today is `DocumentGenerationMessageEvent`; there is no general domain-event bus.

### 1.4 Working-tree state of candidate touch points (VERIFIED, `git diff --name-only`, 2026-10-22)
- **Clean** (no uncommitted change): `GeneratedDocumentService`, `DocumentGenerationTransactionService`,
  `JpaEmailDeliveryStore`, `EmailService`, the `security/`, `audit/` and `settings/` packages.
- **Carry uncommitted Monitoring changes** (meter/counter code, INFERENCE from the diff content):
  `OutboxMessagePublisher`, `OutboxRepository`, `EmailDeliveryWorker`, `EmailDeliveryFailureRecoverer`,
  `DocumentGenerationConsumer`, `DocumentGenerationDlqListener`, `SecurityConfig`, `GlobalExceptionHandler`,
  `application.properties`. `OutboxMetrics` is untracked.

### 1.5 Security, identity, settings, audit, infrastructure
- `SecurityConfig`: `@EnableMethodSecurity`, `anyRequest().authenticated()`; feature endpoints use
  `@PreAuthorize("hasAuthority('…')")`; authorities are permission names granted through roles, seeded by migrations.
- `User extends BaseEntity` (UUID id, soft-delete `active`, `@Version`): `username`, `email`, `fullName`, `enabled`,
  `accountNonLocked`; **no phone number, preference or consent field**. `setUsername` is called in `AuthService` and
  `EmployeeService` (whether a username can change after creation was not checked). `created_by` columns hold the
  username string (`AuditorAware<String>`).
- Settings precedents:
  - `system_settings` (`SystemSettingService extends AbstractCrudService`, `GET/POST/PUT /api/v1/settings` under
    `SETTINGS_READ` / `SETTINGS_CREATE` / `SETTINGS_UPDATE`): key (100) / TEXT value, Redis cache `systemSettings`
    with eviction on create/update/delete/`setValue`.
  - `finance_settings`: typed single-purpose settings with `FINANCE_SETTINGS_READ` / `_UPDATE`.
- `AuditAspect` audits only `AbstractCrudService.create/update/delete/purge`. `SystemSettingService.setValue` writes
  through the repository; its comments say the aspect audits it, but the pointcuts do not match a repository call
  (INFERENCE — not tested). Settings written through `setValue` should be assumed **unaudited**.
- Scheduling: `@EnableScheduling`; no distributed scheduler lock (no ShedLock); multi-instance safety relies on
  `SKIP LOCKED` row claims. `Clock` bean in `ClockConfig`.
- Infrastructure present: PostgreSQL, RabbitMQ (AMQP), Redis (cache, login throttling), Microsoft Graph, Thymeleaf,
  spring-retry. Hikari pool: 20 in `application-dev.properties`; not set in the committed base or prod file (pool
  default applies — INFERENCE; UNVERIFIED-ENV). No WebSocket, SSE or SMS/WhatsApp library.

### 1.6 Module boundaries (VERIFIED, import counts at HEAD)
`email` → `document`, `file`, `shipment`, `customer`; `security` → `email`, `audit`; `audit` → `security`;
`common` → `document`, `email`, `security` (the debt constitution I names); `shipment` → `document` and many master-data
modules. Constitution I (RECORDED): no new cross-module dependencies; no feature types in `common`; existing cycles and
`common` → feature imports must not be deepened.

### 1.7 Flyway and deployment
- `spring.flyway.target=32`, `out-of-order=false`, `validate-on-migrate=true`. `FlywayTargetGuardTest` fails on any
  migration above 32 other than the parked `V33__create_bulk_generation_ledger.sql`; a new migration requires reviewing
  the target and the guard in the same change.
- Constitution II (RECORDED): number above every existing version including untracked files → a notification migration
  would be V34+.
- RECORDED (roadmap section 2): no deployment target exists yet; deployment is not authorized.

## 2. Architecture comparison and recommendation

### 2.1 Candidate designs

**Design A — Direct dispatch service.** Business code calls a `NotificationService` that resolves recipients and
dispatches immediately: in-app row inline; email via `EmailService.queue`; SMS/WhatsApp by calling the provider
(after commit). Delivery state exists only where a channel already has it (email).

**Design B — Transactional intent with persistent per-channel delivery, on existing infrastructure.** Producing
modules publish an in-process domain event; a leaf `notification` module records the notification and its recipients
in the business transaction, evaluates policy, and creates one delivery record per external channel. External sending
is asynchronous through the existing outbox, RabbitMQ and claim/lease worker pattern (email: the existing email
pipeline itself). In-app needs no queue.

**Design C — Broker-centric event streaming.** Every business event goes through the outbox to a RabbitMQ events
exchange; notification consumers build the inbox and per-channel deliveries from the stream, each channel with its own
queue and DLQ.

(Rejected without detailed scoring: a separate notification microservice, and an external notification platform —
both add operational cost or a provider before any requirement justifies them; constitution VII.)

### 2.2 Comparison

| Criterion | A Direct dispatch | B Transactional intent + persistent delivery | C Broker-centric events |
|---|---|---|---|
| Runtime cost on the business path | Low for in-app/email; a provider call after commit holds a thread | Constant small inserts per recipient (bounded fan-out); all external I/O asynchronous | Lowest (one outbox row per event) |
| Notification latency (in-app) | Immediate | Immediate (same commit) | Seconds (outbox poll/fast path + consumer) |
| Implementation complexity | Low | Medium | High |
| Operational complexity | Low, but SMS/WhatsApp failures are invisible (no state) | Medium: per-channel queue/DLQ only when a channel is added | High: event exchange, per-channel queues and DLQs, consumer dedup, replay |
| Add / replace a channel or provider | Hard: retries, state and recovery re-invented per channel | Easy: new adapter + delivery store + worker following the email pattern | Easy for consumers; each event type also needs a route |
| Reliability and recovery | Weak for non-email channels (lost on crash after commit) | Strong: atomic creation, per-channel retries, stale-lease recovery, DLQ, admin re-drive | Strong, but in-app becomes eventually consistent and dedup moves to every consumer |
| Idempotency | Per call site | One deterministic key, enforced by a unique constraint | Consumer-side dedup per channel |
| Fit with the modular monolith and constitution | Business modules import notification (new edges into high-risk modules) | One leaf module; producers only publish their own events (see section 6.2) | Needs event-type routes in `common` `ROUTES` (deepens constitution I debt) or a routing refactor |
| Touches files with uncommitted Monitoring changes | No (M2/M3) | No for in-app and email; yes for SMS/WhatsApp hand-off (ND-13) | Yes from the start (`OutboxMessagePublisher`, `RabbitMQConfig` consumers) |
| Migration / deployment risk | Low | Medium (new tables, gated by ND-12) | Medium-high (tables plus broker topology) |
| Future SaaS | Weak | Good: tenant scoping is a column and query filter on few tables; per-tenant limits fit delivery records | Good: consumers scale independently |

### 2.3 Recommendation (RC-01, INFERENCE)

**Design B.** For this codebase it is the simplest design that gives every channel durable state and recovery:
- It reuses what already works: the email pipeline unchanged, the outbox and RabbitMQ for hand-off, the claim → send →
  mark worker with lease recovery and DLQ as the template for new channels, `SKIP LOCKED` for multi-instance safety.
  No new broker, scheduler, cache or library.
- In-app notifications are written in the same commit as the business change, so they cannot be lost or appear for a
  change that rolled back, and they need no queue.
- The first phases touch no file that carries uncommitted Monitoring changes.

Disadvantages: business transactions take on a few extra inserts (bounded by a fan-out cap, section 4); large
fan-outs (permission-holder recipients) need an asynchronous expansion step later; producing modules must publish
events, which touches document-engine code (ND-17); new tables are gated by ND-12.

Evidence that would change the recommendation:
- Measured notification volume or fan-out per event that makes in-transaction writes a visible share of business
  transaction time or lock duration → move expansion to the asynchronous step earlier (toward C for that event).
- A requirement for cross-system consumers of business events (other services, analytics, webhooks to customers) →
  C becomes worth its cost, because the event stream then has more than one consumer.
- A confirmed frontend needing sub-second push → add SSE on top of B (no change to the core).
- The owner declining any constitution I exception (section 6.2) → only Design A with producers calling a
  notification API from inside their own module is left, and it is weaker on every axis above.

## 3. Detailed design recommendations (all INFERENCE)

### 3.1 Core model and status dimensions (RC-02)
Separate records; no single combined status:

| Concept | Record | States |
|---|---|---|
| Notification (intent) | one row per business event occurrence: event type, deterministic dedup key, reference (record type + id), render parameters (non-sensitive), created time | immutable after creation |
| Recipient / inbox | one row per (notification, user id) | in-app: unread → read (`read_at`); dismissed (`dismissed_at`) |
| Delivery | one row per (recipient, external channel) | PENDING → SKIPPED(reason) \| QUEUED → SENDING → ACCEPTED (provider accepted; provider message id) → DELIVERED \| UNDELIVERED (only where the provider sends receipts); FAILED(reason: permanent or attempts exhausted) |

- "Created", "queued", "accepted by the provider", "delivery confirmed" and "read" are different facts and stay in
  different fields. Email maps QUEUED/PROCESSING/SENT/FAILED to QUEUED/SENDING/ACCEPTED/FAILED and never reaches
  DELIVERED without receipt support.
- Recipients are keyed by user id (UUID), resolved from the username in the source record at creation, because
  usernames are not proven immutable (section 1.5).
- No aggregate "notification status": a view can derive "all channels finished" from the delivery rows when needed.

### 3.2 Reuse versus separate (RC-03)
- **In-app**: local inserts in the business transaction; no outbox, no broker.
- **Email**: the email channel adapter calls `EmailService.queue` in the same transaction (it already stores the
  email and its outbox event atomically). The delivery row stores `email_messages.id`; its state is read from
  `email_messages` (lookup or join), not mirrored, so `EmailDeliveryWorker`, the store, the recoverer and `GraphEmailSender`
  are not changed (R8). The legacy `GraphEmailService` path is not used.
- **SMS/WhatsApp (later)**: delivery row written in the transaction; hand-off through the existing outbox; a per-channel
  worker, store, queue, DLQ and lease recovery copied from the email pattern; provider behind a channel-specific
  interface in the style of `EmailSender` (send + retryable/permanent classification). Requires a way to add outbox
  routes without feature types in `common` (ND-13).
- **Kept separate**: email tables and email status (source of truth for email), outbox table and poller (shared,
  unchanged), legacy email path (untouched).

### 3.3 Transactions, idempotency and failures (RC-04)
- Creation happens in the producing transaction, and only when the producing conditional update changed a row (e.g.
  `markGenerationFailed` returned true): one notification per real transition, even under at-least-once redelivery.
- Dedup key = event type + source record id + transition discriminator (e.g. generation attempt); unique constraint,
  `ON CONFLICT DO NOTHING`. A duplicate event is a no-op, not an error.
- Failure surface in the business transaction is limited to plain inserts; rendering, provider calls and network I/O
  never run there. Whether a notification failure may roll back the business change, or is isolated with a savepoint
  (business state wins, the notification is lost and logged), is part of ND-17.
- Per-channel lifecycle: each delivery has its own attempts, back-off and terminal state; one channel failing never
  changes another channel's delivery or the inbox row.
- Retryable vs permanent: classified by the adapter (as `EmailDeliveryException` does). Permanent: invalid address or
  number, consent missing, provider rejection of content. Retryable: timeouts, throttling, 5xx.
- Retry storms: bounded attempts with exponential back-off per channel (existing container retry), per-channel kill
  switch (section 3.4), outbox reset cadence unchanged.
- Invalid, disabled or expired recipients: external deliveries become SKIPPED with a reason (`RECIPIENT_INACTIVE`,
  `NO_CONTACT_POINT`, `NO_CONSENT`, `CHANNEL_UNAVAILABLE`, `CHANNEL_DISABLED`, `USER_OPTED_OUT`); whether a disabled
  user still gets an in-app row is ND-02.
- Troubleshooting and re-drive: delivery rows carry provider, provider message id, attempts and last error; logs carry
  notification and delivery ids; an authorized administrator can re-drive a FAILED delivery (new attempt on the same
  row), never a SENT/ACCEPTED one.

### 3.4 System settings and routing (RC-05)

| Layer | Holds | Changed by | Effect |
|---|---|---|---|
| Code | event-type catalogue, recipient resolvers, templates, default routing per event type, channel adapters | deployment | what can exist |
| Deployment configuration (environment) | provider per channel, credentials, webhook secrets, hard rate/cost ceilings, global kill switch per channel | deployment / environment change | what is **available**; a channel declared available with a missing secret fails startup (constitution III) |
| Database settings (administrator, audited) | channel enabled/disabled (only among available), per event type: channels, mandatory flag, user default; limits **below** the ceilings | runtime | what is **enabled and routed** |
| User preferences (database) | per user × event type (or category) × channel opt-in/out | user, runtime | within the administrator's policy |
| Consent and contact points (database, later) | verified phone numbers / WhatsApp ids with consent proof | user + verification flow | prerequisite for SMS/WhatsApp |

- Routing overrides only: code supplies the default for each event type, the database stores only what an
  administrator changed, so adding an event type needs no migration and no settings row.
- Storage for administrator settings — two options (ND-04):
  - S1 `system_settings` namespaced keys (e.g. `notification.channel.<channel>.enabled`), written only through a typed
    notification-settings service that validates values and writes through the audited `AbstractCrudService` path, read
    through the existing Redis cache. No migration. Drawbacks: untyped values (an invalid value falls back to the safe
    default "disabled"); the generic `SETTINGS_UPDATE` permission would also let any settings administrator enable a
    cost-bearing channel; a generic settings UI could bypass validation.
  - S2 dedicated typed tables and permissions (like `finance_settings`). Typed, finer authority. Needs a migration
    (permissions are seeded by migrations), so it is gated by ND-12.
  Recommendation: S1 for channel enablement and routing, unless the owner requires a separate authority for
  cost-bearing channels, in which case S2.
- Invalid or unavailable channel: never an error at send time; recorded SKIPPED with the reason; the settings API
  rejects enabling an unavailable channel.
- Safe at runtime: enable/disable an available channel, routing, mandatory flags, defaults, lowering limits. Requires
  deployment or provider work: a new provider or channel, credentials, webhook URLs, raising ceilings, new event types,
  WhatsApp template approval, SMS sender registration.

### 3.5 User preferences, consent and recipients (RC-06, RC-07)
- Effective channels for one recipient = available ∧ enabled ∧ routed for the event type ∧ (mandatory ∨ preference
  allows) ∧ contact point present ∧ consent recorded (SMS/WhatsApp) ∧ recipient active ∧ within limits.
- Consent is not a preference: it is evidence (time, source, wording version) and "mandatory" never overrides missing
  consent (INFERENCE; legal requirements to be confirmed under ND-14/ND-18).
- In-app is recommended as the baseline channel of every notification, so a mandatory notification always has a place
  to land (ND-05).
- Recipient resolution is a resolver per event type, evaluated and stored at creation. First phase: the initiator only
  (no new authorization model). Later resolvers: explicit users; holders of a permission (authorization evaluated at
  creation). None is assumed required (ND-02).

### 3.6 In-app experience (RC-08, RC-09)

| Option | Needs | Assessment |
|---|---|---|
| REST polling | existing stack | simplest; cost = sessions ÷ interval cheap indexed queries (section 4) |
| SSE | long-lived authenticated connections, proxy timeouts, cross-instance fan-out (Redis or RabbitMQ exist) | lower latency; frontend support unknown |
| WebSocket | new dependency, auth on upgrade, fan-out | highest complexity; no bidirectional need identified |

- Recommendation: polling first, designed so SSE can be added without changing the API (the same unread-count
  resource). To confirm before choosing (ND-09): frontend repository and stack, acceptable latency, polling interval,
  reverse-proxy limits, instance count.
- Unread count is capped for display (e.g. "99+") so the query cost is bounded; the list is keyset-paged
  (created time + id), newest first.
- Authorization: inbox endpoints return only the caller's rows (constitution III ownership); a notification holds only
  non-sensitive text and a reference; opening the record goes through that record's own endpoint and permissions, so a
  user who has since lost access sees the notification but not the record. Whether one's own inbox also needs a
  permission is ND-06.

### 3.7 Email, SMS, WhatsApp, templates (RC-10)
- Email: section 3.2. Open: sender mailbox, attribution (`created_by` of system-queued email), BR-015 for email,
  disabled recipients (ND-08).
- SMS/WhatsApp: no provider is proposed. Per candidate provider (ND-14): API and client library (a new dependency needs
  approval), account and sender prerequisites, opt-in rules and consent proof, WhatsApp template pre-approval and
  conversation-window rules, delivery receipts (webhooks with signature validation, ND-15), price per message and
  spending caps, provider rate limits, data residency and processing terms, sandbox for tests.
- Templates: per event type × channel, defined in code for the first phases (reviewed, testable, versioned with the
  producer); channel-specific content (subject/HTML for email, short text for SMS, provider template id + parameter
  mapping for WhatsApp from configuration). Database-editable templates (like `email_templates`) are a later option.
  Locale requirements are not known (ND-19).

### 3.8 Security and operations (RC-11)
- Content minimization: titles and parameters never contain secrets or data the recipient may not see; SMS/WhatsApp
  content leaves the system to a third party, so only minimal text plus a link.
- Audit: administrator settings changes through the audited path; delivery rows are the send audit trail.
- Secrets: environment only; the settings service refuses secret-like keys; audit logs never hold secrets.
- Observability: structured logs with notification and delivery ids from the start; metrics follow the Monitoring 2.2
  design (PO-3) and are added only after that work is committed, so this feature does not depend on it.
- Retention: scheduled, batched purge by creation time (index-supported); retention periods are ND-10.
- Future SaaS (design input for milestone 6.0, nothing implemented): all notification tables gain a tenant scope via
  centrally constructed queries and cache keys; per-tenant limits attach to delivery records; per-tenant provider
  credentials would not fit "environment-only secrets" and need a secret-store design in 6.0.

## 4. Performance and scalability

No traffic figures exist; none are assumed. The design bounds cost per operation; the measurements below decide when to
change it.

| Area | Design property (INFERENCE) | Measurement needed before scaling decisions |
|---|---|---|
| Business transaction | 1 notification insert + 1 recipient insert per recipient (+ 1 delivery insert per external channel, + email rows when routed); synchronous fan-out capped by configuration; above the cap → asynchronous expansion (later phase) | recipients per event; added statements and time per transaction (test-asserted statement counts) |
| Connection pool | no network I/O inside business transactions; polling requests hold a connection for one indexed query | active sessions, polling interval, pool size in the target environment (UNVERIFIED-ENV) |
| Unread count | partial index on (recipient, created) where unread; capped count | unread rows per user at the 99th percentile; query plan in a Testcontainers test |
| Inbox list | keyset pagination; no N+1 (constant statements per page) | page latency at realistic row counts |
| Polling load | requests/s ≈ active sessions ÷ interval; a cheap "changed since" check can short-circuit | sessions × interval in production; whether SSE is needed |
| Workers | per-channel queue, prefetch and concurrency (existing container pattern); provider limits enforced before sending | provider limits and observed throttling |
| Backpressure | queue depth per channel; outbox poller batch of 100; channel kill switch | queue growth under provider outage |
| Retry storms | bounded attempts, exponential back-off, DLQ, no reset of permanent failures | failure rates per provider |
| Retention cleanup | batched deletes by indexed creation time; partitioning only if measured necessary | table growth per month |
| Multi-instance | all scheduled work claims rows with `SKIP LOCKED` (existing pattern); no in-memory state that must be shared | instance count; cross-instance push only if SSE is chosen |

Expected first bottlenecks as the system grows (INFERENCE): unread-count polling on large inboxes (mitigated by the
partial index, capped count, retention); permission-based fan-out inside a business transaction (mitigated by the cap
and asynchronous expansion); provider rate limits (mitigated by per-channel workers and limits).

## 5. Maintainability: what each change requires

| Change | Code deployment | Configuration / secrets | Database setting (runtime) |
|---|---|---|---|
| Enable/disable an available channel | — | — | yes |
| Change routing, mandatory flag or default for an event type | — | — | yes |
| Add a new event type | yes (producer, resolver, templates, default routing) | — | optional override |
| Change recipient rules for an event type | yes (resolver) | — | — |
| Change template text | yes (first phases) | WhatsApp: provider template approval | later option |
| Adjust retry policy of a channel | — | yes (back-off, attempts) | — |
| Replace an SMS/WhatsApp provider | yes if no adapter exists for it | yes (provider, credentials) | — |
| Add a new channel | yes (adapter, store, worker, queue) | yes | then enable |
| Remove a channel | — (disable), later code removal | — | disable |
| Lower a rate/cost limit | — | — | yes |
| Raise a rate/cost ceiling | — | yes | — |

Business modules change only when a new event must be published; channel and provider changes never touch them.

## 6. Constraints that must be resolved before implementation

### 6.1 Flyway and the C-7 disposition (ND-12)
Persistent inbox, recipient, delivery and preference rows need tables. A derived feed over `email_messages` /
`generated_documents` has no read state, no per-recipient rows and would be discarded; it is not recommended.
- A notification migration would be V34+ (constitution II); with `target=32` it is silently skipped and
  `FlywayTargetGuardTest` fails.
- Raising the target to ≥ 34 in a working tree that contains the parked V33 would also apply V33 (forbidden today).
- Applying V34 to any database before the C-7 disposition means a later "keep C-7" decision must renumber the parked V33
  above it. No deployed database exists yet (RECORDED), so today that cost is limited to development databases.

Options for the owner:
- (a) Wait for P-01 (C-7 disposition); M2 starts afterwards.
- (b) Take the C-7 keep/retire decision earlier, then number and target normally.
- (c) Approve V34 now with a target and guard change, accepting that a kept V33 is renumbered later; local tests
  must not apply the parked V33 (it is present in this working tree).
- (d) Interim, migration-free slice: email notifications only, settings in `system_settings` (S1), `email_messages` as
  the delivery record, created only on successful conditional transitions. No inbox, no preferences, no consent; the
  hooks, routing and email adapter carry over to the full design.
No option is recommended over the owner's deferral; if the Notification Center is wanted before P-01, (b) gives the
cleanest result and (d) is the only option that needs no migration decision.

### 6.2 Constitution I: module dependencies (ND-11)
Any notification feature must know about producing modules or be known by them. Options:

| Option | New edges | Assessment |
|---|---|---|
| I-1 Producers call a notification API | `document` → `notification`, `email` → `notification`, … | couples high-risk modules to notifications; grows with every producer |
| I-2 Generic notification contract in `common` | none between features | violates "no feature types in `common`" (the contract is notification-specific) |
| I-3 Producers publish their own event records (in their own packages); `notification` is a leaf module that listens | `notification` → producers' event records, `security` (user identity, active, contact), `email` (`EmailService.queue`, status read), `settings` (`SystemSettingService`) | one direction, no cycle, nothing imports `notification`; producers learn nothing about notifications |

Recommendation: **I-3 as an explicit, narrow exception**: "the `notification` module may depend on the published event
records of producing modules and on the `security`, `email` and `settings` service APIs; no module may depend on
`notification`." It is the smallest exception that permits the feature, keeps the existing debt unchanged, and is
mechanically checkable (an architecture test asserting nothing imports `notification`). Not assumed approved; if
declined, see section 2.3.

### 6.3 Other constraints
- Document-engine hooks (constitution V) need owner confirmation (ND-17).
- Outbox hand-off for SMS/WhatsApp needs ND-13 and the Monitoring changes to `OutboxMessagePublisher` committed first.
- Webhooks need `SecurityConfig` changes after the Monitoring changes there are committed (ND-15).

## 7. Open owner decisions

**Essential before the first persistent phase (M2):**

| ID | Decision | Recommendation |
|---|---|---|
| ND-12 | Migration path while C-7 is undecided (section 6.1, options a–d) | owner's call; (b) cleanest, (d) migration-free interim |
| ND-11 | Constitution I exception for a leaf `notification` module (section 6.2) | I-3 |
| ND-17 | Publishing events from document-engine transitions; failure isolation (same transaction vs savepoint) | publish only after a successful conditional update; same transaction |
| ND-01 | Event catalogue for the first phase (which events, which text) | 1–3 events chosen by the owner |
| ND-02 | Recipient rules per event; in-app rows for disabled users | initiator only first |
| ND-09 | In-app delivery mechanism; frontend confirmation | polling first |

**Before M3 (settings, preferences, email):**

| ID | Decision | Recommendation |
|---|---|---|
| ND-03 | Availability configuration per channel; fail-startup rules | section 3.4 |
| ND-04 | Administrator settings storage (S1 / S2) and authority for cost-bearing channels | S1 unless a separate authority is required |
| ND-05 | Mandatory notifications; defaults; in-app as baseline | in-app baseline |
| ND-07 | Preference granularity (per event × channel, per category, per channel) | per event (or category) × channel |
| ND-08 | Email: sender mailbox, attribution, BR-015 for email, disabled recipients | reuse `EmailService.queue`; skip disabled recipients |

**Before M4 (SMS/WhatsApp):**

| ID | Decision | Recommendation |
|---|---|---|
| ND-13 | Outbox route registration without feature types in `common` | module-contributed routes, after Monitoring is committed |
| ND-14 | Provider selection per channel | none until requirements exist |
| ND-15 | Inbound provider webhooks | after Monitoring's `SecurityConfig` changes are committed |
| ND-18 | Contact-point verification and consent model (proof, withdrawal) | per channel, verified, auditable |

**Safely deferrable (a safe default exists; decide with the phase):**

| ID | Decision | Safe default until decided |
|---|---|---|
| ND-06 | Own-inbox access: ownership only, or also a permission | ownership only |
| ND-10 | Retention periods and purge | configurable; owner sets values before production |
| ND-16 | Flood policy: bulk aggregation, per-recipient caps, digests | one notification per bulk request; cap configurable |
| ND-19 | Locale and template management (code vs database-editable) | code templates, single locale |

## 8. Traceability of roadmap requirements

| Req | Covered by |
|---|---|
| R1 | RC-01 (Design B), section 6.2 |
| R2 | RC-02 (status dimensions), RC-03 |
| R3 | RC-05, RC-06; ND-03, ND-04, ND-05, ND-07 |
| R4 | RC-06, RC-07, RC-09; ND-02, ND-06 |
| R5 | RC-05, RC-11 |
| R6 | RC-03 (provider interfaces); plan.md section 4 |
| R7 | RC-04, RC-09, RC-11, section 4; ND-16 |
| R8 | RC-03 |
| R9 | plan.md section 4 |
| R10 | section 3.7; ND-14, ND-18 |
| R11 | plan.md M4 acceptance |

## 9. Status (2026-10-25, appended)
- Owner decision: the Notification Center is deferred; this proposal is kept unchanged; nothing is approved or
  implemented. RC-xx stay recommendations and ND-xx stay open.
- Section 1's baseline note (HEAD `eefc550` plus uncommitted Monitoring work) is historical: the Monitoring work is
  excluded from the proposed baseline, and the Flyway target pin is removed in the working tree (uncommitted), so a
  future Notification Center migration would be applied at application startup without a target review.
