-- ============================================================
-- V8__create_hr_module.sql
--
-- HR module: departments, positions, employees.
--
-- Design notes:
--   - Employee is SEPARATE from User. An employee may or may not
--     have a system login. The link is employees.user_id (nullable).
--     This lets a warehouse worker exist without a login, and lets
--     an external auditor log in without being on payroll.
--   - Department and Position are entities (not free-text strings)
--     so each organization can define its own structure. Both are
--     referenced by employees.
--   - Terminating an employee does NOT delete the row. It flips
--     status to TERMINATED and deactivates the linked user (if any).
--     Historical records must survive for audits, experience
--     letters, and end-of-service settlements.
--   - No tenant_id yet. When multi-tenancy lands, this table gets
--     the same treatment as the rest of the schema.
-- ============================================================

SET search_path TO edms;

-- ==================== DEPARTMENTS ====================
CREATE TABLE departments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code VARCHAR(20) NOT NULL UNIQUE,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(500),
    manager_id UUID,  -- FK added after employees table exists (circular)
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100)
);

CREATE INDEX idx_departments_code ON departments (code);
CREATE INDEX idx_departments_active ON departments (is_active);

-- ==================== POSITIONS ====================
CREATE TABLE positions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code VARCHAR(20) NOT NULL UNIQUE,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(500),
    grade VARCHAR(20),  -- optional job grade/band, e.g. "G1", "G2"
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100)
);

CREATE INDEX idx_positions_code ON positions (code);
CREATE INDEX idx_positions_active ON positions (is_active);

-- ==================== EMPLOYEES ====================
CREATE TABLE employees (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    employee_code VARCHAR(20) NOT NULL UNIQUE,

    -- ---- Personal information ----
    first_name VARCHAR(100) NOT NULL,
    last_name VARCHAR(100) NOT NULL,
    full_name_ar VARCHAR(200),
    national_id VARCHAR(50) UNIQUE,
    date_of_birth DATE,
    gender VARCHAR(10),
    nationality VARCHAR(100),
    marital_status VARCHAR(20),
    phone VARCHAR(50),
    email VARCHAR(150),
    address VARCHAR(500),
    emergency_contact_name VARCHAR(150),
    emergency_contact_phone VARCHAR(50),

    -- ---- Employment information ----
    hire_date DATE NOT NULL,
    employment_type VARCHAR(20) NOT NULL DEFAULT 'FULL_TIME',
    contract_end_date DATE,
    probation_end_date DATE,
    department_id UUID REFERENCES departments(id) ON DELETE SET NULL,
    position_id UUID REFERENCES positions(id) ON DELETE SET NULL,
    manager_id UUID REFERENCES employees(id) ON DELETE SET NULL,
    work_location VARCHAR(200),

    -- ---- Financial information ----
    base_salary NUMERIC(19,4),
    salary_currency VARCHAR(3) NOT NULL DEFAULT 'EGP',
    bank_name VARCHAR(200),
    bank_account VARCHAR(100),
    social_insurance_number VARCHAR(50),

    -- ---- System access (nullable — an employee may not have a login) ----
    user_id UUID REFERENCES users(id) ON DELETE SET NULL,

    -- ---- Status ----
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    termination_date DATE,
    termination_reason VARCHAR(500),

    -- ---- Standard audit columns (matches BaseEntity) ----
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100)
);

CREATE INDEX idx_employees_code ON employees (employee_code);
CREATE INDEX idx_employees_department ON employees (department_id);
CREATE INDEX idx_employees_position ON employees (position_id);
CREATE INDEX idx_employees_manager ON employees (manager_id);
CREATE INDEX idx_employees_user ON employees (user_id);
CREATE INDEX idx_employees_status ON employees (status);
CREATE INDEX idx_employees_active ON employees (is_active);
CREATE INDEX idx_employees_hire_date ON employees (hire_date);
CREATE INDEX idx_employees_email ON employees (email);
CREATE INDEX idx_employees_national_id ON employees (national_id);

-- ==================== CIRCULAR FK: departments.manager_id → employees ====================
ALTER TABLE departments
    ADD CONSTRAINT fk_departments_manager
    FOREIGN KEY (manager_id) REFERENCES employees(id) ON DELETE SET NULL;

