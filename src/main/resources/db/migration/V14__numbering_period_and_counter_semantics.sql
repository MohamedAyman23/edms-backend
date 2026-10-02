-- ============================================================
-- V14__numbering_period_and_counter_semantics.sql
--
-- 1. current_sequence now means "last number issued". The old code
--    incremented the counter and then formatted counter + 1, so the
--    last issued number of every used configuration is
--    current_sequence + 1. Move the counter onto that value so the
--    next number can never repeat an issued one.
-- 2. Add current_period, the YEARLY ('YYYY') / MONTHLY ('YYYY-MM')
--    period the counter belongs to. Configurations already in use are
--    stamped with the current period (business time zone
--    Africa/Cairo, the default of app.numbering.zone) so the first
--    number after deploy continues the count instead of resetting and
--    colliding with numbers already issued this period.
-- ============================================================

ALTER TABLE numbering_configurations ADD COLUMN current_period VARCHAR(7);

UPDATE numbering_configurations
SET current_sequence = current_sequence + 1
WHERE current_sequence > 0;

UPDATE numbering_configurations
SET current_period = to_char(now() AT TIME ZONE 'Africa/Cairo', 'YYYY')
WHERE reset_policy = 'YEARLY' AND current_sequence > 0;

UPDATE numbering_configurations
SET current_period = to_char(now() AT TIME ZONE 'Africa/Cairo', 'YYYY-MM')
WHERE reset_policy = 'MONTHLY' AND current_sequence > 0;
