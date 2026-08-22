-- ============================================================
-- V5__document_generation_async.sql
-- Adds async document generation support:
--   - generation_status tracking on generated_documents
--     (separate from the existing approval-workflow `status` column —
--      these are orthogonal state machines)
--   - outbox_events: transactional outbox so "flip to QUEUED" and
--     "will publish to RabbitMQ" are the same DB fact
--   - processed_messages: consumer-side idempotency guard against
--     RabbitMQ's at-least-once redelivery
-- ============================================================

-- ==================== GENERATION STATUS TRACKING ====================

ALTER TABLE generated_documents
    ADD COLUMN IF NOT EXISTS generation_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN IF NOT EXISTS generation_attempts INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS generation_error VARCHAR(1000);

CREATE INDEX IF NOT EXISTS idx_generated_docs_generation_status
    ON generated_documents (generation_status);

-- Helps a future reconciliation job find documents stuck in
-- QUEUED/GENERATING past a reasonable timeout (e.g. worker crashed
-- mid-flight without a chance to nack/retry).
CREATE INDEX IF NOT EXISTS idx_generated_docs_generation_status_updated
    ON generated_documents (generation_status, updated_at);

-- ==================== TRANSACTIONAL OUTBOX ====================

CREATE TABLE IF NOT EXISTS outbox_events (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    message_id    UUID NOT NULL UNIQUE,
    document_id   UUID NOT NULL,
    format        VARCHAR(20) NOT NULL,
    published     BOOLEAN NOT NULL DEFAULT FALSE,
    published_at  TIMESTAMPTZ,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Partial index: this table is only ever queried for unpublished rows,
-- and rows are expected to stay in that state for milliseconds under
-- normal operation. Keeps the poller's query cheap even as the table
-- grows (consider a retention/cleanup job for published rows later).
CREATE INDEX IF NOT EXISTS idx_outbox_events_unpublished
    ON outbox_events (created_at)
    WHERE published = FALSE;

-- ==================== CONSUMER IDEMPOTENCY ====================

CREATE TABLE IF NOT EXISTS processed_messages (
    message_id   UUID PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- For a periodic cleanup job (this table only needs to remember
-- messages for as long as RabbitMQ could plausibly redeliver one,
-- e.g. purge rows older than 7 days).
CREATE INDEX IF NOT EXISTS idx_processed_messages_processed_at
    ON processed_messages (processed_at);