-- ==================== HR DOCUMENT TYPES ====================
INSERT INTO document_types (id, code, name, description) VALUES
    (gen_random_uuid(), 'OFFER_LETTER',         'Offer Letter',         'Job offer letter issued to a candidate'),
    (gen_random_uuid(), 'EMPLOYMENT_CONTRACT',  'Employment Contract',  'Formal employment contract between company and employee'),
    (gen_random_uuid(), 'PAYSLIP',              'Payslip',              'Monthly salary slip for one employee'),
    (gen_random_uuid(), 'EXPERIENCE_LETTER',    'Experience Letter',    'Certificate of employment for a departing/ex-employee'),
    (gen_random_uuid(), 'WARNING_LETTER',       'Warning Letter',       'Disciplinary warning issued to an employee')
ON CONFLICT (code) DO NOTHING;

-- ==================== HR PERMISSIONS ====================
INSERT INTO permissions (id, name, description) VALUES
    (gen_random_uuid(), 'DEPARTMENT_READ',          'Can view departments'),
    (gen_random_uuid(), 'DEPARTMENT_CREATE',        'Can create departments'),
    (gen_random_uuid(), 'DEPARTMENT_UPDATE',        'Can update departments'),
    (gen_random_uuid(), 'DEPARTMENT_DELETE',        'Can delete departments'),
    (gen_random_uuid(), 'DEPARTMENT_VIEW_DELETED',  'Can view deleted departments'),
    (gen_random_uuid(), 'DEPARTMENT_PURGE',         'Can permanently purge departments'),

    (gen_random_uuid(), 'POSITION_READ',            'Can view positions'),
    (gen_random_uuid(), 'POSITION_CREATE',          'Can create positions'),
    (gen_random_uuid(), 'POSITION_UPDATE',          'Can update positions'),
    (gen_random_uuid(), 'POSITION_DELETE',          'Can delete positions'),
    (gen_random_uuid(), 'POSITION_VIEW_DELETED',    'Can view deleted positions'),
    (gen_random_uuid(), 'POSITION_PURGE',           'Can permanently purge positions'),

    (gen_random_uuid(), 'EMPLOYEE_READ',            'Can view employees'),
    (gen_random_uuid(), 'EMPLOYEE_CREATE',          'Can create employees'),
    (gen_random_uuid(), 'EMPLOYEE_UPDATE',          'Can update employees'),
    (gen_random_uuid(), 'EMPLOYEE_DELETE',          'Can soft-delete employees'),
    (gen_random_uuid(), 'EMPLOYEE_VIEW_DELETED',    'Can view deleted employees'),
    (gen_random_uuid(), 'EMPLOYEE_PURGE',           'Can permanently purge employees'),
    (gen_random_uuid(), 'EMPLOYEE_TERMINATE',       'Can terminate an employee')
ON CONFLICT (name) DO NOTHING;

-- ==================== ROLE ASSIGNMENTS ====================
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'ADMINISTRATOR'
    AND (p.name LIKE 'DEPARTMENT_%' OR p.name LIKE 'POSITION_%' OR p.name LIKE 'EMPLOYEE_%')
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name = 'DOCUMENTATION'
    AND p.name IN (
        'DEPARTMENT_READ', 'DEPARTMENT_CREATE', 'DEPARTMENT_UPDATE', 'DEPARTMENT_DELETE',
        'POSITION_READ',   'POSITION_CREATE',   'POSITION_UPDATE',   'POSITION_DELETE',
        'EMPLOYEE_READ',   'EMPLOYEE_CREATE',   'EMPLOYEE_UPDATE',   'EMPLOYEE_DELETE', 'EMPLOYEE_TERMINATE'
    )
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p
WHERE r.name IN ('SALES', 'LOGISTICS', 'FINANCE', 'MANAGEMENT')
    AND p.name IN ('EMPLOYEE_READ', 'DEPARTMENT_READ', 'POSITION_READ')
    AND NOT EXISTS (SELECT 1 FROM role_permissions rp
                    WHERE rp.role_id = r.id AND rp.permission_id = p.id);