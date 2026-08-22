-- ============================================================
-- V4__add_indexes_and_missing_permissions.sql
-- Combined: Performance indexes + All missing permissions
-- ============================================================

-- ---------------------- PART 1: Indexes ----------------------
CREATE INDEX IF NOT EXISTS idx_doc_selections_row_ids_gin
ON document_selections USING GIN (row_ids);

-- Use the correct column name: is_active (not active)
CREATE INDEX IF NOT EXISTS idx_generated_documents_active_status
ON generated_documents (id, is_active, status)
WHERE is_active = true;

-- ---------------------- PART 2: All Missing Permissions ----------------------

INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PERMISSION_READ', 'Can view permissions', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PERMISSION_READ');

INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PERMISSION_CREATE', 'Can create permissions', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PERMISSION_CREATE');

INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PERMISSION_UPDATE', 'Can update permissions', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PERMISSION_UPDATE');

INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PERMISSION_DELETE', 'Can delete permissions', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PERMISSION_DELETE');

-- Bank
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'BANK_READ', 'Can view banks', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'BANK_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'BANK_CREATE', 'Can create banks', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'BANK_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'BANK_UPDATE', 'Can update banks', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'BANK_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'BANK_DELETE', 'Can delete banks', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'BANK_DELETE');

-- Certificate Type
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CERTIFICATE_TYPE_READ', 'Can view certificate types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CERTIFICATE_TYPE_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CERTIFICATE_TYPE_CREATE', 'Can create certificate types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CERTIFICATE_TYPE_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CERTIFICATE_TYPE_UPDATE', 'Can update certificate types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CERTIFICATE_TYPE_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CERTIFICATE_TYPE_DELETE', 'Can delete certificate types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CERTIFICATE_TYPE_DELETE');

-- Consignee
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CONSIGNEE_READ', 'Can view consignees', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CONSIGNEE_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CONSIGNEE_CREATE', 'Can create consignees', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CONSIGNEE_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CONSIGNEE_UPDATE', 'Can update consignees', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CONSIGNEE_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CONSIGNEE_DELETE', 'Can delete consignees', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CONSIGNEE_DELETE');

-- Container Type
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CONTAINER_TYPE_READ', 'Can view container types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CONTAINER_TYPE_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CONTAINER_TYPE_CREATE', 'Can create container types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CONTAINER_TYPE_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CONTAINER_TYPE_UPDATE', 'Can update container types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CONTAINER_TYPE_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CONTAINER_TYPE_DELETE', 'Can delete container types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CONTAINER_TYPE_DELETE');

-- Country
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'COUNTRY_READ', 'Can view countries', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'COUNTRY_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'COUNTRY_CREATE', 'Can create countries', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'COUNTRY_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'COUNTRY_UPDATE', 'Can update countries', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'COUNTRY_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'COUNTRY_DELETE', 'Can delete countries', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'COUNTRY_DELETE');

-- Currency
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CURRENCY_READ', 'Can view currencies', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CURRENCY_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CURRENCY_CREATE', 'Can create currencies', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CURRENCY_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CURRENCY_UPDATE', 'Can update currencies', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CURRENCY_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CURRENCY_DELETE', 'Can delete currencies', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CURRENCY_DELETE');

-- Customs Broker
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CUSTOMS_BROKER_READ', 'Can view customs brokers', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CUSTOMS_BROKER_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CUSTOMS_BROKER_CREATE', 'Can create customs brokers', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CUSTOMS_BROKER_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CUSTOMS_BROKER_UPDATE', 'Can update customs brokers', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CUSTOMS_BROKER_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'CUSTOMS_BROKER_DELETE', 'Can delete customs brokers', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'CUSTOMS_BROKER_DELETE');

-- Freight Forwarder
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'FREIGHT_FORWARDER_READ', 'Can view freight forwarders', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'FREIGHT_FORWARDER_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'FREIGHT_FORWARDER_CREATE', 'Can create freight forwarders', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'FREIGHT_FORWARDER_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'FREIGHT_FORWARDER_UPDATE', 'Can update freight forwarders', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'FREIGHT_FORWARDER_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'FREIGHT_FORWARDER_DELETE', 'Can delete freight forwarders', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'FREIGHT_FORWARDER_DELETE');

-- Incoterm
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'INCOTERM_READ', 'Can view incoterms', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'INCOTERM_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'INCOTERM_CREATE', 'Can create incoterms', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'INCOTERM_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'INCOTERM_UPDATE', 'Can update incoterms', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'INCOTERM_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'INCOTERM_DELETE', 'Can delete incoterms', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'INCOTERM_DELETE');

-- Inspection Company
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'INSPECTION_COMPANY_READ', 'Can view inspection companies', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'INSPECTION_COMPANY_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'INSPECTION_COMPANY_CREATE', 'Can create inspection companies', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'INSPECTION_COMPANY_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'INSPECTION_COMPANY_UPDATE', 'Can update inspection companies', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'INSPECTION_COMPANY_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'INSPECTION_COMPANY_DELETE', 'Can delete inspection companies', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'INSPECTION_COMPANY_DELETE');

-- Notify Party
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'NOTIFY_PARTY_READ', 'Can view notify parties', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'NOTIFY_PARTY_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'NOTIFY_PARTY_CREATE', 'Can create notify parties', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'NOTIFY_PARTY_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'NOTIFY_PARTY_UPDATE', 'Can update notify parties', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'NOTIFY_PARTY_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'NOTIFY_PARTY_DELETE', 'Can delete notify parties', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'NOTIFY_PARTY_DELETE');

-- Packing Type
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PACKING_TYPE_READ', 'Can view packing types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PACKING_TYPE_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PACKING_TYPE_CREATE', 'Can create packing types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PACKING_TYPE_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PACKING_TYPE_UPDATE', 'Can update packing types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PACKING_TYPE_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PACKING_TYPE_DELETE', 'Can delete packing types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PACKING_TYPE_DELETE');

-- Payment Term
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PAYMENT_TERM_READ', 'Can view payment terms', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PAYMENT_TERM_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PAYMENT_TERM_CREATE', 'Can create payment terms', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PAYMENT_TERM_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PAYMENT_TERM_UPDATE', 'Can update payment terms', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PAYMENT_TERM_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PAYMENT_TERM_DELETE', 'Can delete payment terms', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PAYMENT_TERM_DELETE');

-- Port
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PORT_READ', 'Can view ports', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PORT_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PORT_CREATE', 'Can create ports', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PORT_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PORT_UPDATE', 'Can update ports', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PORT_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PORT_DELETE', 'Can delete ports', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PORT_DELETE');

-- Product Specification
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PRODUCT_SPECIFICATION_READ', 'Can view product specifications', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PRODUCT_SPECIFICATION_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PRODUCT_SPECIFICATION_CREATE', 'Can create product specifications', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PRODUCT_SPECIFICATION_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PRODUCT_SPECIFICATION_UPDATE', 'Can update product specifications', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PRODUCT_SPECIFICATION_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'PRODUCT_SPECIFICATION_DELETE', 'Can delete product specifications', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'PRODUCT_SPECIFICATION_DELETE');

-- Shipping Line
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SHIPPING_LINE_READ', 'Can view shipping lines', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SHIPPING_LINE_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SHIPPING_LINE_CREATE', 'Can create shipping lines', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SHIPPING_LINE_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SHIPPING_LINE_UPDATE', 'Can update shipping lines', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SHIPPING_LINE_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SHIPPING_LINE_DELETE', 'Can delete shipping lines', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SHIPPING_LINE_DELETE');

-- Shipping Mark
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SHIPPING_MARK_READ', 'Can view shipping marks', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SHIPPING_MARK_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SHIPPING_MARK_CREATE', 'Can create shipping marks', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SHIPPING_MARK_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SHIPPING_MARK_UPDATE', 'Can update shipping marks', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SHIPPING_MARK_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SHIPPING_MARK_DELETE', 'Can delete shipping marks', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SHIPPING_MARK_DELETE');

-- Shipping Term
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SHIPPING_TERM_READ', 'Can view shipping terms', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SHIPPING_TERM_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SHIPPING_TERM_CREATE', 'Can create shipping terms', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SHIPPING_TERM_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SHIPPING_TERM_UPDATE', 'Can update shipping terms', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SHIPPING_TERM_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SHIPPING_TERM_DELETE', 'Can delete shipping terms', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SHIPPING_TERM_DELETE');

-- Standard Clause
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'STANDARD_CLAUSE_READ', 'Can view standard clauses', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'STANDARD_CLAUSE_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'STANDARD_CLAUSE_CREATE', 'Can create standard clauses', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'STANDARD_CLAUSE_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'STANDARD_CLAUSE_UPDATE', 'Can update standard clauses', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'STANDARD_CLAUSE_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'STANDARD_CLAUSE_DELETE', 'Can delete standard clauses', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'STANDARD_CLAUSE_DELETE');

-- Unit of Measure
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'UNIT_OF_MEASURE_READ', 'Can view units of measure', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'UNIT_OF_MEASURE_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'UNIT_OF_MEASURE_CREATE', 'Can create units of measure', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'UNIT_OF_MEASURE_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'UNIT_OF_MEASURE_UPDATE', 'Can update units of measure', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'UNIT_OF_MEASURE_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'UNIT_OF_MEASURE_DELETE', 'Can delete units of measure', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'UNIT_OF_MEASURE_DELETE');

-- Document Type (separate from DOCUMENT_*)
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'DOCUMENT_TYPE_READ', 'Can view document types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'DOCUMENT_TYPE_READ');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'DOCUMENT_TYPE_CREATE', 'Can create document types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'DOCUMENT_TYPE_CREATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'DOCUMENT_TYPE_UPDATE', 'Can update document types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'DOCUMENT_TYPE_UPDATE');
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'DOCUMENT_TYPE_DELETE', 'Can delete document types', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'DOCUMENT_TYPE_DELETE');

