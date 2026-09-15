-- ============================================================
-- V7__grant_signature_trash_permissions.sql
--
-- The "view deleted" and "purge" endpoints are OWNER-SCOPED —
-- they only ever operate on the caller's own signatures, never
-- another user's (signatures are personal data). But the
-- permissions SIGNATURE_VIEW_DELETED and SIGNATURE_PURGE were
-- granted only to ADMINISTRATOR in V6, so a regular user who
-- can create a signature cannot manage their own trash.
--
-- This migration grants those two permissions to every role
-- that already has SIGNATURE_CREATE, so trash management is
-- consistent with create/edit/delete.
--
-- ADMINISTRATOR is excluded — it already has them from V6.
-- ============================================================

SET search_path TO edms;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name IN ('DOCUMENTATION', 'SALES', 'LOGISTICS', 'FINANCE', 'MANAGEMENT')
    AND p.name IN ('SIGNATURE_VIEW_DELETED', 'SIGNATURE_PURGE')
    AND EXISTS (
        -- Only grant to roles that can already create signatures.
        SELECT 1 FROM role_permissions rp2
        JOIN permissions p2 ON p2.id = rp2.permission_id
        WHERE rp2.role_id = r.id
            AND p2.name = 'SIGNATURE_CREATE'
    )
    AND NOT EXISTS (
        SELECT 1 FROM role_permissions rp
        WHERE rp.role_id = r.id
            AND rp.permission_id = p.id
    );