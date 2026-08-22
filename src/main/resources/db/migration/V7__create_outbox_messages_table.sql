-- V7__create_outbox_messages_table.sql
-- Creates the table backing com.almanara.edms.common.outbox.entity.OutboxMessage.
-- This is the outbox implementation actually wired into
-- OutboxMessagePublisher/OutboxRepository. The outbox_events/processed_messages
-- tables from V5 are a separate, unused design — nothing in the codebase
-- references them.

CREATE TABLE IF NOT EXISTS outbox_messages (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    aggregate_id UUID NOT NULL,
    type         VARCHAR(255) NOT NULL,
    payload      TEXT NOT NULL,
    status       VARCHAR(255) NOT NULL DEFAULT 'PENDING',
    attempts     INTEGER NOT NULL DEFAULT 0,
    last_error   VARCHAR(255),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ,
    sent_at      TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_outbox_messages_status_created_at
    ON outbox_messages (status, created_at);

CREATE INDEX IF NOT EXISTS idx_outbox_messages_aggregate_id_type
    ON outbox_messages (aggregate_id, type);