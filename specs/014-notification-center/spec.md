# Feature: Notification Center (roadmap milestone 3.1 — ARCHITECTURE PROPOSAL, documentation only)

**Status update (2026-10-25):** DEFERRED — not part of the current version (Spec 011 §31 BC-D7). Proposal kept for a future developer; nothing implemented.

**Status (2026-10-22, revised the same day after an architecture review)**: PROPOSAL FOR OWNER REVIEW. Nothing in this
folder is approved or implemented. It fixes no endpoint path, DTO, table schema, permission name, migration number or
provider. Architecture comparison, recommendations and open decisions: [decisions.md](decisions.md). Phases,
acceptance criteria and verification: [plan.md](plan.md).

**Baseline**: committed HEAD `eefc550` on `main`. The working tree also holds uncommitted Monitoring 2.2 work (Spec 013)
and the parked C-7 / V33 files (Spec 011 DEC-10, Spec 012); this proposal depends on neither.

## Labels

- **VERIFIED** — read in committed code or files at HEAD `eefc550` on 2026-10-22 (`git show HEAD:` / `git grep HEAD`),
  within the stated limits. No test, build, database, provider or runtime check was run.
- **RECORDED** — stated in a repository document or an owner decision given in conversation; not revalidated here.
- **INFERENCE** — reasoned proposal or recommendation. Not an approved requirement.
- **OPEN DECISION** — needs the owner; identifiers `ND-xx` in [decisions.md](decisions.md) section 7.
- **UNVERIFIED-ENV** — can only be verified in a configured environment (provider accounts, live delivery, production
  sizing).

## 1. Problem

EDMS has no notification capability (VERIFIED: no `notif*` file under `src/main/java` at HEAD other than
`notifyparty/`, the bill-of-lading notify party). Users learn about asynchronous outcomes (document generation, bulk
generation, email delivery) only by checking the affected record. The owner's product direction (RECORDED, conversation
2026-10-22) is a Notification Center with selectable channels (in-app, email, SMS, WhatsApp, more later) whose channels
and routing an authorized administrator can eventually configure.

## 2. Goals and non-goals

Goals (INFERENCE, derived from roadmap §4.3 and the owner direction):
- G1. One notification core, independent of channels and providers.
- G2. In-app notifications and email first; SMS, WhatsApp and later channels added without changing the core or the
  producing modules.
- G3. Administrator control over available channels and routing; per-user preferences within that policy.
- G4. Existing email delivery, outbox and worker behavior unchanged.
- G5. Durable state and recovery for every external delivery; creation, queueing, provider acceptance, delivery
  confirmation and read state recorded as separate facts.

Non-goals of this proposal and of the first implementation phases:
- Choosing an SMS or WhatsApp provider, or adding any dependency, broker, scheduler or service.
- Real-time push (SSE/WebSocket) before the frontend architecture is confirmed (ND-09).
- Changing the legacy email path (`EmailSendController`, `EmailQueueListener`, `GraphEmailService`).
- Tenant scoping (constitution III: no speculative tenancy; SaaS design is milestone 6.0 — implications recorded in
  decisions.md section 3.8 only).
- Any dependency on uncommitted Monitoring 2.2 code or metrics (`OutboxMetrics` is untracked).
- Any change to migrations, `spring.flyway.target`, the C-7 / V33 files, the roadmap, or Specs 011/012/013.

## 3. Requirements

### 3.1 Recorded requirements (roadmap §4.3, RECORDED; the roadmap file is untracked in the working tree)

| ID | Requirement |
|---|---|
| R1 | Separate notification intent and domain logic from channel-specific providers |
| R2 | A consistent channel/provider abstraction and a clear delivery status model |
| R3 | Channel selection through documented configuration and/or a user-preference model that fits the architecture |
| R4 | Respect recipient preferences, authorization and channel availability |
| R5 | Credentials only in deployment secrets or environment configuration |
| R6 | Providers replaceable and testable without live delivery in unit tests |
| R7 | Idempotency, duplicate sends, timeouts, retry limits, rate limiting, failure recovery, auditability, sensitive content |
| R8 | Existing email delivery and outbox/worker behavior unchanged |
| R9 | Tests for channel selection, delivery state, failure handling, retries, authorization and edge cases |
| R10 | SMS and WhatsApp: verify provider/API, account prerequisites, consent, opt-in/template rules and cost before choosing |
| R11 | Real SMS or WhatsApp delivery is not claimed until a provider is configured and an authorized integration test proves it |

Constitution invariants that apply (RECORDED, `.specify/memory/constitution.md` v1.0.0): no new cross-module
dependencies and no feature types in `common` (I — see decisions.md section 6.2 and ND-11); schema only through new
migrations numbered above every existing version including untracked files (II — section 6.1 and ND-12); every endpoint
authorized, user-owned data ownership-checked, no secret defaults, missing secret fails startup (III); injected
`Clock`, atomic counters, serialized check-then-act (IV); generation status transitions follow the allowed transitions
(V — ND-17); minimal change, no speculative architecture (VII).

