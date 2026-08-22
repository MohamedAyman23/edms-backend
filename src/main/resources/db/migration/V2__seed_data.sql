-- ============================================================
-- V2__seed_data.sql
-- ALL SEED DATA INSERTS (Permissions, Roles, and Role Links)
-- ============================================================

-- 1. Seed Default Permissions
INSERT INTO permissions (id, name, description) VALUES
    (gen_random_uuid(), 'USER_READ', 'Can view users'),
    (gen_random_uuid(), 'USER_CREATE', 'Can create users'),
    (gen_random_uuid(), 'USER_UPDATE', 'Can update users'),
    (gen_random_uuid(), 'USER_DELETE', 'Can delete users'),
    (gen_random_uuid(), 'ROLE_READ', 'Can view roles'),
    (gen_random_uuid(), 'ROLE_CREATE', 'Can create roles'),
    (gen_random_uuid(), 'ROLE_UPDATE', 'Can update roles'),
    (gen_random_uuid(), 'ROLE_DELETE', 'Can delete roles'),
    (gen_random_uuid(), 'CUSTOMER_READ', 'Can view customers'),
    (gen_random_uuid(), 'CUSTOMER_CREATE', 'Can create customers'),
    (gen_random_uuid(), 'CUSTOMER_UPDATE', 'Can update customers'),
    (gen_random_uuid(), 'CUSTOMER_DELETE', 'Can delete customers'),
    (gen_random_uuid(), 'PRODUCT_READ', 'Can view products'),
    (gen_random_uuid(), 'PRODUCT_CREATE', 'Can create products'),
    (gen_random_uuid(), 'PRODUCT_UPDATE', 'Can update products'),
    (gen_random_uuid(), 'PRODUCT_DELETE', 'Can delete products'),
    (gen_random_uuid(), 'SUPPLIER_READ', 'Can view suppliers'),
    (gen_random_uuid(), 'SUPPLIER_CREATE', 'Can create suppliers'),
    (gen_random_uuid(), 'SUPPLIER_UPDATE', 'Can update suppliers'),
    (gen_random_uuid(), 'SUPPLIER_DELETE', 'Can delete suppliers'),
    (gen_random_uuid(), 'COMPANY_READ', 'Can view company info'),
    (gen_random_uuid(), 'COMPANY_CREATE', 'Can create company info'),
    (gen_random_uuid(), 'COMPANY_UPDATE', 'Can update company info'),
    (gen_random_uuid(), 'COMPANY_DELETE', 'Can delete company info'),
    (gen_random_uuid(), 'DOCUMENT_READ', 'Can view documents'),
    (gen_random_uuid(), 'DOCUMENT_CREATE', 'Can create documents'),
    (gen_random_uuid(), 'DOCUMENT_UPDATE', 'Can update documents'),
    (gen_random_uuid(), 'DOCUMENT_DELETE', 'Can delete documents'),
    (gen_random_uuid(), 'DOCUMENT_GENERATE', 'Can generate documents'),
    (gen_random_uuid(), 'DOCUMENT_DOWNLOAD', 'Can download documents'),
    (gen_random_uuid(), 'TEMPLATE_READ', 'Can view templates'),
    (gen_random_uuid(), 'TEMPLATE_CREATE', 'Can create templates'),
    (gen_random_uuid(), 'TEMPLATE_UPDATE', 'Can update templates'),
    (gen_random_uuid(), 'TEMPLATE_DELETE', 'Can delete templates'),
    (gen_random_uuid(), 'FILE_UPLOAD', 'Can upload files'),
    (gen_random_uuid(), 'FILE_READ', 'Can read files'),
    (gen_random_uuid(), 'FILE_DELETE', 'Can delete files'),
    (gen_random_uuid(), 'EMAIL_SEND', 'Can send emails'),
    (gen_random_uuid(), 'SHIPMENT_READ', 'Can view shipments'),
    (gen_random_uuid(), 'SHIPMENT_CREATE', 'Can create shipments'),
    (gen_random_uuid(), 'SHIPMENT_UPDATE', 'Can update shipments'),
    (gen_random_uuid(), 'SHIPMENT_DELETE', 'Can delete shipments'),
    (gen_random_uuid(), 'AUDIT_READ', 'Can view audit logs'),
    (gen_random_uuid(), 'REPORT_READ', 'Can view reports'),
    (gen_random_uuid(), 'SETTINGS_READ', 'Can view system settings'),
    (gen_random_uuid(), 'SETTINGS_UPDATE', 'Can update system settings'),
    (gen_random_uuid(), 'SETTINGS_DELETE', 'Can delete system settings');

-- 2. Seed Default Roles
INSERT INTO roles (id, name, description) VALUES
    (gen_random_uuid(), 'ADMINISTRATOR', 'Full system access'),
    (gen_random_uuid(), 'SALES', 'Sales operations: customers, quotations, sales contracts'),
    (gen_random_uuid(), 'DOCUMENTATION', 'Document management, generation, templates'),
    (gen_random_uuid(), 'LOGISTICS', 'Shipping and logistics data'),
    (gen_random_uuid(), 'FINANCE', 'Financial data: currencies, payment terms, banks'),
    (gen_random_uuid(), 'MANAGEMENT', 'Read-only access to dashboards and reports');

-- 3. Assign all permissions to ADMINISTRATOR
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'ADMINISTRATOR';

-- 4. Assign limited permissions to SALES
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'SALES'
  AND p.name IN ('CUSTOMER_READ', 'CUSTOMER_CREATE', 'CUSTOMER_UPDATE',
                 'PRODUCT_READ', 'DOCUMENT_READ', 'DOCUMENT_CREATE', 'DOCUMENT_GENERATE', 'DOCUMENT_DOWNLOAD');

-- 5. Assign permissions to DOCUMENTATION
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'DOCUMENTATION'
  AND p.name IN ('DOCUMENT_READ', 'DOCUMENT_CREATE', 'DOCUMENT_UPDATE', 'DOCUMENT_DELETE',
                 'DOCUMENT_GENERATE', 'DOCUMENT_DOWNLOAD',
                 'TEMPLATE_READ', 'TEMPLATE_CREATE', 'TEMPLATE_UPDATE', 'TEMPLATE_DELETE',
                 'EMAIL_SEND', 'SHIPMENT_READ');

-- 6. Assign permissions to LOGISTICS
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'LOGISTICS'
  AND p.name IN ('CUSTOMER_READ', 'PRODUCT_READ', 'DOCUMENT_READ', 'DOCUMENT_DOWNLOAD',
                 'SHIPMENT_READ', 'SHIPMENT_CREATE', 'SHIPMENT_UPDATE', 'REPORT_READ');

-- 7. Assign permissions to FINANCE
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'FINANCE'
  AND p.name IN ('CUSTOMER_READ', 'PRODUCT_READ', 'DOCUMENT_READ', 'DOCUMENT_DOWNLOAD', 'REPORT_READ');

-- 8. Assign permissions to MANAGEMENT (read-only)
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'MANAGEMENT'
  AND (p.name LIKE '%_READ' OR p.name = 'AUDIT_READ' OR p.name = 'REPORT_READ');