-- Settings Create (missing from V2)
INSERT INTO permissions (id, name, description, is_active, version, created_at, updated_at)
SELECT gen_random_uuid(), 'SETTINGS_CREATE', 'Can create system settings', true, 0, now(), now()
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE name = 'SETTINGS_CREATE');

-- ---------------------- PART 3: Grant all new permissions to ADMINISTRATOR ----------------------
INSERT INTO role_permissions (role_id, permission_id, is_active, version, created_at, updated_at)
SELECT r.id, p.id, true, 0, now(), now()
FROM roles r, permissions p
WHERE r.name = 'ADMINISTRATOR'
  AND p.name IN (
    'PERMISSION_READ', 'PERMISSION_CREATE', 'PERMISSION_UPDATE', 'PERMISSION_DELETE',
    'BANK_READ', 'BANK_CREATE', 'BANK_UPDATE', 'BANK_DELETE',
    'CERTIFICATE_TYPE_READ', 'CERTIFICATE_TYPE_CREATE', 'CERTIFICATE_TYPE_UPDATE', 'CERTIFICATE_TYPE_DELETE',
    'CONSIGNEE_READ', 'CONSIGNEE_CREATE', 'CONSIGNEE_UPDATE', 'CONSIGNEE_DELETE',
    'CONTAINER_TYPE_READ', 'CONTAINER_TYPE_CREATE', 'CONTAINER_TYPE_UPDATE', 'CONTAINER_TYPE_DELETE',
    'COUNTRY_READ', 'COUNTRY_CREATE', 'COUNTRY_UPDATE', 'COUNTRY_DELETE',
    'CURRENCY_READ', 'CURRENCY_CREATE', 'CURRENCY_UPDATE', 'CURRENCY_DELETE',
    'CUSTOMS_BROKER_READ', 'CUSTOMS_BROKER_CREATE', 'CUSTOMS_BROKER_UPDATE', 'CUSTOMS_BROKER_DELETE',
    'FREIGHT_FORWARDER_READ', 'FREIGHT_FORWARDER_CREATE', 'FREIGHT_FORWARDER_UPDATE', 'FREIGHT_FORWARDER_DELETE',
    'INCOTERM_READ', 'INCOTERM_CREATE', 'INCOTERM_UPDATE', 'INCOTERM_DELETE',
    'INSPECTION_COMPANY_READ', 'INSPECTION_COMPANY_CREATE', 'INSPECTION_COMPANY_UPDATE', 'INSPECTION_COMPANY_DELETE',
    'NOTIFY_PARTY_READ', 'NOTIFY_PARTY_CREATE', 'NOTIFY_PARTY_UPDATE', 'NOTIFY_PARTY_DELETE',
    'PACKING_TYPE_READ', 'PACKING_TYPE_CREATE', 'PACKING_TYPE_UPDATE', 'PACKING_TYPE_DELETE',
    'PAYMENT_TERM_READ', 'PAYMENT_TERM_CREATE', 'PAYMENT_TERM_UPDATE', 'PAYMENT_TERM_DELETE',
    'PORT_READ', 'PORT_CREATE', 'PORT_UPDATE', 'PORT_DELETE',
    'PRODUCT_SPECIFICATION_READ', 'PRODUCT_SPECIFICATION_CREATE', 'PRODUCT_SPECIFICATION_UPDATE', 'PRODUCT_SPECIFICATION_DELETE',
    'SHIPPING_LINE_READ', 'SHIPPING_LINE_CREATE', 'SHIPPING_LINE_UPDATE', 'SHIPPING_LINE_DELETE',
    'SHIPPING_MARK_READ', 'SHIPPING_MARK_CREATE', 'SHIPPING_MARK_UPDATE', 'SHIPPING_MARK_DELETE',
    'SHIPPING_TERM_READ', 'SHIPPING_TERM_CREATE', 'SHIPPING_TERM_UPDATE', 'SHIPPING_TERM_DELETE',
    'STANDARD_CLAUSE_READ', 'STANDARD_CLAUSE_CREATE', 'STANDARD_CLAUSE_UPDATE', 'STANDARD_CLAUSE_DELETE',
    'UNIT_OF_MEASURE_READ', 'UNIT_OF_MEASURE_CREATE', 'UNIT_OF_MEASURE_UPDATE', 'UNIT_OF_MEASURE_DELETE',
    'DOCUMENT_TYPE_READ', 'DOCUMENT_TYPE_CREATE', 'DOCUMENT_TYPE_UPDATE', 'DOCUMENT_TYPE_DELETE',
    'SETTINGS_CREATE'
  )
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp
    WHERE rp.role_id = r.id AND rp.permission_id = p.id
  );