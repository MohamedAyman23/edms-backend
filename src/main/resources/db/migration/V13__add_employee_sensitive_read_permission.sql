-- ============================================================
-- V13__add_employee_sensitive_read_permission.sql
--
-- Every role with EMPLOYEE_READ (SALES, LOGISTICS, FINANCE,
-- MANAGEMENT, DOCUMENTATION) received every employee's base
-- salary, national ID, bank name/account and social insurance
-- number in GET /employees and GET /employees/{id}.
--
-- EMPLOYEE_SENSITIVE_READ now gates those fields: without it
-- they are left out of employee responses, can't be searched
-- on, and can't be overwritten through PUT /employees/{id}.
--
-- Granted to ADMINISTRATOR only. Grant it to other roles (e.g.
-- FINANCE for payroll) from Roles & Permissions if needed.
-- ============================================================

SET search_path TO edms;

INSERT INTO permissions (id, name, description) VALUES
    (gen_random_uuid(), 'EMPLOYEE_SENSITIVE_READ',
     'Can view and edit employee salary, national ID, bank and social insurance details')
ON CONFLICT (name) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'ADMINISTRATOR'
    AND p.name = 'EMPLOYEE_SENSITIVE_READ'
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);
