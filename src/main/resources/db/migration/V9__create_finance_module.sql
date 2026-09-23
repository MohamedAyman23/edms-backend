-- ============================================================
-- V9__create_finance_module.sql
--
-- Finance module: payments, expenses, and the two user-defined
-- lookups they depend on (expense_categories, payment_methods).
-- Extends `banks` with the columns the Bank Accounts form needs,
-- adds `base_currency` to companies for FX reporting, and adds
-- a single-row finance_summary table for dashboard reads.
--
-- Design notes:
--   - Lookup tables (expense_categories, payment_methods) start
--     EMPTY. Same as payment_terms, shipping_terms, incoterms,
--     container_types, etc. in V1 — the tenant defines their own.
--   - Every transactional money row stores BOTH its native
--     currency amount and its base-currency equivalent. This is
--     the FX snapshot: a March 15 payment at 1.09 doesn't move
--     when EUR moves on March 20.
--   - `banks.is_primary` is per-currency, enforced by a partial
--     unique index — at most one primary USD account, one
--     primary EUR account, etc.
--   - The finance_summary table is read once per dashboard load,
--     avoiding SUM-over-transactions on every refresh. Updated
--     transactionally by PaymentService / ExpenseService.
--   - No tenant_id. When the SaaS layer lands, a later migration
--     adds tenant_id to every table and rebuilds indexes with it
--     leading. See team notes.
-- ============================================================

SET search_path TO edms;

-- ============================================================
-- 1. COMPANIES — base/home currency for FX reporting
-- ============================================================
-- Single default today. In the future multi-tenant world this
-- becomes per-tenant.
ALTER TABLE companies
    ADD COLUMN base_currency VARCHAR(3) NOT NULL DEFAULT 'EGP';

-- ============================================================
-- 2. BANKS — the Bank Accounts form needs these three
-- ============================================================
ALTER TABLE banks
    ADD COLUMN account_name VARCHAR(200),
    ADD COLUMN currency VARCHAR(3) NOT NULL DEFAULT 'EGP',
    ADD COLUMN is_primary BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX idx_banks_currency ON banks (currency);

-- At most one primary bank account per currency (per tenant, when
-- multi-tenancy lands). Partial index so soft-deleted rows don't
-- block setting a new primary.
CREATE UNIQUE INDEX uk_banks_primary_per_currency
    ON banks (currency)
    WHERE is_primary = TRUE AND is_active = TRUE;

-- ============================================================
-- 3. EXPENSE CATEGORIES — user-defined lookup
-- ============================================================
CREATE TABLE expense_categories (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code VARCHAR(20) NOT NULL UNIQUE,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(500),
    -- Optional accounting hint; if set, prefills VAT on new expenses
    -- of this category. Null = user enters it each time.
    default_vat_rate NUMERIC(5,2),
    sort_order INT NOT NULL DEFAULT 0,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100)
);

CREATE INDEX idx_expense_categories_code ON expense_categories (code);
CREATE INDEX idx_expense_categories_active ON expense_categories (is_active);

-- ============================================================
-- 4. PAYMENT METHODS — user-defined lookup
-- ============================================================
CREATE TABLE payment_methods (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code VARCHAR(20) NOT NULL UNIQUE,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(500),
    -- Bank Transfer / LC / Cheque need a reference number; Cash
    -- does not. The frontend hides the Ref field when false.
    requires_reference BOOLEAN NOT NULL DEFAULT FALSE,
    sort_order INT NOT NULL DEFAULT 0,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100)
);

CREATE INDEX idx_payment_methods_code ON payment_methods (code);
CREATE INDEX idx_payment_methods_active ON payment_methods (is_active);

-- ============================================================
-- 5. PAYMENTS — customer payments against invoices
-- ============================================================
-- One row = one payment against one invoice. Multi-invoice
-- settlement (customer pays $100k to clear 3 invoices) is
-- modeled by creating N payments — one per invoice — with the
-- same reference number and date. Splitting via a join table
-- is a future enhancement if needed.
CREATE TABLE payments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_number VARCHAR(50) NOT NULL UNIQUE,

    -- The invoice being settled. Proforma or Commercial — both
    -- live in generated_documents with a document_type.
    invoice_document_id UUID REFERENCES generated_documents(id),

    -- Money (native)
    amount NUMERIC(19,4) NOT NULL,
    currency VARCHAR(3) NOT NULL,

    -- Money (base-currency snapshot at time of receipt)
    fx_rate_to_base NUMERIC(18,6),
    base_amount NUMERIC(19,4),

    -- When & how
    payment_date DATE NOT NULL,
    payment_method_id UUID REFERENCES payment_methods(id),
    reference_number VARCHAR(100),
    -- Which of our bank accounts received it (nullable — cash/other)
    bank_account_id UUID REFERENCES banks(id),

    -- Status. Terminal states: CLEARED, FAILED, CANCELLED.
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',

    notes VARCHAR(1000),

    -- Standard audit
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100),

    CONSTRAINT ck_payments_status
        CHECK (status IN ('PENDING', 'CLEARED', 'FAILED', 'CANCELLED'))
);

