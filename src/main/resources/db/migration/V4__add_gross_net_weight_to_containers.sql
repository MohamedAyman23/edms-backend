-- ============================================================
-- V4__add_gross_net_weight_to_containers.sql
-- ============================================================
ALTER TABLE containers ADD COLUMN gross_weight_kg NUMERIC(12,2);
ALTER TABLE containers ADD COLUMN net_weight_kg NUMERIC(12,2);
ALTER TABLE containers DROP COLUMN IF EXISTS weight_kg;

COMMENT ON COLUMN containers.gross_weight_kg IS 'Gross weight in kilograms (total including packaging)';
COMMENT ON COLUMN containers.net_weight_kg IS 'Net weight in kilograms (cargo only)';
COMMENT ON COLUMN containers.volume_cbm IS 'Volume in cubic meters';