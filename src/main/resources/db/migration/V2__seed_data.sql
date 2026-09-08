-- ============================================================
-- V2__seed_data.sql
-- ALL SEED DATA INSERTS (Permissions, Roles, and Role Links)
-- ============================================================

-- 1. Seed Default Permissions (from original V2)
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

-- 1.1 Add missing permissions from V4, V9, V10
INSERT INTO permissions (id, name, description) VALUES
    (gen_random_uuid(), 'PERMISSION_READ', 'Can view permissions'),
    (gen_random_uuid(), 'PERMISSION_CREATE', 'Can create permissions'),
    (gen_random_uuid(), 'PERMISSION_UPDATE', 'Can update permissions'),
    (gen_random_uuid(), 'PERMISSION_DELETE', 'Can delete permissions'),
    (gen_random_uuid(), 'BANK_READ', 'Can view banks'),
    (gen_random_uuid(), 'BANK_CREATE', 'Can create banks'),
    (gen_random_uuid(), 'BANK_UPDATE', 'Can update banks'),
    (gen_random_uuid(), 'BANK_DELETE', 'Can delete banks'),
    (gen_random_uuid(), 'CERTIFICATE_TYPE_READ', 'Can view certificate types'),
    (gen_random_uuid(), 'CERTIFICATE_TYPE_CREATE', 'Can create certificate types'),
    (gen_random_uuid(), 'CERTIFICATE_TYPE_UPDATE', 'Can update certificate types'),
    (gen_random_uuid(), 'CERTIFICATE_TYPE_DELETE', 'Can delete certificate types'),
    (gen_random_uuid(), 'CONSIGNEE_READ', 'Can view consignees'),
    (gen_random_uuid(), 'CONSIGNEE_CREATE', 'Can create consignees'),
    (gen_random_uuid(), 'CONSIGNEE_UPDATE', 'Can update consignees'),
    (gen_random_uuid(), 'CONSIGNEE_DELETE', 'Can delete consignees'),
    (gen_random_uuid(), 'CONTAINER_TYPE_READ', 'Can view container types'),
    (gen_random_uuid(), 'CONTAINER_TYPE_CREATE', 'Can create container types'),
    (gen_random_uuid(), 'CONTAINER_TYPE_UPDATE', 'Can update container types'),
    (gen_random_uuid(), 'CONTAINER_TYPE_DELETE', 'Can delete container types'),
    (gen_random_uuid(), 'COUNTRY_READ', 'Can view countries'),
    (gen_random_uuid(), 'COUNTRY_CREATE', 'Can create countries'),
    (gen_random_uuid(), 'COUNTRY_UPDATE', 'Can update countries'),
    (gen_random_uuid(), 'COUNTRY_DELETE', 'Can delete countries'),
    (gen_random_uuid(), 'CURRENCY_READ', 'Can view currencies'),
    (gen_random_uuid(), 'CURRENCY_CREATE', 'Can create currencies'),
    (gen_random_uuid(), 'CURRENCY_UPDATE', 'Can update currencies'),
    (gen_random_uuid(), 'CURRENCY_DELETE', 'Can delete currencies'),
    (gen_random_uuid(), 'CUSTOMS_BROKER_READ', 'Can view customs brokers'),
    (gen_random_uuid(), 'CUSTOMS_BROKER_CREATE', 'Can create customs brokers'),
    (gen_random_uuid(), 'CUSTOMS_BROKER_UPDATE', 'Can update customs brokers'),
    (gen_random_uuid(), 'CUSTOMS_BROKER_DELETE', 'Can delete customs brokers'),
    (gen_random_uuid(), 'FREIGHT_FORWARDER_READ', 'Can view freight forwarders'),
    (gen_random_uuid(), 'FREIGHT_FORWARDER_CREATE', 'Can create freight forwarders'),
    (gen_random_uuid(), 'FREIGHT_FORWARDER_UPDATE', 'Can update freight forwarders'),
    (gen_random_uuid(), 'FREIGHT_FORWARDER_DELETE', 'Can delete freight forwarders'),
    (gen_random_uuid(), 'INCOTERM_READ', 'Can view incoterms'),
    (gen_random_uuid(), 'INCOTERM_CREATE', 'Can create incoterms'),
    (gen_random_uuid(), 'INCOTERM_UPDATE', 'Can update incoterms'),
    (gen_random_uuid(), 'INCOTERM_DELETE', 'Can delete incoterms'),
    (gen_random_uuid(), 'INSPECTION_COMPANY_READ', 'Can view inspection companies'),
    (gen_random_uuid(), 'INSPECTION_COMPANY_CREATE', 'Can create inspection companies'),
    (gen_random_uuid(), 'INSPECTION_COMPANY_UPDATE', 'Can update inspection companies'),
    (gen_random_uuid(), 'INSPECTION_COMPANY_DELETE', 'Can delete inspection companies'),
    (gen_random_uuid(), 'NOTIFY_PARTY_READ', 'Can view notify parties'),
    (gen_random_uuid(), 'NOTIFY_PARTY_CREATE', 'Can create notify parties'),
    (gen_random_uuid(), 'NOTIFY_PARTY_UPDATE', 'Can update notify parties'),
    (gen_random_uuid(), 'NOTIFY_PARTY_DELETE', 'Can delete notify parties'),
    (gen_random_uuid(), 'PACKING_TYPE_READ', 'Can view packing types'),
    (gen_random_uuid(), 'PACKING_TYPE_CREATE', 'Can create packing types'),
    (gen_random_uuid(), 'PACKING_TYPE_UPDATE', 'Can update packing types'),
    (gen_random_uuid(), 'PACKING_TYPE_DELETE', 'Can delete packing types'),
    (gen_random_uuid(), 'PAYMENT_TERM_READ', 'Can view payment terms'),
    (gen_random_uuid(), 'PAYMENT_TERM_CREATE', 'Can create payment terms'),
    (gen_random_uuid(), 'PAYMENT_TERM_UPDATE', 'Can update payment terms'),
    (gen_random_uuid(), 'PAYMENT_TERM_DELETE', 'Can delete payment terms'),
    (gen_random_uuid(), 'PORT_READ', 'Can view ports'),
    (gen_random_uuid(), 'PORT_CREATE', 'Can create ports'),
    (gen_random_uuid(), 'PORT_UPDATE', 'Can update ports'),
    (gen_random_uuid(), 'PORT_DELETE', 'Can delete ports'),
    (gen_random_uuid(), 'PRODUCT_SPECIFICATION_READ', 'Can view product specifications'),
    (gen_random_uuid(), 'PRODUCT_SPECIFICATION_CREATE', 'Can create product specifications'),
    (gen_random_uuid(), 'PRODUCT_SPECIFICATION_UPDATE', 'Can update product specifications'),
    (gen_random_uuid(), 'PRODUCT_SPECIFICATION_DELETE', 'Can delete product specifications'),
    (gen_random_uuid(), 'SHIPPING_LINE_READ', 'Can view shipping lines'),
    (gen_random_uuid(), 'SHIPPING_LINE_CREATE', 'Can create shipping lines'),
    (gen_random_uuid(), 'SHIPPING_LINE_UPDATE', 'Can update shipping lines'),
    (gen_random_uuid(), 'SHIPPING_LINE_DELETE', 'Can delete shipping lines'),
    (gen_random_uuid(), 'SHIPPING_MARK_READ', 'Can view shipping marks'),
    (gen_random_uuid(), 'SHIPPING_MARK_CREATE', 'Can create shipping marks'),
    (gen_random_uuid(), 'SHIPPING_MARK_UPDATE', 'Can update shipping marks'),
    (gen_random_uuid(), 'SHIPPING_MARK_DELETE', 'Can delete shipping marks'),
    (gen_random_uuid(), 'SHIPPING_TERM_READ', 'Can view shipping terms'),
    (gen_random_uuid(), 'SHIPPING_TERM_CREATE', 'Can create shipping terms'),
    (gen_random_uuid(), 'SHIPPING_TERM_UPDATE', 'Can update shipping terms'),
    (gen_random_uuid(), 'SHIPPING_TERM_DELETE', 'Can delete shipping terms'),
    (gen_random_uuid(), 'STANDARD_CLAUSE_READ', 'Can view standard clauses'),
    (gen_random_uuid(), 'STANDARD_CLAUSE_CREATE', 'Can create standard clauses'),
    (gen_random_uuid(), 'STANDARD_CLAUSE_UPDATE', 'Can update standard clauses'),
    (gen_random_uuid(), 'STANDARD_CLAUSE_DELETE', 'Can delete standard clauses'),
    (gen_random_uuid(), 'UNIT_OF_MEASURE_READ', 'Can view units of measure'),
    (gen_random_uuid(), 'UNIT_OF_MEASURE_CREATE', 'Can create units of measure'),
    (gen_random_uuid(), 'UNIT_OF_MEASURE_UPDATE', 'Can update units of measure'),
    (gen_random_uuid(), 'UNIT_OF_MEASURE_DELETE', 'Can delete units of measure'),
    (gen_random_uuid(), 'DOCUMENT_TYPE_READ', 'Can view document types'),
    (gen_random_uuid(), 'DOCUMENT_TYPE_CREATE', 'Can create document types'),
    (gen_random_uuid(), 'DOCUMENT_TYPE_UPDATE', 'Can update document types'),
    (gen_random_uuid(), 'DOCUMENT_TYPE_DELETE', 'Can delete document types'),
    (gen_random_uuid(), 'SETTINGS_CREATE', 'Can create system settings'),
    -- VIEW_DELETED and PURGE permissions from V9
    (gen_random_uuid(), 'BANK_VIEW_DELETED', 'Can view deleted banks'),
    (gen_random_uuid(), 'BANK_PURGE', 'Can permanently purge banks'),
    (gen_random_uuid(), 'CERTIFICATE_TYPE_VIEW_DELETED', 'Can view deleted certificate types'),
    (gen_random_uuid(), 'CERTIFICATE_TYPE_PURGE', 'Can permanently purge certificate types'),
    (gen_random_uuid(), 'COMPANY_VIEW_DELETED', 'Can view deleted companies'),
    (gen_random_uuid(), 'COMPANY_PURGE', 'Can permanently purge companies'),
    (gen_random_uuid(), 'CONSIGNEE_VIEW_DELETED', 'Can view deleted consignees'),
    (gen_random_uuid(), 'CONSIGNEE_PURGE', 'Can permanently purge consignees'),
    (gen_random_uuid(), 'CONTAINER_TYPE_VIEW_DELETED', 'Can view deleted container types'),
    (gen_random_uuid(), 'CONTAINER_TYPE_PURGE', 'Can permanently purge container types'),
    (gen_random_uuid(), 'COUNTRY_VIEW_DELETED', 'Can view deleted countries'),
    (gen_random_uuid(), 'COUNTRY_PURGE', 'Can permanently purge countries'),
    (gen_random_uuid(), 'CURRENCY_VIEW_DELETED', 'Can view deleted currencies'),
    (gen_random_uuid(), 'CURRENCY_PURGE', 'Can permanently purge currencies'),
    (gen_random_uuid(), 'CUSTOMER_VIEW_DELETED', 'Can view deleted customers'),
    (gen_random_uuid(), 'CUSTOMER_PURGE', 'Can permanently purge customers'),
    (gen_random_uuid(), 'CUSTOMS_BROKER_VIEW_DELETED', 'Can view deleted customs brokers'),
    (gen_random_uuid(), 'CUSTOMS_BROKER_PURGE', 'Can permanently purge customs brokers'),
    (gen_random_uuid(), 'DOCUMENT_TYPE_VIEW_DELETED', 'Can view deleted document types'),
    (gen_random_uuid(), 'DOCUMENT_TYPE_PURGE', 'Can permanently purge document types'),
    (gen_random_uuid(), 'DOCUMENT_SELECTION_VIEW_DELETED', 'Can view deleted document selections'),
    (gen_random_uuid(), 'DOCUMENT_SELECTION_PURGE', 'Can permanently purge document selections'),
    (gen_random_uuid(), 'FREIGHT_FORWARDER_VIEW_DELETED', 'Can view deleted freight forwarders'),
    (gen_random_uuid(), 'FREIGHT_FORWARDER_PURGE', 'Can permanently purge freight forwarders'),
    (gen_random_uuid(), 'INCOTERM_VIEW_DELETED', 'Can view deleted incoterms'),
    (gen_random_uuid(), 'INCOTERM_PURGE', 'Can permanently purge incoterms'),
    (gen_random_uuid(), 'INSPECTION_COMPANY_VIEW_DELETED', 'Can view deleted inspection companies'),
    (gen_random_uuid(), 'INSPECTION_COMPANY_PURGE', 'Can permanently purge inspection companies'),
    (gen_random_uuid(), 'NOTIFY_PARTY_VIEW_DELETED', 'Can view deleted notify parties'),
    (gen_random_uuid(), 'NOTIFY_PARTY_PURGE', 'Can permanently purge notify parties'),
    (gen_random_uuid(), 'PACKING_TYPE_VIEW_DELETED', 'Can view deleted packing types'),
    (gen_random_uuid(), 'PACKING_TYPE_PURGE', 'Can permanently purge packing types'),
    (gen_random_uuid(), 'PAYMENT_TERM_VIEW_DELETED', 'Can view deleted payment terms'),
    (gen_random_uuid(), 'PAYMENT_TERM_PURGE', 'Can permanently purge payment terms'),
    (gen_random_uuid(), 'PERMISSION_VIEW_DELETED', 'Can view deleted permissions'),
    (gen_random_uuid(), 'PERMISSION_PURGE', 'Can permanently purge permissions'),
    (gen_random_uuid(), 'PORT_VIEW_DELETED', 'Can view deleted ports'),
    (gen_random_uuid(), 'PORT_PURGE', 'Can permanently purge ports'),
    (gen_random_uuid(), 'PRODUCT_VIEW_DELETED', 'Can view deleted products'),
    (gen_random_uuid(), 'PRODUCT_PURGE', 'Can permanently purge products'),
    (gen_random_uuid(), 'PRODUCT_SPECIFICATION_VIEW_DELETED', 'Can view deleted product specifications'),
    (gen_random_uuid(), 'PRODUCT_SPECIFICATION_PURGE', 'Can permanently purge product specifications'),
    (gen_random_uuid(), 'ROLE_VIEW_DELETED', 'Can view deleted roles'),
    (gen_random_uuid(), 'ROLE_PURGE', 'Can permanently purge roles'),
    (gen_random_uuid(), 'SHIPMENT_VIEW_DELETED', 'Can view deleted shipments'),
    (gen_random_uuid(), 'SHIPMENT_PURGE', 'Can permanently purge shipments'),
    (gen_random_uuid(), 'SHIPPING_LINE_VIEW_DELETED', 'Can view deleted shipping lines'),
    (gen_random_uuid(), 'SHIPPING_LINE_PURGE', 'Can permanently purge shipping lines'),
    (gen_random_uuid(), 'SHIPPING_MARK_VIEW_DELETED', 'Can view deleted shipping marks'),
    (gen_random_uuid(), 'SHIPPING_MARK_PURGE', 'Can permanently purge shipping marks'),
    (gen_random_uuid(), 'SHIPPING_TERM_VIEW_DELETED', 'Can view deleted shipping terms'),
    (gen_random_uuid(), 'SHIPPING_TERM_PURGE', 'Can permanently purge shipping terms'),
    (gen_random_uuid(), 'STANDARD_CLAUSE_VIEW_DELETED', 'Can view deleted standard clauses'),
    (gen_random_uuid(), 'STANDARD_CLAUSE_PURGE', 'Can permanently purge standard clauses'),
    (gen_random_uuid(), 'SUPPLIER_VIEW_DELETED', 'Can view deleted suppliers'),
    (gen_random_uuid(), 'SUPPLIER_PURGE', 'Can permanently purge suppliers'),
    (gen_random_uuid(), 'UNIT_OF_MEASURE_VIEW_DELETED', 'Can view deleted units of measure'),
    (gen_random_uuid(), 'UNIT_OF_MEASURE_PURGE', 'Can permanently purge units of measure'),
    (gen_random_uuid(), 'USER_VIEW_DELETED', 'Can view deleted users'),
    (gen_random_uuid(), 'USER_PURGE', 'Can permanently purge users'),
    (gen_random_uuid(), 'SYSTEM_SETTING_VIEW_DELETED', 'Can view deleted system settings'),
    (gen_random_uuid(), 'SYSTEM_SETTING_PURGE', 'Can permanently purge system settings'),
    (gen_random_uuid(), 'TEMPLATE_VIEW_DELETED', 'Can view deleted templates'),
    (gen_random_uuid(), 'TEMPLATE_PURGE', 'Can permanently purge templates'),
    -- TEMPLATE_PUBLISH from V10
    (gen_random_uuid(), 'TEMPLATE_PUBLISH', 'Can publish template versions');

