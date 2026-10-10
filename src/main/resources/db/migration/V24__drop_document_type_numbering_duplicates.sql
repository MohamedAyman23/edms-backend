-- ============================================================
-- V24__drop_document_type_numbering_duplicates.sql
--
-- Spec 010 (D2, D3): numbering_configurations is the only numbering
-- store. The application no longer maps, reads or writes the scheme
-- columns V22 added to document_types, so drop them and their checks.
-- Reconciliation: numbering_configurations wins; the document_types
-- copies are discarded and nothing is copied back. default_template_id
-- (also from V22) stays: it is independent of numbering (D4).
-- IF EXISTS keeps this safe on every database that applied V22.
-- V22 itself is never edited.
-- ============================================================

SET search_path TO edms;

ALTER TABLE document_types
    DROP CONSTRAINT IF EXISTS chk_document_types_reset_policy,
    DROP CONSTRAINT IF EXISTS chk_document_types_numbering_padding,
    DROP CONSTRAINT IF EXISTS chk_document_types_numbering_start,
    DROP COLUMN IF EXISTS numbering_prefix,
    DROP COLUMN IF EXISTS numbering_suffix,
    DROP COLUMN IF EXISTS numbering_padding,
    DROP COLUMN IF EXISTS numbering_sequence_start,
    DROP COLUMN IF EXISTS reset_policy;
