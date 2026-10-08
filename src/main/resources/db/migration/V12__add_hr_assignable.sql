-- ==========================================================
-- Migration: V12__add_hr_assignable.sql
-- Description: Adds a new column to the roles table to indicate
--              whether a role can be assigned by HR. This allows for
--              better control over role assignments in the HR context.
-- ==========================================================

ALTER TABLE roles
ADD COLUMN hr_assignable BOOLEAN NOT NULL DEFAULT FALSE;
-- Opt in the operational roles that were previously trusted by name.
UPDATE roles
SET hr_assignable = TRUE
WHERE name IN (
        'SALES',
        'DOCUMENTATION',
        'LOGISTICS',
        'FINANCE',
        'MANAGEMENT'
    );
-- Explicitly keep privileged roles off (defensive — default is already false).
UPDATE roles
SET hr_assignable = FALSE
WHERE name IN ('ADMINISTRATOR', 'AUDITOR', 'SUPER_ADMIN');