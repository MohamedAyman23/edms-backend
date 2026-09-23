-- ============================================================
-- V11__create_financial_documents.sql
--
-- Adds a dedicated table for the FINANCIAL SIDE of a generated
-- document. generated_documents stays generic (files, metadata,
-- generation lifecycle); financial_documents holds only the
-- money-relevant fields for documents that ARE financial.
--
-- Why a separate table:
--   - A Packing List and an Offer Letter are generated through
--     the same pipeline. They are NOT financial. Putting
--     total_amount on generated_documents would lie about what
--     the entity is.
--   - Financial reports (receivables aging, cash in transit)
--     need clean, indexable, type-safe columns. Money has rules
--     (currency is 3 chars, VAT is 0-100%, amount >= 0) that
--     belong at the DB level, not in a JSON blob.
--   - When tenancy lands, this table gets tenant_id like every
--     other business table. generated_documents stays untouched.
--
-- Populated by FinancialDocumentService.recordFromGeneratedDocument()
-- which is called by the generation pipeline on success. The
-- amount is extracted from the document's selections (Way 2) —
-- e.g. an invoice generated from an order reads orders.total_amount.
-- ============================================================

SET search_path TO edms;

CREATE TABLE financial_documents (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    -- One row per generated document, max.
    document_id UUID NOT NULL UNIQUE REFERENCES generated_documents(id) ON DELETE CASCADE,

    -- What kind of financial object this is.
    --   RECEIVABLE — invoice we issue (customer owes us)
    --   PAYABLE    — bill we receive (we owe a supplier)
    --   PAYROLL    — payslip (outflow to employee)
    document_role VARCHAR(20) NOT NULL,

    -- Who owes us / who we owe. Polymorphic.
    counterparty_type VARCHAR(20),   -- CUSTOMER / SUPPLIER / EMPLOYEE
    counterparty_id UUID,
    counterparty_name VARCHAR(200),  -- denormalized display label

    -- Money (native)
    amount NUMERIC(19,4) NOT NULL,
    currency VARCHAR(3) NOT NULL,

    -- Money (base-currency snapshot)
    fx_rate_to_base NUMERIC(18,6),
    base_amount NUMERIC(19,4),

    -- Tax (user-entered, no engine)
    vat_rate NUMERIC(5,2),
    vat_amount NUMERIC(19,4),

    -- Timing
    document_date DATE NOT NULL,
    due_date DATE,

    -- External reference (customer PO, supplier invoice number, etc.)
    external_reference VARCHAR(100),

    -- Standard audit
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100),

    CONSTRAINT ck_financial_documents_role
        CHECK (document_role IN ('RECEIVABLE', 'PAYABLE', 'PAYROLL')),
    CONSTRAINT ck_financial_documents_amount
        CHECK (amount >= 0),
    CONSTRAINT ck_financial_documents_vat
        CHECK (vat_rate IS NULL OR (vat_rate >= 0 AND vat_rate <= 100))
);

-- One row per document, enforced.
CREATE UNIQUE INDEX uk_financial_documents_document
    ON financial_documents (document_id);

-- Reporting indexes — the pattern that makes receivables aging
-- fast at scale.
CREATE INDEX idx_financial_documents_role_date
    ON financial_documents (document_role, document_date DESC)
    WHERE is_active = TRUE;

CREATE INDEX idx_financial_documents_due
    ON financial_documents (due_date)
    WHERE is_active = TRUE AND document_role = 'RECEIVABLE';

CREATE INDEX idx_financial_documents_counterparty
    ON financial_documents (counterparty_type, counterparty_id)
    WHERE is_active = TRUE;

CREATE INDEX idx_financial_documents_currency
    ON financial_documents (currency)
    WHERE is_active = TRUE;

-- ============================================================
-- PERMISSIONS
-- ============================================================
INSERT INTO permissions (id, name, description) VALUES
    (gen_random_uuid(), 'FINANCIAL_DOCUMENT_READ',          'Can view financial documents'),
    (gen_random_uuid(), 'FINANCIAL_DOCUMENT_VIEW_DELETED',  'Can view deleted financial documents'),
    (gen_random_uuid(), 'FINANCIAL_DOCUMENT_PURGE',         'Can permanently purge financial documents')
ON CONFLICT (name) DO NOTHING;

-- ADMINISTRATOR: all
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'ADMINISTRATOR'
    AND p.name LIKE 'FINANCIAL_DOCUMENT_%'
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

-- FINANCE: full
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'FINANCE'
    AND p.name LIKE 'FINANCIAL_DOCUMENT_%'
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

-- MANAGEMENT: read-only
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'MANAGEMENT'
    AND p.name = 'FINANCIAL_DOCUMENT_READ'
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);