-- ---- Basic lookups ----
CREATE INDEX idx_payments_number ON payments (payment_number);
CREATE INDEX idx_payments_invoice ON payments (invoice_document_id);
CREATE INDEX idx_payments_date ON payments (payment_date);
CREATE INDEX idx_payments_status ON payments (status);
CREATE INDEX idx_payments_method ON payments (payment_method_id);
CREATE INDEX idx_payments_bank ON payments (bank_account_id);
CREATE INDEX idx_payments_active ON payments (is_active);

-- ---- Reporting indexes ----

-- Aging report + "cleared last 30 days" — the most-used finance query.
-- Composite so the planner walks the index in order without a sort.
CREATE INDEX idx_payments_status_date ON payments (status, payment_date DESC);

-- Cash in transit: SUM(amount) GROUP BY currency WHERE status = 'PENDING'.
CREATE INDEX idx_payments_currency_status ON payments (currency, status);

-- "Is this invoice paid?" — the hot single-row read from the
-- receivables pipeline. INCLUDE(amount) makes it a covering index,
-- so the sum is answered from the index alone with no heap fetch.
CREATE INDEX idx_payments_invoice_status_covering
    ON payments (invoice_document_id, status)
    INCLUDE (amount);

-- Recent-transactions list, keyset-paginated. Supports
-- WHERE (created_at, id) < (?, ?) ORDER BY created_at DESC, id DESC
CREATE INDEX idx_payments_created_desc ON payments (created_at DESC, id DESC);

-- Method-wise totals: SUM(amount) GROUP BY payment_method_id.
CREATE INDEX idx_payments_method_status ON payments (payment_method_id, status);

-- ============================================================
-- 6. EXPENSES — company expenses
-- ============================================================
CREATE TABLE expenses (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    expense_number VARCHAR(50) NOT NULL UNIQUE,

    -- Category is required (defined by the tenant)
    category_id UUID NOT NULL REFERENCES expense_categories(id),

    -- Optional linkage to a business object. Deliberately
    -- polymorphic + denormalized label, because an expense might
    -- reference a shipment, a container, a department, an order,
    -- or nothing at all (pure overhead).
    linked_entity_type VARCHAR(30),
        -- SHIPMENT / CONTAINER / DEPARTMENT / ORDER / OTHER
    linked_entity_id UUID,
    linked_entity_label VARCHAR(200),   -- denormalized display label

    -- Vendor (free text so users can record expenses before the
    -- supplier exists in the system; optional structured link)
    vendor_name VARCHAR(200),
    supplier_id UUID REFERENCES suppliers(id),

    -- Money (native)
    amount NUMERIC(19,4) NOT NULL,
    currency VARCHAR(3) NOT NULL,

    -- VAT (user-entered; no tax engine)
    vat_rate NUMERIC(5,2),
    vat_amount NUMERIC(19,4),

    -- Money (base-currency snapshot)
    fx_rate_to_base NUMERIC(18,6),
    base_amount NUMERIC(19,4),

    -- When
    expense_date DATE NOT NULL,

    -- How it was paid (nullable — could be unpaid)
    payment_method_id UUID REFERENCES payment_methods(id),
    reference_number VARCHAR(100),
    bank_account_id UUID REFERENCES banks(id),

    -- Receipt attachment (R2 storage)
    receipt_storage_key VARCHAR(500),
    receipt_mime_type VARCHAR(100),
    receipt_file_size BIGINT,

    -- Status. Terminal: PAID, CANCELLED.
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',

    description VARCHAR(500),
    notes VARCHAR(1000),

    -- Standard audit
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100),

    CONSTRAINT ck_expenses_status
        CHECK (status IN ('PENDING', 'PAID', 'CANCELLED'))
);

