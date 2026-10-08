-- ============================================================
-- V14__add_document_sync.sql
--
-- A generated document follows the records it selects
-- (synced = true). Unsyncing is one-way: the data it resolved
-- to at that moment is frozen into data_snapshot and the
-- document renders from the snapshot from then on.
-- ============================================================

SET search_path TO edms;

ALTER TABLE generated_documents
    ADD COLUMN synced BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN data_snapshot JSONB;