-- 2. Seed Default Roles (same as original)
INSERT INTO roles (id, name, description) VALUES
    (gen_random_uuid(), 'ADMINISTRATOR', 'Full system access'),
    (gen_random_uuid(), 'SALES', 'Sales operations: customers, quotations, sales contracts'),
    (gen_random_uuid(), 'DOCUMENTATION', 'Document management, generation, templates'),
    (gen_random_uuid(), 'LOGISTICS', 'Shipping and logistics data'),
    (gen_random_uuid(), 'FINANCE', 'Financial data: currencies, payment terms, banks'),
    (gen_random_uuid(), 'MANAGEMENT', 'Read-only access to dashboards and reports');

-- 3. Assign all permissions to ADMINISTRATOR (including all new ones)
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'ADMINISTRATOR'
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );

-- 4. Assign limited permissions to SALES (original + some new? We'll keep original set)
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'SALES'
  AND p.name IN ('CUSTOMER_READ', 'CUSTOMER_CREATE', 'CUSTOMER_UPDATE',
                 'PRODUCT_READ', 'DOCUMENT_READ', 'DOCUMENT_CREATE', 'DOCUMENT_GENERATE', 'DOCUMENT_DOWNLOAD')
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );

-- 5. Assign permissions to DOCUMENTATION (original + TEMPLATE_PUBLISH)
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'DOCUMENTATION'
  AND p.name IN ('DOCUMENT_READ', 'DOCUMENT_CREATE', 'DOCUMENT_UPDATE', 'DOCUMENT_DELETE',
                 'DOCUMENT_GENERATE', 'DOCUMENT_DOWNLOAD',
                 'TEMPLATE_READ', 'TEMPLATE_CREATE', 'TEMPLATE_UPDATE', 'TEMPLATE_DELETE',
                 'EMAIL_SEND', 'SHIPMENT_READ', 'TEMPLATE_PUBLISH')
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );

-- 6. Assign permissions to LOGISTICS (original)
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'LOGISTICS'
  AND p.name IN ('CUSTOMER_READ', 'PRODUCT_READ', 'DOCUMENT_READ', 'DOCUMENT_DOWNLOAD',
                 'SHIPMENT_READ', 'SHIPMENT_CREATE', 'SHIPMENT_UPDATE', 'REPORT_READ')
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );

-- 7. Assign permissions to FINANCE (original)
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'FINANCE'
  AND p.name IN ('CUSTOMER_READ', 'PRODUCT_READ', 'DOCUMENT_READ', 'DOCUMENT_DOWNLOAD', 'REPORT_READ')
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );

-- 8. Assign permissions to MANAGEMENT (read-only)
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r, permissions p
WHERE r.name = 'MANAGEMENT'
  AND (p.name LIKE '%_READ' OR p.name = 'AUDIT_READ' OR p.name = 'REPORT_READ')
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );