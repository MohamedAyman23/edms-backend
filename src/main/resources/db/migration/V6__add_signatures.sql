-- ============================================================
-- V6__add_signatures.sql
-- Signature Manager: signatures table, template_versions FK,
-- permissions, and role assignments.
-- ============================================================

SET search_path TO edms;

-- ==================== SIGNATURES ====================
CREATE TABLE signatures (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    label VARCHAR(100) NOT NULL,
    storage_key VARCHAR(500) NOT NULL,
    mime_type VARCHAR(50),
    file_size BIGINT,
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    owner_username VARCHAR(100) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100)
);

CREATE INDEX idx_signatures_owner ON signatures (owner_username);
CREATE INDEX idx_signatures_owner_active ON signatures (owner_username, is_active);
CREATE INDEX idx_signatures_active ON signatures (is_active);
CREATE INDEX idx_signatures_created_at ON signatures (created_at);

-- Enforce: at most one default signature per user.
CREATE UNIQUE INDEX uk_signatures_default_per_owner
    ON signatures (owner_username)
    WHERE is_default = TRUE AND is_active = TRUE;

-- ==================== TEMPLATE VERSION → SIGNATURE ====================
ALTER TABLE template_versions
    ADD COLUMN signature_id UUID REFERENCES signatures(id) ON DELETE SET NULL;

CREATE INDEX idx_template_versions_signature ON template_versions (signature_id);

-- ==================== PERMISSIONS ====================
INSERT INTO permissions (id, name, description) VALUES
    (gen_random_uuid(), 'SIGNATURE_READ',         'Can view signatures'),
    (gen_random_uuid(), 'SIGNATURE_CREATE',       'Can create signatures'),
    (gen_random_uuid(), 'SIGNATURE_UPDATE',       'Can update signatures'),
    (gen_random_uuid(), 'SIGNATURE_DELETE',       'Can delete signatures'),
    (gen_random_uuid(), 'SIGNATURE_VIEW_DELETED', 'Can view deleted signatures'),
    (gen_random_uuid(), 'SIGNATURE_PURGE',        'Can permanently purge signatures')
ON CONFLICT (name) DO NOTHING;

-- ADMINISTRATOR: all signature permissions
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'ADMINISTRATOR' AND p.name LIKE 'SIGNATURE_%'
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

-- DOCUMENTATION: full except purge
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'DOCUMENTATION'
    AND p.name IN ('SIGNATURE_READ', 'SIGNATURE_CREATE', 'SIGNATURE_UPDATE', 'SIGNATURE_DELETE')
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

-- SALES, LOGISTICS, FINANCE, MANAGEMENT: read-only
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name IN ('SALES', 'LOGISTICS', 'FINANCE', 'MANAGEMENT')
    AND p.name = 'SIGNATURE_READ'
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);