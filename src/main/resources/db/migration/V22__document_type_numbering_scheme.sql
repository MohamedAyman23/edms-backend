-- ============================================================
-- V22__document_type_numbering_scheme.sql
--
-- The numbering scheme (prefix, suffix, padding, first number,
-- reset policy) becomes a property of the document type, together
-- with an optional default template. numbering_configurations
-- keeps the counter (current_sequence / sequence_period) and a
-- mirror of the scheme, refreshed from the document type under the
-- row lock on every allocation.
-- ============================================================

SET search_path TO edms;

ALTER TABLE document_types
    ADD COLUMN numbering_prefix VARCHAR(10),
    ADD COLUMN numbering_suffix VARCHAR(10),
    ADD COLUMN numbering_padding INTEGER NOT NULL DEFAULT 6,
    ADD COLUMN numbering_sequence_start BIGINT NOT NULL DEFAULT 1,
    ADD COLUMN reset_policy VARCHAR(20) NOT NULL DEFAULT 'NEVER',
    ADD COLUMN default_template_id UUID REFERENCES templates(id) ON DELETE SET NULL,
    ADD CONSTRAINT chk_document_types_reset_policy CHECK (reset_policy IN ('NEVER', 'YEARLY', 'MONTHLY')),
    ADD CONSTRAINT chk_document_types_numbering_padding CHECK (numbering_padding BETWEEN 1 AND 20),
    ADD CONSTRAINT chk_document_types_numbering_start CHECK (numbering_sequence_start >= 1);

-- Existing series keep working: copy each type's current configuration onto the type.
UPDATE document_types dt
SET numbering_prefix = nc.prefix,
    numbering_suffix = nullif(trim(nc.suffix), ''),
    numbering_padding = least(greatest(nc.padding, 1), 20),
    numbering_sequence_start = greatest(nc.sequence_start, 1),
    reset_policy = nc.reset_policy
FROM numbering_configurations nc
WHERE nc.document_type_id = dt.id
  AND nc.is_active;
