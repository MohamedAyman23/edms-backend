# Implementation Plan: Reliable document generation completion and delivery (audit DOC-G1, DOC-G2 / OPS-03)

**Spec**: [spec.md](spec.md) | **Created**: 2026-10-04 | **Branch**: N/A (no branch created)

## Summary

Two independent fixes. DOC-G1: the worker may only complete a document that is still active and PROCESSING; any
other state ends the message quietly. DOC-G2: the outbox marks a message SENT only on a broker ack without return,
and a generation row that exhausts its attempts fails its (still PROCESSING, latest) document so it can be requeued.

## Assumption validation (against current code)

- Only `DocumentGenerationConsumer.process` calls `DocumentEngineService.generateDocument` in production
  (`generateDocumentAsync` has no callers), so requiring PROCESSING at persist time breaks no DRAFT caller.
- `GeneratedDocumentService.changeStatus` allows PROCESSING → CANCELLED and `delete` allows a PROCESSING document;
  `persistGeneratedFile` sets COMPLETED with no check; `FinancialDocumentService.recordFromGeneratedDocument` has no
  status/active check.
- `BaseEntity` has `@Version`: a cancel committed during the persist transaction makes the persist fail with an
  optimistic-lock conflict (retried; the retry's consumer pre-check sees CANCELLED and returns).
- `application.properties` sets `publisher-confirm-type=correlated` and `publisher-returns=true`, but
  `RabbitMQConfig.rabbitTemplate` (custom bean) sets no `mandatory`, and the outbox sends without `CorrelationData`.
- No scheduled job moves a PROCESSING document anywhere; `requeueForGeneration` accepts only DRAFT/FAILED.

## Technical Context

Java 21, Spring Boot 4.1, Spring AMQP (`RabbitTemplate`, `CorrelationData`), Hibernate 7, PostgreSQL 16.

## Constitution Check

- I Modular Boundaries: document engine + `common/outbox` + `common/config` only; outbox → document call goes
  through `GeneratedDocumentService.markGenerationFailed` (already public). PASS
- IV Concurrency: completion is a check under the existing optimistic lock; failure marking is idempotent
  (PROCESSING-only). PASS
- V Document Engine Safety: status changes follow the transition table (PROCESSING → COMPLETED / FAILED). PASS
- VI Testing: each batch adds tests that fail on the current code. PASS
- VII Minimal Change: no migration, no API, no new status. PASS

## Root cause

- DOC-G1: `DocumentGenerationTransactionService.persistGeneratedFile` reloads the document and sets COMPLETED without
  checking its current status or `active`; financial recording follows unconditionally.
- DOC-G2: `OutboxMessagePublisher.publishPendingMessages` treats a returned `convertAndSend` as delivered; delivery
  failures that do not throw are invisible, and an exhausted row never informs its document.

## Fix (implementation-ready)

### Batch 1 — DOC-G1 (complete only a PROCESSING document)

- `document/engine/exception/GenerationSupersededException.java` (new, unchecked): "document no longer generating".
- `DocumentGenerationTransactionService.persistGeneratedFile`: before changing anything, throw
  `GenerationSupersededException` unless `document.isActive()` and status is PROCESSING; `save` becomes
  `saveAndFlush` so a cancel committed during the persist fails the optimistic lock *before* the financial record
  (`REQUIRES_NEW`) commits (added during implementation: with `save` alone the race test leaks a financial row).
- `DocumentEngineService.generateDocument`: around `persistGeneratedFile`, catch `GenerationSupersededException`,
  delete the just-uploaded object best-effort when its key differs from the document's current storage key, rethrow.
- `DocumentGenerationConsumer.process`: catch `GenerationSupersededException` → log and return (ack; no FAILED, no
  retry, no DLQ).

### Batch 2 — DOC-G2 (confirmed delivery, failed document on exhausted delivery)

- `RabbitMQConfig.rabbitTemplate`: `template.setMandatory(true)` (returns are attached to `CorrelationData`).
- `OutboxMessagePublisher.publishPendingMessages`: send with a `CorrelationData(outboxId)`; wait on its future up
  to `app.outbox.confirm-timeout-ms` (default 5000, `@Value` → explicit constructor); SENT only when the confirm is
  an ack and `getReturned()` is null; otherwise `markAsFailed(id, reason)`. Interrupts restore the flag and fail the
  row.
- `OutboxMessagePublisher.retryFailedMessages`: before resetting, for each FAILED `DOCUMENT_GENERATION` row with
  `attempts >= MAX_OUTBOX_ATTEMPTS` that is the latest row of its aggregate and not yet handled, call
  `GeneratedDocumentService.markGenerationFailed(aggregateId, "Generation message could not be delivered: "
  + lastError)`. Idempotence without a migration: process only rows whose `attempts == MAX_OUTBOX_ATTEMPTS`, then
  `markAsFailed` once more (attempts becomes MAX + 1) so the row is handled once and still never reset.
- `retryFailedMessages` is no longer one `@Transactional` unit (added during implementation): an exception from
  `markGenerationFailed` inside a joined transaction would mark the whole job rollback-only. Each step commits on
  its own; a document that cannot be marked stays at the ceiling for the next run, a missing (soft-deleted) one is
  handled once. The DLQ listener's row correlation (P2) is not needed: a dead-lettered document is already FAILED,
  so its replays are ignored and never reach the ceiling.
- `OutboxRepository`: query for exhausted generation rows (`status = FAILED AND attempts = :max AND type = :type`)
  and a "latest row of aggregate" check (reuse `findByAggregateIdAndType`, ordered by `createdAt DESC`).

## Test strategy (regression coverage)

- Batch 1 — `DocumentGenerationCompletionGuardTest` (unit, mocks as in `DocumentEngineReplacedFileTest`):
  persist on CANCELLED / inactive / FAILED / COMPLETED → superseded, no save, no financial call; PROCESSING → saved
  COMPLETED + financial call; engine deletes the uploaded object only when its key differs; consumer acks without
  FAILED/retry on superseded. Postgres (`@Testcontainers(disabledWithoutDocker = true)`): cancel committed before
  persist → document stays CANCELLED, no `financial_documents` row.
- Batch 2 — `OutboxMessagePublisherConfirmTest` (unit, mocked `RabbitTemplate` completing the `CorrelationData`
  future): ack → SENT; nack → FAILED; returned → FAILED; timeout → FAILED; exhausted latest generation row →
  `markGenerationFailed` once, not on the next run; exhausted older row (newer row exists) → not called; non-
  generation rows untouched. Optional Testcontainers RabbitMQ test: unroutable publish → FAILED.
- Regression: `DocumentGenerationConsumerTest`, `DocumentGenerationRetryFlowTest`, `DocumentEngine*Test`,
  `DocumentGenerationControllerRequeueTest`, `GeneratedDocumentLifecycleTest`, `FinancialDocumentSummaryRefreshTest`,
  email publish tests touching `RabbitTemplate`.

## Verification per batch

1. Focused tests fail before the change (run against the current code first), pass after.
2. Regression set above; `mvn -DskipTests compile`; `git diff --check`.
3. Review diff: only the files listed; excluded working-tree changes untouched.

## Project Structure

```text
src/main/java/com/almanara/edms/
├── common/config/RabbitMQConfig.java                         # Batch 2
├── common/outbox/repository/OutboxRepository.java            # Batch 2
├── common/outbox/service/OutboxMessagePublisher.java         # Batch 2
└── document/engine/
    ├── exception/GenerationSupersededException.java          # Batch 1 (new)
    ├── messaging/DocumentGenerationConsumer.java             # Batch 1
    └── service/
        ├── DocumentEngineService.java                        # Batch 1
        └── DocumentGenerationTransactionService.java         # Batch 1
```
