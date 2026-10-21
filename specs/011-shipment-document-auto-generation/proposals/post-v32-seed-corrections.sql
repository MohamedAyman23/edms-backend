-- =====================================================================================================================
-- PROPOSAL ONLY - NOT A MIGRATION. Prepared 2026-10-20 (Spec 011 decisions.md section 23, DL-11 and DL-16).
--
-- This file is deliberately outside src/main/resources/db/migration and is never on the Flyway classpath.
-- v1 is pinned at V32 (spring.flyway.target=32, decisions D-A) and FlywayTargetGuardTest fails the build for any
-- migration above V32 other than the parked V33. Adopting this proposal therefore needs, in order:
--   1. P-01: the disposition of the parked V33 (it decides the next free version number);
--   2. a reviewed change of the Flyway target and of FlywayTargetGuardTest;
--   3. OPDB-1 section B results for every non-disposable database (checks B1 and B4 show which roles it touches);
--   4. a test on a disposable database (V1 chain + this file) and the release approval.
-- It is never run by hand against a non-disposable database. The optional generated-document permissions are in
-- the separate file post-v32-generated-document-purge.sql (DL-12).
-- =====================================================================================================================

-- DL-11 (DOC-GAP-12): seeded MANAGEMENT holds AUDIT_READ, which HR onboarding may never grant, so it is not
-- HR-assignable in effect. Make the flag say so, but only while MANAGEMENT still holds AUDIT_READ: an administrator
-- who removed AUDIT_READ and kept the flag made a different, valid choice that this must not undo.
UPDATE roles
   SET hr_assignable = FALSE
 WHERE name = 'MANAGEMENT'
   AND hr_assignable = TRUE
   AND EXISTS (SELECT 1
                 FROM role_permissions rp
                 JOIN permissions p ON p.id = rp.permission_id
                WHERE rp.role_id = roles.id
                  AND p.name = 'AUDIT_READ');

-- DL-16 (DOC-GAP-07): the SALES description names quotations and sales contracts, which do not exist. Change it only
-- if it still has the seeded text (an administrator may have edited it).
UPDATE roles
   SET description = 'Sales operations: customers, orders, document generation'
 WHERE name = 'SALES'
   AND description = 'Sales operations: customers, quotations, sales contracts';