### 3.2 Proposed functional requirements (INFERENCE — become requirements only when the owner approves them)

| ID | Proposed requirement | Depends on |
|---|---|---|
| FR-01 | A business event produces at most one notification per recipient (deterministic key, unique constraint) | ND-17 |
| FR-02 | Each recipient sees only their own in-app notifications; another user's notification id answers 404 | ND-06 |
| FR-03 | In-app list is keyset-paged, newest first, with a capped unread count; one or all notifications can be marked read | ND-09 |
| FR-04 | A notification carries a reference to its business record and approved non-sensitive text only; opening the record goes through that record's existing authorization | — |
| FR-05 | Each external channel delivery has its own status, attempts and terminal state; one channel's failure does not affect another channel or the inbox | — |
| FR-06 | Notification creation, queueing, provider acceptance, delivery confirmation and read state are stored as separate facts; no combined status | — |
| FR-07 | Effective channels = available (deployment) ∧ enabled (administrator) ∧ routed for the event type ∧ (mandatory ∨ preference allows) ∧ contact point and consent present ∧ recipient active ∧ within limits; each excluded channel is recorded SKIPPED with a reason | ND-03, ND-04, ND-05, ND-07, ND-18 |
| FR-08 | A channel without a configured provider cannot be enabled; enabling or disabling a channel needs no deployment | ND-03, ND-04 |
| FR-09 | Administrator settings changes are authorized and audited | ND-04 |
| FR-10 | Notifications are retained for configured periods and purged in batches | ND-10 |
| FR-11 | Email notifications use the existing `EmailService.queue` path; email worker, store, recoverer and sender are unchanged | ND-08 |
| FR-12 | An authorized administrator can re-drive a FAILED external delivery; ACCEPTED/DELIVERED ones cannot be re-sent | ND-04 |

The **notification event catalogue** (which business events notify whom) is not established (OPEN DECISION ND-01).
Candidates such as "document generation failed", "bulk generation finished" or "email delivery failed" are examples for
discussion only.

## 4. Recommended architecture (summary; INFERENCE, not approved)

Design B in decisions.md section 2: producing modules publish their own in-process events; a leaf `notification`
module records the notification, its recipients and per-channel deliveries in the producing transaction; external
sending is asynchronous on existing infrastructure (email through the unchanged email pipeline; later channels through
the existing outbox and the email worker pattern). Compared with direct dispatch (A) and broker-centric events (C) in
decisions.md section 2.2.

## 5. Scope by phase (detail in [plan.md](plan.md))

| Phase | Content | Gate |
|---|---|---|
| M1 (this) | Architecture proposal: these three files | owner review |
| M2-alt (optional) | Migration-free interim: email notifications only (decisions.md section 6.1 option d) | ND-12 = (d); ND-01, ND-02, ND-08, ND-11, ND-17 |
| M2 | Notification core and in-app inbox (persistence) | ND-01, ND-02, ND-09, ND-11, ND-17, **ND-12 (migration / C-7)** |
| M3 | Administrator settings, user preferences, email channel | M2; ND-03, ND-04, ND-05, ND-07, ND-08 |
| M4 | SMS and WhatsApp, one provider at a time | M3; ND-13, ND-14, ND-15, ND-18 |

## 6. Acceptance criteria

### 6.1 Milestone 1 (this proposal)

- AC-M1-1. Each of R1–R11 maps to a design element or an open decision (decisions.md section 8).
- AC-M1-2. At least two designs are compared on performance, complexity, operations, channel changes, reliability,
  architectural fit, migration risk and SaaS suitability, with one recommendation, its disadvantages and the evidence
  that would change it (decisions.md section 2).
- AC-M1-3. Reused and separate components are named with file paths verified at HEAD; every touch point is listed with
  its working-tree state (decisions.md sections 1.4, 3.2).
- AC-M1-4. The migration dependency on the C-7 disposition and the constitution I implications are stated with options
  (decisions.md section 6).
- AC-M1-5. Recommendations, recorded requirements and open decisions are labelled distinctly; open decisions are split
  into essential and safely deferrable; no candidate event is presented as a requirement.
- AC-M1-6. Only `specs/014-notification-center/{spec,decisions,plan}.md` are created or changed.

### 6.2 Later phases

Proposed, measurable criteria per phase are in [plan.md](plan.md) section 3; they are finalized when each phase is
approved.

## 7. Unresolved questions

All open owner decisions are in [decisions.md](decisions.md) section 7 (ND-01..ND-19), split into essential before M2,
before M3, before M4, and safely deferrable with a stated default.
