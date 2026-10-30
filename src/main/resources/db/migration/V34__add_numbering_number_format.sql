-- ============================================================
-- V34__add_numbering_number_format.sql
--
-- Spec 015 (FR-N01, FR-N10c): the number format of a numbering
-- configuration. COMPACT is the format every existing
-- configuration already issues (prefix + suffix + period marker +
-- padded sequence), so existing rows keep issuing exactly the same
-- numbers. DASHED formats {code}-{period}-{sequence}.
-- Additive with a constant default: no row is rewritten
-- (catalog-only change on PostgreSQL 16).
-- Version 34, not 33: a parked file of version 33 exists outside
-- the migration path (constitution: number above every existing
-- version). Version 33 is intentionally left unused here.
-- ============================================================
ALTER TABLE numbering_configurations
    ADD COLUMN IF NOT EXISTS number_format VARCHAR(20) NOT NULL DEFAULT 'COMPACT';

ALTER TABLE numbering_configurations
    ADD CONSTRAINT chk_numbering_number_format CHECK (number_format IN ('COMPACT', 'DASHED'));

-- Backstop for the DASHED code rule: two DASHED configurations never share a code. Existing rows are COMPACT, so the
-- index starts empty. Cross-format overlaps are checked by the application (NumberingSchemeRules).
CREATE UNIQUE INDEX IF NOT EXISTS uk_numbering_dashed_code
    ON numbering_configurations (upper(prefix))
    WHERE number_format = 'DASHED';
