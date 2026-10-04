# Feature Specification: Reliable document generation completion and delivery (audit DOC-G1, DOC-G2 / OPS-03)

**Feature Branch**: N/A (no branch created)

**Created**: 2026-10-04

**Status**: Draft

**Input**: Document module core-flow audit (API → numbering → template → selection → fetch → render → outbox/RabbitMQ →
storage → status → download). Only the two verified High findings are specified here; other verified findings are
listed under Scope and are not part of this feature.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - A cancelled or deleted document is never completed by a late generation (Priority: P1)

A user cancels (or deletes) a document while its generation is running. When the worker finishes, the document must
stay cancelled (or deleted): it is not marked COMPLETED, its version and file are not replaced, and no financial
record is created for it.

**Why this priority**: today the worker sets COMPLETED unconditionally, which bypasses the status transition rules
(CANCELLED is terminal) and records an invoice/payslip amount in finance for a document the user cancelled.

**Independent Test**: start a generation for a PROCESSING document, change it to CANCELLED (or soft-delete it)
before the worker persists the result, then let the worker finish.

**Acceptance Scenarios**:

1. **Given** a PROCESSING document that is CANCELLED before the worker persists its file, **When** the worker
   finishes rendering, **Then** the document stays CANCELLED with its previous file fields and version, no financial
   document is recorded, and the message is acknowledged without retries or DLQ.
2. **Given** a PROCESSING document soft-deleted during generation, **When** the worker finishes, **Then** the
   document is not modified and no financial document is recorded.
3. **Given** a PROCESSING document that stays PROCESSING, **When** the worker finishes, **Then** it is COMPLETED
   exactly as today (file fields, version bump, financial recording for financial types).
4. **Given** the cancellation commits while the worker's persist transaction is running, **When** both finish,
   **Then** exactly one of them wins (never COMPLETED after a committed CANCELLED), with no lost update.

### User Story 2 - A generation request is never silently lost (Priority: P1)

A document moved to PROCESSING and queued must either reach the generation queue or end in FAILED, so the user can
requeue it. It must never stay PROCESSING forever because the broker did not accept the message.

**Why this priority**: the outbox marks a message SENT as soon as `convertAndSend` returns, without broker
confirmation or a returned-message check. A message dropped by the broker (unroutable, nack, connection lost during
publish) leaves the document PROCESSING with no detection; requeue accepts only DRAFT/FAILED, so the only exit is
CANCELLED, which loses the document number.

**Independent Test**: publish an outbox row against a broker that nacks, returns (unroutable) or never confirms.

**Acceptance Scenarios**:

1. **Given** a PENDING outbox row, **When** the broker confirms the publish (ack, not returned), **Then** the row
   becomes SENT.
2. **Given** a PENDING outbox row, **When** the broker nacks it, returns it as unroutable, or does not confirm
   within the configured timeout, **Then** the row becomes FAILED with the reason and is retried by the existing
   FAILED → PENDING retry (attempt ceiling unchanged).
3. **Given** a DOCUMENT_GENERATION row that has reached the attempt ceiling, **When** the retry job runs, **Then**
   its document, if still PROCESSING and if this row is the document's latest generation row, becomes FAILED with
   the delivery error (so it can be requeued), exactly once.
4. **Given** a document that was requeued after an older row failed, **When** the older row reaches the ceiling,
   **Then** the newer in-flight generation is not affected.

### Edge Cases

- A duplicate delivery of the same message after the document was completed or cancelled keeps today's behavior
  (consumer pre-check ignores it).
- The rendered file was already uploaded when the worker finds the document no longer PROCESSING: the uploaded object
  is removed only when its key differs from the document's current storage key (never the document's own file).
- An optimistic-lock conflict while persisting is retried by the existing retry; the retry's consumer pre-check then
  sees the new status and acknowledges.
- Email publishing (`EmailSendController`) shares the RabbitTemplate; enabling `mandatory` must not change its
  behavior beyond logging returned messages.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: Persisting a generated file MUST complete the document only when it is active and PROCESSING (the
  allowed PROCESSING → COMPLETED transition); otherwise it MUST change nothing and report "no longer generating".
- **FR-002**: "No longer generating" at persist time MUST be a final outcome for the message: acknowledged, not
  retried, not dead-lettered, and the document's status not changed to FAILED.
- **FR-003**: Financial recording MUST happen only after a successful completion (FR-001).
- **FR-004**: The outbox MUST mark a message SENT only after a positive broker confirmation for that message and no
  return; nack, return or confirmation timeout MUST mark it FAILED with the reason.
- **FR-005**: A DOCUMENT_GENERATION outbox row that exhausts its publish attempts MUST move its document from
  PROCESSING to FAILED (with the delivery error) when it is the document's latest generation row; other documents
  and newer requeues MUST NOT be affected.
- **FR-006**: Existing behavior for successful generations, permanent failures, retry exhaustion, requeue, numbering
  and rendering MUST remain unchanged.

### Key Entities

- **GeneratedDocument**: status (PROCESSING/COMPLETED/CANCELLED/FAILED), `active`, `@Version`.
- **OutboxMessage**: status (PENDING/SENT/FAILED), attempts, lastError, aggregateId.
- **FinancialDocument**: one per completed financial document.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In tests, a document cancelled or soft-deleted during generation is never COMPLETED and never gets a
  financial record (0 occurrences).
- **SC-002**: In tests, a nacked, returned or unconfirmed publish never results in a SENT outbox row.
- **SC-003**: In tests, a generation row that exhausts delivery attempts leaves its document FAILED (requeueable),
  not PROCESSING.
- **SC-004**: All existing document-engine, consumer, requeue and lifecycle tests stay green.

## Assumptions and Scope

- **Confirmed (code-verified) and in scope**: DOC-G1 (`DocumentGenerationTransactionService.persistGeneratedFile`
  completes without a status check), DOC-G2 / audit OPS-03 (`OutboxMessagePublisher.publishPendingMessages` marks
  SENT without confirmation; no recovery from PROCESSING after delivery failure).
- **Verified, out of scope here (P2/P3, separate follow-up)**: DLQ listener marks the newest outbox row instead of
  the dead-lettered message's `outboxId`; selection create/update/delete/replace has no document-status gate;
  presigned-URL expiry is unbounded (up to the 7-day SigV4 maximum; out-of-range values become 500); a format
  mismatch inside `generateDocument` is retried instead of failing permanently.
- **Not covered (future improvement, not a confirmed bug)**: a broker that loses a message after confirming it; a
  general stale-PROCESSING sweeper; orphan-object cleanup.
- No migration, no API change, no change to numbering, templates, selections, rendering or M1 relation support.
