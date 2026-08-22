-- V8__optimize_outbox_pending_index.sql
-- Replaces the general-purpose (status, created_at) index from V7 with a
-- partial index scoped to PENDING rows only.
--
-- Why: findAndLockPendingMessages() (OutboxRepository) only ever queries
-- WHERE status = 'PENDING'. The V7 index still indexes every SENT/FAILED
-- row forever, so it keeps growing indefinitely even though the poller
-- never looks at those rows through this index. A partial index only
-- contains PENDING rows, so its size stays proportional to the current
-- backlog rather than total historical volume - critical once
-- purgeSentMessages() (OutboxMessagePublisher) starts deleting old SENT
-- rows, since a full index doesn't shrink back down the same way.

DROP INDEX IF EXISTS idx_outbox_messages_status_created_at;

CREATE INDEX IF NOT EXISTS idx_outbox_messages_pending_created_at
    ON outbox_messages (created_at)
    WHERE status = 'PENDING';