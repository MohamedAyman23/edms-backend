-- ============================================================
-- V19__add_system_metrics_permission.sql
--
-- /actuator/prometheus and /actuator/info require
-- SYSTEM_METRICS_READ (SecurityConfig). Granted to
-- ADMINISTRATOR only; /actuator/health stays public.
-- ============================================================

SET search_path TO edms;

INSERT INTO permissions (id, name, description) VALUES
    (gen_random_uuid(), 'SYSTEM_METRICS_READ', 'Can read operational metrics and build info (actuator)')
ON CONFLICT (name) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'ADMINISTRATOR'
    AND p.name = 'SYSTEM_METRICS_READ'
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);
