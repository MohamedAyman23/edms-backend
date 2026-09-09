-- ============================================================
-- V5__add_order_permissions.sql
-- Adds order permissions and assigns them to roles.
-- ============================================================

SET search_path TO edms;

-- ==================== INSERT ORDER PERMISSIONS ====================
INSERT INTO permissions (id, name, description) VALUES
    (gen_random_uuid(), 'ORDER_READ', 'Can view orders'),
    (gen_random_uuid(), 'ORDER_CREATE', 'Can create orders'),
    (gen_random_uuid(), 'ORDER_UPDATE', 'Can update orders'),
    (gen_random_uuid(), 'ORDER_DELETE', 'Can delete orders'),
    (gen_random_uuid(), 'ORDER_VIEW_DELETED', 'Can view deleted orders'),
    (gen_random_uuid(), 'ORDER_PURGE', 'Can permanently purge orders')
ON CONFLICT (name) DO NOTHING;

-- ==================== ASSIGN TO ADMINISTRATOR (all) ====================
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'ADMINISTRATOR'
  AND p.name LIKE 'ORDER_%'
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );

-- ==================== ASSIGN TO SALES (READ, CREATE, UPDATE) ====================
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'SALES'
  AND p.name IN ('ORDER_READ', 'ORDER_CREATE', 'ORDER_UPDATE')
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );

-- ==================== ASSIGN TO DOCUMENTATION (READ) ====================
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'DOCUMENTATION'
  AND p.name = 'ORDER_READ'
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );

-- ==================== ASSIGN TO LOGISTICS (READ) ====================
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'LOGISTICS'
  AND p.name = 'ORDER_READ'
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );

-- ==================== ASSIGN TO FINANCE (READ) ====================
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'FINANCE'
  AND p.name = 'ORDER_READ'
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );

-- ==================== ASSIGN TO MANAGEMENT (READ) ====================
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'MANAGEMENT'
  AND p.name = 'ORDER_READ'
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );