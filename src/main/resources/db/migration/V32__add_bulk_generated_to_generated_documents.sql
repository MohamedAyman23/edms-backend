-- ============================================================
-- V32__add_bulk_generated_to_generated_documents.sql
--
-- Spec 011 (MARK): origin marker for a generated document.
-- True only when the bulk path created the document; it lets an
-- explicit retry refresh the snapshot of bulk documents without
-- touching hand-made ones. Server-owned: no request field sets it.
-- Additive with a constant default, so no row is rewritten
-- (catalog-only change on PostgreSQL 16). Existing documents
-- become false. No index: the column is read with its row and
-- never filtered.
-- ============================================================
ALTER TABLE generated_documents
    ADD COLUMN IF NOT EXISTS bulk_generated BOOLEAN NOT NULL DEFAULT FALSE;
