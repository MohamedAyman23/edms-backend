-- =====================================================================================================================
-- OPTIONAL PROPOSAL ONLY - NOT A MIGRATION. Prepared 2026-10-20 (Spec 011 decisions.md section 23, DL-12).
--
-- v1 keeps the deleted list and purge of generated documents closed (403 for everyone). Use this file only if a
-- later decision wants them, under the same conditions as post-v32-seed-corrections.sql (P-01, a reviewed Flyway
-- target and guard, OPDB-1 check B5, a disposable-database test, release approval). Never run by hand against a
-- non-disposable database. Purge permanently removes an export document record, so the permissions go to
-- ADMINISTRATOR only, like every other *_PURGE / *_VIEW_DELETED permission of the seed.
-- =====================================================================================================================

-- Abort if either name already exists in any state: a permission created or renamed at runtime with one of these
-- names (check B5) needs a decision first; this file must not link roles to it or leave other holders in place.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM permissions WHERE name IN ('DOCUMENT_VIEW_DELETED', 'DOCUMENT_PURGE')) THEN
        RAISE EXCEPTION 'DOCUMENT_VIEW_DELETED or DOCUMENT_PURGE already exists; resolve it before applying DL-12';
    END IF;
END $$;

INSERT INTO permissions (id, name, description) VALUES
    (gen_random_uuid(), 'DOCUMENT_VIEW_DELETED', 'Can view deleted generated documents'),
    (gen_random_uuid(), 'DOCUMENT_PURGE', 'Can permanently purge generated documents');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
  FROM roles r, permissions p
 WHERE r.name = 'ADMINISTRATOR'
   AND p.name IN ('DOCUMENT_VIEW_DELETED', 'DOCUMENT_PURGE');
