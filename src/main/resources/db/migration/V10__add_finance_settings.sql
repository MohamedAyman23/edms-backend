-- ============================================================
-- V10__add_finance_settings.sql
--
-- Two changes:
--   1. Drop companies.base_currency — it was added by mistake in
--      V9. The companies table is a user-managed list of business
--      counterparties, not tenant configuration. base_currency
--      now lives in finance_settings (below).
--   2. Add finance_settings — tenant-level finance configuration.
--      Single row today. When the SaaS layer lands, this table
--      gets a tenant_id column with a UNIQUE constraint so there
--      is exactly one row per tenant.
--
-- Why a dedicated table instead of columns on companies:
--   - companies is business data the tenant maintains. It has
--     many rows. Configuration belongs on a singleton.
--   - finance_settings will be tenant-scoped in the SaaS layer;
--     companies stays tenant-owned but not config-shaped.
-- ============================================================

SET search_path TO edms;

-- ============================================================
-- 1. Remove companies.base_currency
-- ============================================================
ALTER TABLE companies
    DROP COLUMN IF EXISTS base_currency;

-- ============================================================
-- 2. FINANCE SETTINGS — tenant-level finance configuration
-- ============================================================
CREATE TABLE finance_settings (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    -- The currency all cross-currency reporting converts to.
    -- EGP for an Egyptian exporter, AED for a UAE company, etc.
    -- Every dashboard total and every aging report displays in
    -- this currency, converting payments/expenses via their
    -- stored base_amount.
    base_currency VARCHAR(3) NOT NULL DEFAULT 'EGP',

    -- 1 = January. Gulf companies commonly use 7 (July) for
    -- fiscal year reporting. Egypt defaults to 1.
    fiscal_year_start_month INT NOT NULL DEFAULT 1,

    -- Prefills VAT on new expenses and invoices. Null means the
    -- user enters it every time (also a valid configuration).
    default_vat_rate NUMERIC(5,2),

    -- Prefills payment terms on new invoices. Null means the user
    -- picks each time. 30 = Net 30, 0 = due on receipt.
    default_payment_terms_days INT,

    -- Standard audit + BaseEntity parity
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100),

    -- Guard rails
    CONSTRAINT ck_finance_settings_fiscal_month
        CHECK (fiscal_year_start_month BETWEEN 1 AND 12),
    CONSTRAINT ck_finance_settings_vat_rate
        CHECK (default_vat_rate IS NULL OR (default_vat_rate >= 0 AND default_vat_rate <= 100)),
    CONSTRAINT ck_finance_settings_payment_days
        CHECK (default_payment_terms_days IS NULL OR default_payment_terms_days >= 0)
);

-- Seed the single row so readers always find one.
INSERT INTO finance_settings (base_currency)
SELECT 'EGP'
WHERE NOT EXISTS (SELECT 1 FROM finance_settings);

-- ============================================================
-- 3. PERMISSIONS
-- ============================================================
INSERT INTO permissions (id, name, description) VALUES
    (gen_random_uuid(), 'FINANCE_SETTINGS_READ',   'Can view finance settings'),
    (gen_random_uuid(), 'FINANCE_SETTINGS_UPDATE', 'Can update finance settings')
ON CONFLICT (name) DO NOTHING;

-- ADMINISTRATOR: full access
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'ADMINISTRATOR'
    AND p.name IN ('FINANCE_SETTINGS_READ', 'FINANCE_SETTINGS_UPDATE')
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

-- FINANCE: full access
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'FINANCE'
    AND p.name IN ('FINANCE_SETTINGS_READ', 'FINANCE_SETTINGS_UPDATE')
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

-- MANAGEMENT: read-only
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'MANAGEMENT'
    AND p.name = 'FINANCE_SETTINGS_READ'
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);