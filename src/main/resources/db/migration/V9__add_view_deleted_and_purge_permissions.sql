-- ============================================================
-- V9__add_view_deleted_and_purge_permissions.sql
-- Adds VIEW_DELETED and PURGE permissions for all entities
-- that have soft‑delete and the /deleted & /purge endpoints.
-- ============================================================

-- 1. Insert VIEW_DELETED and PURGE permissions for each entity.
--    Uses WHERE NOT EXISTS to avoid duplicates.

DO $$
DECLARE
    perm_record RECORD;
    perm_name TEXT;
    perm_desc TEXT;
BEGIN
    -- List of permission prefixes and their description templates
    FOR perm_record IN (
        VALUES
            ('BANK', 'Bank'),
            ('CERTIFICATE_TYPE', 'Certificate Type'),
            ('COMPANY', 'Company'),
            ('CONSIGNEE', 'Consignee'),
            ('CONTAINER_TYPE', 'Container Type'),
            ('COUNTRY', 'Country'),
            ('CURRENCY', 'Currency'),
            ('CUSTOMER', 'Customer'),
            ('CUSTOMS_BROKER', 'Customs Broker'),
            ('DOCUMENT_TYPE', 'Document Type'),
            ('DOCUMENT_SELECTION', 'Document Selection'),
            ('FREIGHT_FORWARDER', 'Freight Forwarder'),
            ('INCOTERM', 'Incoterm'),
            ('INSPECTION_COMPANY', 'Inspection Company'),
            ('NOTIFY_PARTY', 'Notify Party'),
            ('PACKING_TYPE', 'Packing Type'),
            ('PAYMENT_TERM', 'Payment Term'),
            ('PERMISSION', 'Permission'),
            ('PORT', 'Port'),
            ('PRODUCT', 'Product'),
            ('PRODUCT_SPECIFICATION', 'Product Specification'),
            ('ROLE', 'Role'),
            ('SHIPMENT', 'Shipment'),
            ('SHIPPING_LINE', 'Shipping Line'),
            ('SHIPPING_MARK', 'Shipping Mark'),
            ('SHIPPING_TERM', 'Shipping Term'),
            ('STANDARD_CLAUSE', 'Standard Clause'),
            ('SUPPLIER', 'Supplier'),
            ('UNIT_OF_MEASURE', 'Unit of Measure'),
            ('USER', 'User'),
            ('SYSTEM_SETTING', 'System Setting'),
            ('TEMPLATE', 'Template')  -- covers both DocumentTemplate and EmailTemplate
    ) LOOP
        -- VIEW_DELETED
        perm_name := perm_record.column1 || '_VIEW_DELETED';
        perm_desc := 'Can view deleted ' || perm_record.column2 || 's';
        INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
        SELECT gen_random_uuid(), perm_name, perm_desc, true, 0, now(), now()
        WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = perm_name);

        -- PURGE
        perm_name := perm_record.column1 || '_PURGE';
        perm_desc := 'Can permanently purge ' || perm_record.column2 || 's';
        INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
        SELECT gen_random_uuid(), perm_name, perm_desc, true, 0, now(), now()
        WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = perm_name);
    END LOOP;
END $$;

-- 2. Grant all new permissions to ADMINISTRATOR role.
INSERT INTO role_permissions (role_id, permission_id, is_active, version, created_at, updated_at)
SELECT
    (SELECT id FROM roles WHERE name = 'ADMINISTRATOR'),
    p.id,
    true,
    0,
    now(),
    now()
FROM permissions p
WHERE p.name LIKE '%_VIEW_DELETED' OR p.name LIKE '%_PURGE'
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = (SELECT id FROM roles WHERE name = 'ADMINISTRATOR')
      AND rp.permission_id = p.id
  );