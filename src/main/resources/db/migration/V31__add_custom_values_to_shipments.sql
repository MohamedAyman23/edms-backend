-- ============================================================
-- V31__add_custom_values_to_shipments.sql
--
-- Spec 011 (CV): a shipment's custom values, a JSON object of
-- string keys and string values (the same shape as
-- generated_documents.runtime_values) that seeds the runtime
-- values of the documents generated for the shipment.
-- Additive and nullable with no default, so no row is rewritten
-- (catalog-only change on PostgreSQL 16). No index: the column
-- is read together with its shipment row and never filtered.
-- ============================================================
ALTER TABLE shipments
    ADD COLUMN IF NOT EXISTS custom_values TEXT;
