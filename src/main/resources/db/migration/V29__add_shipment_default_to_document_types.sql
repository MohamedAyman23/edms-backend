-- ============================================================
-- V29__add_shipment_default_to_document_types.sql
--
-- Spec 011 (DEF): marks the document types a shipment's bulk document
-- generation falls back to when no per-shipment selection is saved.
-- Additive: a constant default, so existing rows become false and no
-- row is rewritten (catalog-only change on PostgreSQL 16). No index:
-- the set is at most 50 rows and is read whole.
-- ============================================================
ALTER TABLE document_types
    ADD COLUMN IF NOT EXISTS shipment_default BOOLEAN NOT NULL DEFAULT FALSE;