-- ---- Basic lookups ----
CREATE INDEX idx_expenses_number ON expenses (expense_number);
CREATE INDEX idx_expenses_category ON expenses (category_id);
CREATE INDEX idx_expenses_entity_type ON expenses (linked_entity_type);
CREATE INDEX idx_expenses_entity_id ON expenses (linked_entity_id);
CREATE INDEX idx_expenses_entity_pair ON expenses (linked_entity_type, linked_entity_id);
CREATE INDEX idx_expenses_vendor ON expenses (vendor_name);
CREATE INDEX idx_expenses_supplier ON expenses (supplier_id);
CREATE INDEX idx_expenses_date ON expenses (expense_date);
CREATE INDEX idx_expenses_status ON expenses (status);
CREATE INDEX idx_expenses_active ON expenses (is_active);

-- ---- Reporting indexes ----

-- Pending/payable report + expenses by date range.
CREATE INDEX idx_expenses_status_date ON expenses (status, expense_date DESC);

-- Category-wise monthly spend.
CREATE INDEX idx_expenses_category_date ON expenses (category_id, expense_date DESC);

-- Cash-out grouped by currency.
CREATE INDEX idx_expenses_currency_status ON expenses (currency, status);

-- Recent transactions list, keyset-paginated.
CREATE INDEX idx_expenses_created_desc ON expenses (created_at DESC, id DESC);

-- ============================================================
-- 7. FINANCE SUMMARY — single row for the current install
-- ============================================================
-- The dashboard reads ONE row instead of running SUM over
-- payments and expenses on every refresh. Updated by
-- FinanceSummaryService.recalculate() called from PaymentService
-- and ExpenseService on every create/update/delete.
--
-- Multi-tenancy note: when tenant_id is added later, this table
-- gets exactly one row per tenant. The unique constraint on
-- tenant_id enforces that.
CREATE TABLE finance_summary (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    base_currency VARCHAR(3) NOT NULL DEFAULT 'EGP',

    outstanding_receivables_base NUMERIC(19,4) NOT NULL DEFAULT 0,
    upcoming_payables_base       NUMERIC(19,4) NOT NULL DEFAULT 0,
    cash_in_transit_base         NUMERIC(19,4) NOT NULL DEFAULT 0,

    -- Aging buckets for the receivables report
    receivables_0_30_base   NUMERIC(19,4) NOT NULL DEFAULT 0,
    receivables_31_60_base  NUMERIC(19,4) NOT NULL DEFAULT 0,
    receivables_61_90_base  NUMERIC(19,4) NOT NULL DEFAULT 0,
    receivables_90_plus_base NUMERIC(19,4) NOT NULL DEFAULT 0,

    last_recalculated_at TIMESTAMPTZ NOT NULL DEFAULT now(),

    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100)
);

-- Seed one row so the dashboard always has something to read.
INSERT INTO finance_summary (base_currency)
SELECT 'EGP'
WHERE NOT EXISTS (SELECT 1 FROM finance_summary);

-- ============================================================
-- 8. INVOICE-SIDE INDEX FOR RECEIVABLES / AGING
-- ============================================================
-- The receivables and aging reports filter generated_documents
-- by type (invoice types) + status (ISSUED, etc), sorted by
-- date. Composite index makes those queries index-only on the
-- document side.
CREATE INDEX idx_gendocs_type_status_created
    ON generated_documents (document_type_id, status, created_at DESC)
    WHERE is_active = TRUE;

-- ============================================================
-- 9. PERMISSIONS
-- ============================================================
INSERT INTO permissions (id, name, description) VALUES
    -- Payments
    (gen_random_uuid(), 'PAYMENT_READ',           'Can view payments'),
    (gen_random_uuid(), 'PAYMENT_CREATE',         'Can record payments'),
    (gen_random_uuid(), 'PAYMENT_UPDATE',         'Can update payments'),
    (gen_random_uuid(), 'PAYMENT_DELETE',         'Can delete payments'),
    (gen_random_uuid(), 'PAYMENT_VIEW_DELETED',   'Can view deleted payments'),
    (gen_random_uuid(), 'PAYMENT_PURGE',          'Can permanently purge payments'),

    -- Expenses
    (gen_random_uuid(), 'EXPENSE_READ',           'Can view expenses'),
    (gen_random_uuid(), 'EXPENSE_CREATE',         'Can record expenses'),
    (gen_random_uuid(), 'EXPENSE_UPDATE',         'Can update expenses'),
    (gen_random_uuid(), 'EXPENSE_DELETE',         'Can delete expenses'),
    (gen_random_uuid(), 'EXPENSE_VIEW_DELETED',   'Can view deleted expenses'),
    (gen_random_uuid(), 'EXPENSE_PURGE',          'Can permanently purge expenses'),

    -- Expense Categories (lookup)
    (gen_random_uuid(), 'EXPENSE_CATEGORY_READ',          'Can view expense categories'),
    (gen_random_uuid(), 'EXPENSE_CATEGORY_CREATE',        'Can create expense categories'),
    (gen_random_uuid(), 'EXPENSE_CATEGORY_UPDATE',        'Can update expense categories'),
    (gen_random_uuid(), 'EXPENSE_CATEGORY_DELETE',        'Can delete expense categories'),
    (gen_random_uuid(), 'EXPENSE_CATEGORY_VIEW_DELETED',  'Can view deleted expense categories'),
    (gen_random_uuid(), 'EXPENSE_CATEGORY_PURGE',         'Can permanently purge expense categories'),

    -- Payment Methods (lookup)
    (gen_random_uuid(), 'PAYMENT_METHOD_READ',            'Can view payment methods'),
    (gen_random_uuid(), 'PAYMENT_METHOD_CREATE',          'Can create payment methods'),
    (gen_random_uuid(), 'PAYMENT_METHOD_UPDATE',          'Can update payment methods'),
    (gen_random_uuid(), 'PAYMENT_METHOD_DELETE',          'Can delete payment methods'),
    (gen_random_uuid(), 'PAYMENT_METHOD_VIEW_DELETED',    'Can view deleted payment methods'),
    (gen_random_uuid(), 'PAYMENT_METHOD_PURGE',           'Can permanently purge payment methods'),

    -- Finance summary / reporting
    (gen_random_uuid(), 'FINANCE_SUMMARY_READ',           'Can view the finance dashboard'),
    (gen_random_uuid(), 'FINANCE_REPORT_READ',            'Can view finance reports (aging, etc.)')
ON CONFLICT (name) DO NOTHING;

-- ============================================================
-- 10. ROLE ASSIGNMENTS
-- ============================================================

-- ADMINISTRATOR: everything finance-related
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'ADMINISTRATOR'
    AND (p.name LIKE 'PAYMENT_%' OR p.name LIKE 'EXPENSE_%' OR p.name LIKE 'FINANCE_%')
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

-- FINANCE: full access to finance + lookups
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'FINANCE'
    AND p.name IN (
        'PAYMENT_READ', 'PAYMENT_CREATE', 'PAYMENT_UPDATE', 'PAYMENT_DELETE',
        'EXPENSE_READ', 'EXPENSE_CREATE', 'EXPENSE_UPDATE', 'EXPENSE_DELETE',
        'EXPENSE_CATEGORY_READ', 'EXPENSE_CATEGORY_CREATE', 'EXPENSE_CATEGORY_UPDATE', 'EXPENSE_CATEGORY_DELETE',
        'PAYMENT_METHOD_READ',   'PAYMENT_METHOD_CREATE',   'PAYMENT_METHOD_UPDATE',   'PAYMENT_METHOD_DELETE',
        'BANK_READ', 'BANK_CREATE', 'BANK_UPDATE', 'BANK_DELETE',
        'FINANCE_SUMMARY_READ', 'FINANCE_REPORT_READ'
    )
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

-- DOCUMENTATION: read-only on payments/expenses + lookups + summary
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'DOCUMENTATION'
    AND p.name IN (
        'PAYMENT_READ', 'EXPENSE_READ',
        'EXPENSE_CATEGORY_READ', 'PAYMENT_METHOD_READ',
        'FINANCE_SUMMARY_READ'
    )
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

-- SALES: read-only on payments (they care that customers paid)
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'SALES'
    AND p.name IN ('PAYMENT_READ', 'FINANCE_SUMMARY_READ')
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

-- LOGISTICS: read-only on expenses (they incur logistics expenses)
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'LOGISTICS'
    AND p.name IN ('EXPENSE_READ', 'EXPENSE_CATEGORY_READ')
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

-- MANAGEMENT: read-only on all finance data
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'MANAGEMENT'
    AND p.name IN (
        'PAYMENT_READ', 'EXPENSE_READ',
        'EXPENSE_CATEGORY_READ', 'PAYMENT_METHOD_READ',
        'FINANCE_SUMMARY_READ', 'FINANCE_REPORT_READ'
    )
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);