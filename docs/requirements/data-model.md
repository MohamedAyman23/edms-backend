# Data model

Generated on 2026-10-19 from the working tree (branch `main`, HEAD `cc32464` plus uncommitted work) by reading the source and by migrating a disposable Testcontainers PostgreSQL 16 database to V32 (the deployed chain). Regenerate rather than hand-edit; status legend in [the documentation index](../DOCUMENTATION-INDEX.md#status-legend).

Schema `edms`, **64 tables** (plus `flyway_schema_history`) after migrations V1-V32. V33 (`bulk_generation_*`) is parked outside the migration classpath in `specs/012-bulk-generation-ledger/parked-c7/` and is not part of the chain (Spec 011 §31 BC-D1, BC-D4). Every business table carries the `BaseEntity` columns `id` (UUID), `is_active` (soft delete), `user_status`, `version` (optimistic lock), `created_at`, `updated_at`, `created_by`, `updated_by`. Status: **verified implemented** (read from a migrated database).

| Table | Columns | JPA entity | FKs | Unique indexes |
|---|---|---|---|---|
| [audit_logs](#audit_logs) | 16 | yes | 1 | 1 |
| [banks](#banks) | 17 | yes | 0 | 2 |
| [certificate_types](#certificate_types) | 10 | yes | 0 | 2 |
| [companies](#companies) | 17 | yes | 0 | 1 |
| [consignees](#consignees) | 12 | yes | 0 | 1 |
| [container_types](#container_types) | 10 | yes | 0 | 2 |
| [containers](#containers) | 15 | yes | 2 | 1 |
| [countries](#countries) | 10 | yes | 0 | 3 |
| [currencies](#currencies) | 11 | yes | 0 | 2 |
| [customers](#customers) | 20 | yes | 0 | 3 |
| [customs_brokers](#customs_brokers) | 10 | yes | 0 | 1 |
| [departments](#departments) | 12 | yes | 1 | 2 |
| [document_selections](#document_selections) | 12 | yes | 1 | 1 |
| [document_templates](#document_templates) | 13 | yes | 1 | 1 |
| [document_types](#document_types) | 13 | yes | 1 | 2 |
| [email_attachments](#email_attachments) | 17 | yes | 2 | 1 |
| [email_messages](#email_messages) | 23 | yes | 2 | 1 |
| [email_recipients](#email_recipients) | 12 | yes | 1 | 1 |
| [email_templates](#email_templates) | 12 | yes | 0 | 2 |
| [employees](#employees) | 39 | yes | 4 | 3 |
| [expense_categories](#expense_categories) | 13 | yes | 0 | 2 |
| [expenses](#expenses) | 31 | **no** (join table or schema only) | 4 | 2 |
| [finance_settings](#finance_settings) | 12 | yes | 0 | 1 |
| [finance_summary](#finance_summary) | 17 | yes | 0 | 1 |
| [financial_documents](#financial_documents) | 22 | yes | 1 | 3 |
| [freight_forwarders](#freight_forwarders) | 12 | yes | 0 | 2 |
| [generated_documents](#generated_documents) | 25 | yes | 3 | 2 |
| [government_files](#government_files) | 15 | yes | 1 | 1 |
| [incoterms](#incoterms) | 10 | yes | 0 | 2 |
| [inspection_companies](#inspection_companies) | 10 | yes | 0 | 2 |
| [notify_parties](#notify_parties) | 12 | yes | 0 | 1 |
| [numbering_configurations](#numbering_configurations) | 16 | yes | 1 | 2 |
| [order_items](#order_items) | 19 | yes | 2 | 1 |
| [orders](#orders) | 21 | yes | 1 | 2 |
| [outbox_messages](#outbox_messages) | 10 | yes | 0 | 1 |
| [packing_types](#packing_types) | 10 | yes | 0 | 2 |
| [password_reset_tokens](#password_reset_tokens) | 12 | yes | 1 | 2 |
| [payment_methods](#payment_methods) | 13 | yes | 0 | 2 |
| [payment_terms](#payment_terms) | 10 | yes | 0 | 2 |
| [payments](#payments) | 20 | **no** (join table or schema only) | 3 | 2 |
| [permissions](#permissions) | 10 | yes | 0 | 2 |
| [ports](#ports) | 12 | yes | 0 | 2 |
| [positions](#positions) | 12 | yes | 0 | 2 |
| [product_specifications](#product_specifications) | 19 | yes | 0 | 1 |
| [products](#products) | 17 | yes | 0 | 2 |
| [refresh_tokens](#refresh_tokens) | 11 | yes | 1 | 2 |
| [role_permissions](#role_permissions) | 10 | **no** (join table or schema only) | 2 | 2 |
| [roles](#roles) | 11 | yes | 0 | 2 |
| [sequence_numbers](#sequence_numbers) | 2 | **no** (join table or schema only) | 0 | 1 |
| [shipment_document_selections](#shipment_document_selections) | 10 | yes | 2 | 2 |
| [shipment_documents](#shipment_documents) | 2 | **no** (join table or schema only) | 2 | 1 |
| [shipments](#shipments) | 28 | yes | 9 | 2 |
| [shipping_lines](#shipping_lines) | 11 | yes | 0 | 1 |
| [shipping_marks](#shipping_marks) | 11 | yes | 0 | 1 |
| [shipping_terms](#shipping_terms) | 10 | yes | 0 | 2 |
| [signatures](#signatures) | 14 | yes | 0 | 2 |
| [standard_clauses](#standard_clauses) | 11 | yes | 0 | 1 |
| [suppliers](#suppliers) | 15 | yes | 0 | 3 |
| [system_settings](#system_settings) | 11 | yes | 0 | 2 |
| [template_versions](#template_versions) | 17 | yes | 2 | 2 |
| [templates](#templates) | 12 | yes | 2 | 2 |
| [units_of_measure](#units_of_measure) | 10 | yes | 0 | 2 |
| [user_roles](#user_roles) | 10 | yes | 2 | 2 |
| [users](#users) | 15 | yes | 0 | 3 |

## audit_logs

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| entity_type | character varying(50) | no |  |
| entity_id | character varying(50) | no |  |
| action | character varying(50) | no |  |
| old_value | text | yes |  |
| new_value | text | yes |  |
| user_id | uuid | yes |  |
| user_name | character varying(100) | yes |  |
| ip_address | character varying(45) | yes |  |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `audit_logs_user_id_fkey` FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE SET NULL

Unique: `audit_logs_pkey` (id)

## banks

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| bank_name | character varying(200) | no |  |
| branch | character varying(150) | yes |  |
| swift_code | character varying(20) | yes |  |
| account_number | character varying(50) | yes |  |
| iban | character varying(50) | yes |  |
| beneficiary_name | character varying(200) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |
| account_name | character varying(200) | yes |  |
| currency | character varying(3) | no | 'EGP'::character varying |
| is_primary | boolean | no | false |

Unique: `banks_pkey` (id); `uk_banks_primary_per_currency` (currency) WHERE ((is_primary = true) AND (is_active = true))

## certificate_types

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| name | character varying(150) | no |  |
| description | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `certificate_types_name_key` (name); `certificate_types_pkey` (id)

## companies

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| company_name | character varying(200) | no |  |
| address | character varying(500) | yes |  |
| phone | character varying(50) | yes |  |
| email | character varying(150) | yes |  |
| website | character varying(200) | yes |  |
| tax_registration_no | character varying(100) | yes |  |
| commercial_registration_no | character varying(100) | yes |  |
| export_registration_no | character varying(100) | yes |  |
| logo_url | character varying(500) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `companies_pkey` (id)

## consignees

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| consignee_name | character varying(200) | no |  |
| address | character varying(500) | yes |  |
| country | character varying(100) | yes |  |
| contact_details | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `consignees_pkey` (id)

## container_types

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| code | character varying(20) | no |  |
| description | character varying(200) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `container_types_code_key` (code); `container_types_pkey` (id)

## containers

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| shipment_id | uuid | yes |  |
| container_number | character varying(20) | no |  |
| container_type_id | uuid | yes |  |
| seal_number | character varying(50) | yes |  |
| gross_weight_kg | numeric | yes |  |
| net_weight_kg | numeric | yes |  |
| volume_cbm | numeric | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `containers_container_type_id_fkey` FOREIGN KEY (container_type_id) REFERENCES container_types(id); `containers_shipment_id_fkey` FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE CASCADE

Unique: `containers_pkey` (id)

## countries

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| name | character varying(100) | no |  |
| iso_code | character varying(3) | no |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `countries_iso_code_key` (iso_code); `countries_name_key` (name); `countries_pkey` (id)

## currencies

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| code | character varying(3) | no |  |
| name | character varying(100) | no |  |
| exchange_rate | numeric | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `currencies_code_key` (code); `currencies_pkey` (id)

## customers

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| customer_code | character varying(50) | no |  |
| company_name | character varying(200) | no |  |
| country | character varying(100) | yes |  |
| city | character varying(100) | yes |  |
| address | character varying(500) | yes |  |
| contact_person | character varying(150) | yes |  |
| email | character varying(150) | yes |  |
| phone | character varying(50) | yes |  |
| tax_number | character varying(100) | yes |  |
| preferred_currency | character varying(10) | yes |  |
| preferred_payment_terms | character varying(100) | yes |  |
| preferred_incoterm | character varying(10) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `customers_customer_code_key` (customer_code); `customers_pkey` (id); `uk_customers_email_active` (email) WHERE ((is_active = true) AND (email IS NOT NULL) AND ((email)::text !~ '^[\u0009-\u000D\u001C-\u0020\u1680\u2000-\u2006\u2008-\u200A\u2028\u2029\u205F\u3000]*$'::text))

## customs_brokers

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| company_name | character varying(200) | no |  |
| contact_details | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `customs_brokers_pkey` (id)

## departments

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| code | character varying(20) | no |  |
| name | character varying(150) | no |  |
| description | character varying(500) | yes |  |
| manager_id | uuid | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `fk_departments_manager` FOREIGN KEY (manager_id) REFERENCES employees(id) ON DELETE SET NULL

Unique: `departments_code_key` (code); `departments_pkey` (id)

## document_selections

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| generated_document_id | uuid | no |  |
| table_name | character varying(100) | no |  |
| row_ids | jsonb | no |  |
| field_names | jsonb | no |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `document_selections_generated_document_id_fkey` FOREIGN KEY (generated_document_id) REFERENCES generated_documents(id) ON DELETE CASCADE

Unique: `document_selections_pkey` (id)

## document_templates

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| document_type_id | uuid | no |  |
| name | character varying(100) | no |  |
| description | character varying(300) | yes |  |
| content | text | no |  |
| template_version | character varying(20) | no | '1.0'::character varying |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `document_templates_document_type_id_fkey` FOREIGN KEY (document_type_id) REFERENCES document_types(id) ON DELETE CASCADE

Unique: `document_templates_pkey` (id)

## document_types

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| code | character varying(20) | no |  |
| name | character varying(100) | no |  |
| description | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |
| default_template_id | uuid | yes |  |
| shipment_default | boolean | no | false |

Foreign keys: `document_types_default_template_id_fkey` FOREIGN KEY (default_template_id) REFERENCES templates(id) ON DELETE SET NULL

Unique: `document_types_code_key` (code); `document_types_pkey` (id)

## email_attachments

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| email_id | uuid | no |  |
| source_type | character varying(20) | no |  |
| document_id | uuid | yes |  |
| document_version | character varying(20) | yes |  |
| storage_key | character varying(500) | no |  |
| file_name | character varying(255) | no |  |
| mime_type | character varying(100) | yes |  |
| size_bytes | bigint | no |  |
| sha256 | character varying(64) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `email_attachments_document_id_fkey` FOREIGN KEY (document_id) REFERENCES generated_documents(id) ON DELETE SET NULL; `email_attachments_email_id_fkey` FOREIGN KEY (email_id) REFERENCES email_messages(id) ON DELETE CASCADE

Unique: `email_attachments_pkey` (id)

Checks: `email_attachments_source_type_check` CHECK (((source_type)::text = 'DOCUMENT'::text))

## email_messages

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| sender_mailbox | character varying(320) | no |  |
| subject | character varying(255) | no |  |
| body_html | text | no |  |
| body_text | text | no |  |
| status | character varying(20) | no | 'QUEUED'::character varying |
| attempts | integer | no | 0 |
| provider | character varying(30) | yes |  |
| provider_message_id | character varying(255) | yes |  |
| last_error | character varying(1000) | yes |  |
| queued_at | timestamp with time zone | no | now() |
| processing_started_at | timestamp with time zone | yes |  |
| sent_at | timestamp with time zone | yes |  |
| failed_at | timestamp with time zone | yes |  |
| shipment_id | uuid | yes |  |
| customer_id | uuid | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `email_messages_customer_id_fkey` FOREIGN KEY (customer_id) REFERENCES customers(id) ON DELETE SET NULL; `email_messages_shipment_id_fkey` FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE SET NULL

Unique: `email_messages_pkey` (id)

Checks: `email_messages_status_check` CHECK (((status)::text = ANY ((ARRAY['QUEUED'::character varying, 'PROCESSING'::character varying, 'SENT'::character varying, 'FAILED'::character varying])::text[])))

## email_recipients

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| email_id | uuid | no |  |
| recipient_type | character varying(3) | no |  |
| address | character varying(320) | no |  |
| display_name | character varying(200) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `email_recipients_email_id_fkey` FOREIGN KEY (email_id) REFERENCES email_messages(id) ON DELETE CASCADE

Unique: `email_recipients_pkey` (id)

Checks: `email_recipients_recipient_type_check` CHECK (((recipient_type)::text = ANY ((ARRAY['TO'::character varying, 'CC'::character varying, 'BCC'::character varying])::text[])))

## email_templates

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| name | character varying(50) | no |  |
| subject | character varying(255) | no |  |
| body | text | no |  |
| description | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `email_templates_name_key` (name); `email_templates_pkey` (id)

## employees

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| employee_code | character varying(20) | no |  |
| first_name | character varying(100) | no |  |
| last_name | character varying(100) | no |  |
| full_name_ar | character varying(200) | yes |  |
| national_id | character varying(50) | yes |  |
| date_of_birth | date | yes |  |
| gender | character varying(10) | yes |  |
| nationality | character varying(100) | yes |  |
| marital_status | character varying(20) | yes |  |
| phone | character varying(50) | yes |  |
| email | character varying(150) | yes |  |
| address | character varying(500) | yes |  |
| emergency_contact_name | character varying(150) | yes |  |
| emergency_contact_phone | character varying(50) | yes |  |
| hire_date | date | no |  |
| employment_type | character varying(20) | no | 'FULL_TIME'::character varying |
| contract_end_date | date | yes |  |
| probation_end_date | date | yes |  |
| department_id | uuid | yes |  |
| position_id | uuid | yes |  |
| manager_id | uuid | yes |  |
| work_location | character varying(200) | yes |  |
| base_salary | numeric | yes |  |
| salary_currency | character varying(3) | no | 'EGP'::character varying |
| bank_name | character varying(200) | yes |  |
| bank_account | character varying(100) | yes |  |
| social_insurance_number | character varying(50) | yes |  |
| user_id | uuid | yes |  |
| status | character varying(20) | no | 'ACTIVE'::character varying |
| termination_date | date | yes |  |
| termination_reason | character varying(500) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `employees_department_id_fkey` FOREIGN KEY (department_id) REFERENCES departments(id) ON DELETE SET NULL; `employees_manager_id_fkey` FOREIGN KEY (manager_id) REFERENCES employees(id) ON DELETE SET NULL; `employees_position_id_fkey` FOREIGN KEY (position_id) REFERENCES positions(id) ON DELETE SET NULL; `employees_user_id_fkey` FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE SET NULL

Unique: `employees_employee_code_key` (employee_code); `employees_national_id_key` (national_id); `employees_pkey` (id)

## expense_categories

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| code | character varying(20) | no |  |
| name | character varying(150) | no |  |
| description | character varying(500) | yes |  |
| default_vat_rate | numeric | yes |  |
| sort_order | integer | no | 0 |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `expense_categories_code_key` (code); `expense_categories_pkey` (id)

## expenses

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| expense_number | character varying(50) | no |  |
| category_id | uuid | no |  |
| linked_entity_type | character varying(30) | yes |  |
| linked_entity_id | uuid | yes |  |
| linked_entity_label | character varying(200) | yes |  |
| vendor_name | character varying(200) | yes |  |
| supplier_id | uuid | yes |  |
| amount | numeric | no |  |
| currency | character varying(3) | no |  |
| vat_rate | numeric | yes |  |
| vat_amount | numeric | yes |  |
| fx_rate_to_base | numeric | yes |  |
| base_amount | numeric | yes |  |
| expense_date | date | no |  |
| payment_method_id | uuid | yes |  |
| reference_number | character varying(100) | yes |  |
| bank_account_id | uuid | yes |  |
| receipt_storage_key | character varying(500) | yes |  |
| receipt_mime_type | character varying(100) | yes |  |
| receipt_file_size | bigint | yes |  |
| status | character varying(20) | no | 'PENDING'::character varying |
| description | character varying(500) | yes |  |
| notes | character varying(1000) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `expenses_bank_account_id_fkey` FOREIGN KEY (bank_account_id) REFERENCES banks(id); `expenses_category_id_fkey` FOREIGN KEY (category_id) REFERENCES expense_categories(id); `expenses_payment_method_id_fkey` FOREIGN KEY (payment_method_id) REFERENCES payment_methods(id); `expenses_supplier_id_fkey` FOREIGN KEY (supplier_id) REFERENCES suppliers(id)

Unique: `expenses_expense_number_key` (expense_number); `expenses_pkey` (id)

Checks: `ck_expenses_status` CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'PAID'::character varying, 'CANCELLED'::character varying])::text[])))

## finance_settings

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| base_currency | character varying(3) | no | 'EGP'::character varying |
| fiscal_year_start_month | integer | no | 1 |
| default_vat_rate | numeric | yes |  |
| default_payment_terms_days | integer | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `finance_settings_pkey` (id)

Checks: `ck_finance_settings_fiscal_month` CHECK (((fiscal_year_start_month >= 1) AND (fiscal_year_start_month <= 12))); `ck_finance_settings_payment_days` CHECK (((default_payment_terms_days IS NULL) OR (default_payment_terms_days >= 0))); `ck_finance_settings_vat_rate` CHECK (((default_vat_rate IS NULL) OR ((default_vat_rate >= (0)::numeric) AND (default_vat_rate <= (100)::numeric))))

## finance_summary

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| base_currency | character varying(3) | no | 'EGP'::character varying |
| outstanding_receivables_base | numeric | no | 0 |
| upcoming_payables_base | numeric | no | 0 |
| cash_in_transit_base | numeric | no | 0 |
| receivables_0_30_base | numeric | no | 0 |
| receivables_31_60_base | numeric | no | 0 |
| receivables_61_90_base | numeric | no | 0 |
| receivables_90_plus_base | numeric | no | 0 |
| last_recalculated_at | timestamp with time zone | no | now() |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `finance_summary_pkey` (id)

## financial_documents

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| document_id | uuid | no |  |
| document_role | character varying(20) | no |  |
| counterparty_type | character varying(20) | yes |  |
| counterparty_id | uuid | yes |  |
| counterparty_name | character varying(200) | yes |  |
| amount | numeric | no |  |
| currency | character varying(3) | no |  |
| fx_rate_to_base | numeric | yes |  |
| base_amount | numeric | yes |  |
| vat_rate | numeric | yes |  |
| vat_amount | numeric | yes |  |
| document_date | date | no |  |
| due_date | date | yes |  |
| external_reference | character varying(100) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `financial_documents_document_id_fkey` FOREIGN KEY (document_id) REFERENCES generated_documents(id) ON DELETE CASCADE

Unique: `financial_documents_document_id_key` (document_id); `financial_documents_pkey` (id); `uk_financial_documents_document` (document_id)

Checks: `ck_financial_documents_amount` CHECK ((amount >= (0)::numeric)); `ck_financial_documents_role` CHECK (((document_role)::text = ANY ((ARRAY['RECEIVABLE'::character varying, 'PAYABLE'::character varying, 'PAYROLL'::character varying])::text[]))); `ck_financial_documents_vat` CHECK (((vat_rate IS NULL) OR ((vat_rate >= (0)::numeric) AND (vat_rate <= (100)::numeric))))

## freight_forwarders

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| company_name | character varying(200) | no |  |
| contact_person | character varying(150) | yes |  |
| email | character varying(150) | yes |  |
| phone | character varying(50) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `freight_forwarders_pkey` (id); `uk_freight_forwarders_email_active` (email) WHERE ((is_active = true) AND (email IS NOT NULL) AND ((email)::text !~ '^[\u0009-\u000D\u001C-\u0020\u1680\u2000-\u2006\u2008-\u200A\u2028\u2029\u205F\u3000]*$'::text))

## generated_documents

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| document_number | character varying(50) | no |  |
| document_type_id | uuid | no |  |
| template_version_id | uuid | yes |  |
| status | character varying(20) | no |  |
| file_name | character varying(255) | no |  |
| storage_key | character varying(500) | no |  |
| file_size | bigint | yes |  |
| mime_type | character varying(100) | yes |  |
| document_version | character varying(20) | no | 'V1.0'::character varying |
| runtime_values | text | yes |  |
| generation_status | character varying(20) | no | 'PENDING'::character varying |
| generation_attempts | integer | no | 0 |
| generation_error | character varying(1000) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |
| synced | boolean | no | true |
| data_snapshot | jsonb | yes |  |
| shipment_id | uuid | yes |  |
| bulk_generated | boolean | no | false |

Foreign keys: `generated_documents_document_type_id_fkey` FOREIGN KEY (document_type_id) REFERENCES document_types(id); `generated_documents_shipment_id_fkey` FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE SET NULL; `generated_documents_template_version_id_fkey` FOREIGN KEY (template_version_id) REFERENCES template_versions(id)

Unique: `generated_documents_document_number_key` (document_number); `generated_documents_pkey` (id)

## government_files

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| shipment_id | uuid | no |  |
| file_name | character varying(255) | no |  |
| storage_key | character varying(500) | no |  |
| file_type | character varying(20) | no |  |
| mime_type | character varying(100) | yes |  |
| file_size | bigint | yes |  |
| description | text | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `government_files_shipment_id_fkey` FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE CASCADE

Unique: `government_files_pkey` (id)

Checks: `government_files_file_type_check` CHECK (((file_type)::text = ANY ((ARRAY['PDF'::character varying, 'WORD'::character varying, 'EXCEL'::character varying, 'TEXT'::character varying])::text[])))

## incoterms

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| code | character varying(5) | no |  |
| name | character varying(150) | no |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `incoterms_code_key` (code); `incoterms_pkey` (id)

## inspection_companies

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| name | character varying(200) | no |  |
| contact_details | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `inspection_companies_name_key` (name); `inspection_companies_pkey` (id)

## notify_parties

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| notify_party_name | character varying(200) | no |  |
| address | character varying(500) | yes |  |
| country | character varying(100) | yes |  |
| contact_details | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `notify_parties_pkey` (id)

## numbering_configurations

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| document_type_id | uuid | no |  |
| prefix | character varying(10) | no |  |
| suffix | character varying(10) | yes |  |
| sequence_start | bigint | no | 1 |
| current_sequence | bigint | no | 0 |
| padding | integer | no | 6 |
| reset_policy | character varying(20) | no | 'NEVER'::character varying |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |
| current_period | character varying(7) | yes |  |

Foreign keys: `numbering_configurations_document_type_id_fkey` FOREIGN KEY (document_type_id) REFERENCES document_types(id) ON DELETE CASCADE

Unique: `numbering_configurations_pkey` (id); `uk_numbering_config_doc_type` (document_type_id)

## order_items

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| created_at | timestamp with time zone | no |  |
| updated_at | timestamp with time zone | no |  |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |
| version | bigint | no | 0 |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| order_id | uuid | no |  |
| product_id | uuid | yes |  |
| product_code | character varying(50) | yes |  |
| product_name | character varying(200) | no |  |
| unit_of_measure | character varying(20) | no |  |
| quantity | numeric | no |  |
| unit_price | numeric | no |  |
| discount_amount | numeric | yes | 0 |
| tax_amount | numeric | yes | 0 |
| total_amount | numeric | no |  |
| notes | character varying(1000) | yes |  |

Foreign keys: `fk_order_items_order` FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE CASCADE; `fk_order_items_product` FOREIGN KEY (product_id) REFERENCES products(id)

Unique: `order_items_pkey` (id)

## orders

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| created_at | timestamp with time zone | no |  |
| updated_at | timestamp with time zone | no |  |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |
| version | bigint | no | 0 |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| order_number | character varying(50) | no |  |
| customer_id | uuid | no |  |
| order_type | character varying(20) | no |  |
| status | character varying(20) | no | 'DRAFT'::character varying |
| currency | character varying(10) | yes |  |
| subtotal | numeric | yes | 0 |
| discount_amount | numeric | yes | 0 |
| tax_amount | numeric | yes | 0 |
| total_amount | numeric | yes | 0 |
| notes | character varying(2000) | yes |  |
| ordered_at | timestamp with time zone | yes |  |
| completed_at | timestamp with time zone | yes |  |
| cancelled_at | timestamp with time zone | yes |  |

Foreign keys: `fk_orders_customer` FOREIGN KEY (customer_id) REFERENCES customers(id)

Unique: `orders_pkey` (id); `uk_orders_order_number` (order_number)

## outbox_messages

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| aggregate_id | uuid | no |  |
| type | character varying(255) | no |  |
| payload | text | no |  |
| status | character varying(255) | no | 'PENDING'::character varying |
| attempts | integer | no | 0 |
| last_error | character varying(255) | yes |  |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | yes |  |
| sent_at | timestamp with time zone | yes |  |

Unique: `outbox_messages_pkey` (id)

## packing_types

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| name | character varying(100) | no |  |
| description | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `packing_types_name_key` (name); `packing_types_pkey` (id)

## password_reset_tokens

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| user_id | uuid | no |  |
| token_hash | character varying(255) | no |  |
| expires_at | timestamp with time zone | no |  |
| used | boolean | no | false |
| created_at | timestamp with time zone | no | now() |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `password_reset_tokens_user_id_fkey` FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE

Unique: `password_reset_tokens_pkey` (id); `password_reset_tokens_token_key` (token_hash)

## payment_methods

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| code | character varying(20) | no |  |
| name | character varying(150) | no |  |
| description | character varying(500) | yes |  |
| requires_reference | boolean | no | false |
| sort_order | integer | no | 0 |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `payment_methods_code_key` (code); `payment_methods_pkey` (id)

## payment_terms

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| name | character varying(150) | no |  |
| description | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `payment_terms_name_key` (name); `payment_terms_pkey` (id)

## payments

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| payment_number | character varying(50) | no |  |
| invoice_document_id | uuid | yes |  |
| amount | numeric | no |  |
| currency | character varying(3) | no |  |
| fx_rate_to_base | numeric | yes |  |
| base_amount | numeric | yes |  |
| payment_date | date | no |  |
| payment_method_id | uuid | yes |  |
| reference_number | character varying(100) | yes |  |
| bank_account_id | uuid | yes |  |
| status | character varying(20) | no | 'PENDING'::character varying |
| notes | character varying(1000) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `payments_bank_account_id_fkey` FOREIGN KEY (bank_account_id) REFERENCES banks(id); `payments_invoice_document_id_fkey` FOREIGN KEY (invoice_document_id) REFERENCES generated_documents(id); `payments_payment_method_id_fkey` FOREIGN KEY (payment_method_id) REFERENCES payment_methods(id)

Unique: `payments_payment_number_key` (payment_number); `payments_pkey` (id)

Checks: `ck_payments_status` CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'CLEARED'::character varying, 'FAILED'::character varying, 'CANCELLED'::character varying])::text[])))

## permissions

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| name | character varying(100) | no |  |
| description | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `permissions_name_key` (name); `permissions_pkey` (id)

## ports

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| name | character varying(150) | no |  |
| country | character varying(100) | yes |  |
| unlocode | character varying(10) | no |  |
| port_type | character varying(10) | no |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `ports_pkey` (id); `ports_unlocode_key` (unlocode)

## positions

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| code | character varying(20) | no |  |
| name | character varying(150) | no |  |
| description | character varying(500) | yes |  |
| grade | character varying(20) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `positions_code_key` (code); `positions_pkey` (id)

## product_specifications

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| product_code | character varying(50) | no |  |
| grade | character varying(50) | yes |  |
| size | character varying(50) | yes |  |
| crop_year | character varying(10) | yes |  |
| moisture | character varying(20) | yes |  |
| purity | character varying(20) | yes |  |
| broken_percent | character varying(20) | yes |  |
| defects | character varying(200) | yes |  |
| color | character varying(50) | yes |  |
| brix | character varying(20) | yes |  |
| storage_temperature | character varying(50) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `product_specifications_pkey` (id)

## products

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| product_code | character varying(50) | no |  |
| product_name | character varying(200) | no |  |
| category | character varying(100) | yes |  |
| hs_code | character varying(20) | yes |  |
| country_of_origin | character varying(100) | yes |  |
| brand | character varying(100) | yes |  |
| default_packing | character varying(100) | yes |  |
| unit_of_measure | character varying(20) | yes |  |
| description | character varying(1000) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `products_pkey` (id); `products_product_code_key` (product_code)

## refresh_tokens

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no |  |
| user_id | uuid | no |  |
| family_id | uuid | no |  |
| token_hash | character varying(64) | no |  |
| created_at | timestamp with time zone | no |  |
| expires_at | timestamp with time zone | no |  |
| family_expires_at | timestamp with time zone | no |  |
| rotated_at | timestamp with time zone | yes |  |
| revoked_at | timestamp with time zone | yes |  |
| user_agent | character varying(255) | yes |  |
| ip_address | character varying(45) | yes |  |

Foreign keys: `refresh_tokens_user_id_fkey` FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE

Unique: `refresh_tokens_pkey` (id); `refresh_tokens_token_hash_key` (token_hash)

## role_permissions

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| role_id | uuid | no |  |
| permission_id | uuid | no |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `role_permissions_permission_id_fkey` FOREIGN KEY (permission_id) REFERENCES permissions(id) ON DELETE CASCADE; `role_permissions_role_id_fkey` FOREIGN KEY (role_id) REFERENCES roles(id) ON DELETE CASCADE

Unique: `role_permissions_pkey` (id); `uk_role_permissions` (role_id, permission_id)

## roles

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| name | character varying(50) | no |  |
| description | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |
| hr_assignable | boolean | no | false |

Unique: `roles_name_key` (name); `roles_pkey` (id)

## sequence_numbers

| Column | Type | Null | Default |
|---|---|---|---|
| key | character varying(100) | no |  |
| value | bigint | no | 0 |

Unique: `sequence_numbers_pkey` (key)

## shipment_document_selections

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| shipment_id | uuid | no |  |
| document_type_id | uuid | no |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `shipment_document_selections_document_type_id_fkey` FOREIGN KEY (document_type_id) REFERENCES document_types(id); `shipment_document_selections_shipment_id_fkey` FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE CASCADE

Unique: `shipment_document_selections_pkey` (id); `uk_shipment_document_selections_pair` (shipment_id, document_type_id)

## shipment_documents

| Column | Type | Null | Default |
|---|---|---|---|
| shipment_id | uuid | no |  |
| document_id | uuid | no |  |

Foreign keys: `shipment_documents_document_id_fkey` FOREIGN KEY (document_id) REFERENCES generated_documents(id) ON DELETE CASCADE; `shipment_documents_shipment_id_fkey` FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE CASCADE

Unique: `shipment_documents_pkey` (shipment_id, document_id)

## shipments

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| shipment_number | character varying(50) | no |  |
| customer_id | uuid | no |  |
| consignee_id | uuid | yes |  |
| notify_party_id | uuid | yes |  |
| port_of_loading_id | uuid | yes |  |
| port_of_discharge_id | uuid | yes |  |
| place_of_delivery | character varying(200) | yes |  |
| incoterm_id | uuid | yes |  |
| shipping_term_id | uuid | yes |  |
| shipping_line_id | uuid | yes |  |
| freight_forwarder_id | uuid | yes |  |
| vessel | character varying(100) | yes |  |
| voyage | character varying(50) | yes |  |
| shipping_date | timestamp with time zone | yes |  |
| arrival_date | timestamp with time zone | yes |  |
| status | character varying(20) | no | 'PLANNED'::character varying |
| notes | text | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |
| bl_number | character varying(100) | yes |  |
| booking_reference | character varying(100) | yes |  |
| custom_values | text | yes |  |

Foreign keys: `shipments_consignee_id_fkey` FOREIGN KEY (consignee_id) REFERENCES consignees(id); `shipments_customer_id_fkey` FOREIGN KEY (customer_id) REFERENCES customers(id); `shipments_freight_forwarder_id_fkey` FOREIGN KEY (freight_forwarder_id) REFERENCES freight_forwarders(id); `shipments_incoterm_id_fkey` FOREIGN KEY (incoterm_id) REFERENCES incoterms(id); `shipments_notify_party_id_fkey` FOREIGN KEY (notify_party_id) REFERENCES notify_parties(id); `shipments_port_of_discharge_id_fkey` FOREIGN KEY (port_of_discharge_id) REFERENCES ports(id); `shipments_port_of_loading_id_fkey` FOREIGN KEY (port_of_loading_id) REFERENCES ports(id); `shipments_shipping_line_id_fkey` FOREIGN KEY (shipping_line_id) REFERENCES shipping_lines(id); `shipments_shipping_term_id_fkey` FOREIGN KEY (shipping_term_id) REFERENCES shipping_terms(id)

Unique: `shipments_pkey` (id); `shipments_shipment_number_key` (shipment_number)

## shipping_lines

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| company_name | character varying(200) | no |  |
| contact | character varying(150) | yes |  |
| website | character varying(200) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `shipping_lines_pkey` (id)

## shipping_marks

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| name | character varying(150) | no |  |
| customer_code | character varying(50) | yes |  |
| content | character varying(2000) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `shipping_marks_pkey` (id)

## shipping_terms

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| name | character varying(100) | no |  |
| description | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `shipping_terms_name_key` (name); `shipping_terms_pkey` (id)

## signatures

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| label | character varying(100) | no |  |
| storage_key | character varying(500) | no |  |
| mime_type | character varying(50) | yes |  |
| file_size | bigint | yes |  |
| is_default | boolean | no | false |
| owner_username | character varying(100) | no |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `signatures_pkey` (id); `uk_signatures_default_per_owner` (owner_username) WHERE ((is_default = true) AND (is_active = true))

## standard_clauses

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| title | character varying(200) | no |  |
| category | character varying(100) | yes |  |
| content | character varying(4000) | no |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `standard_clauses_pkey` (id)

## suppliers

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| supplier_code | character varying(50) | no |  |
| company_name | character varying(200) | no |  |
| address | character varying(500) | yes |  |
| contact_person | character varying(150) | yes |  |
| phone | character varying(50) | yes |  |
| email | character varying(150) | yes |  |
| products_supplied | character varying(500) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `suppliers_pkey` (id); `suppliers_supplier_code_key` (supplier_code); `uk_suppliers_email_active` (email) WHERE ((is_active = true) AND (email IS NOT NULL) AND ((email)::text !~ '^[\u0009-\u000D\u001C-\u0020\u1680\u2000-\u2006\u2008-\u200A\u2028\u2029\u205F\u3000]*$'::text))

## system_settings

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| setting_key | character varying(100) | no |  |
| setting_value | text | yes |  |
| description | character varying(300) | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `system_settings_pkey` (id); `system_settings_setting_key_key` (setting_key)

## template_versions

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| template_id | uuid | no |  |
| version_number | integer | no |  |
| status | character varying(20) | no | 'DRAFT'::character varying |
| source_type | character varying(20) | no |  |
| definition | text | yes |  |
| storage_key | character varying(500) | yes |  |
| original_storage_key | character varying(500) | yes |  |
| published_at | timestamp with time zone | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |
| signature_id | uuid | yes |  |

Foreign keys: `template_versions_signature_id_fkey` FOREIGN KEY (signature_id) REFERENCES signatures(id) ON DELETE SET NULL; `template_versions_template_id_fkey` FOREIGN KEY (template_id) REFERENCES templates(id) ON DELETE CASCADE

Unique: `template_versions_pkey` (id); `uk_template_versions_number` (template_id, version_number)

Checks: `template_versions_source_type_check` CHECK (((source_type)::text = ANY ((ARRAY['DESIGNER'::character varying, 'UPLOADED_EXCEL'::character varying, 'UPLOADED_PDF'::character varying, 'UPLOADED_WORD'::character varying])::text[]))); `template_versions_status_check` CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PUBLISHED'::character varying])::text[])))

## templates

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| document_type_id | uuid | no |  |
| name | character varying(100) | no |  |
| format | character varying(10) | no |  |
| published_version_id | uuid | yes |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `fk_templates_published_version` FOREIGN KEY (published_version_id) REFERENCES template_versions(id); `templates_document_type_id_fkey` FOREIGN KEY (document_type_id) REFERENCES document_types(id) ON DELETE CASCADE

Unique: `templates_pkey` (id); `uk_templates_doctype_format` (document_type_id, format)

Checks: `templates_format_check` CHECK (((format)::text = ANY ((ARRAY['PDF'::character varying, 'EXCEL'::character varying, 'WORD'::character varying])::text[])))

## units_of_measure

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| code | character varying(10) | no |  |
| name | character varying(100) | no |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Unique: `units_of_measure_code_key` (code); `units_of_measure_pkey` (id)

## user_roles

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| user_id | uuid | no |  |
| role_id | uuid | no |  |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |

Foreign keys: `user_roles_role_id_fkey` FOREIGN KEY (role_id) REFERENCES roles(id) ON DELETE CASCADE; `user_roles_user_id_fkey` FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE

Unique: `uk_user_roles` (user_id, role_id); `user_roles_pkey` (id)

## users

| Column | Type | Null | Default |
|---|---|---|---|
| id | uuid | no | gen_random_uuid() |
| username | character varying(50) | no |  |
| email | character varying(150) | no |  |
| password_hash | character varying(255) | no |  |
| full_name | character varying(150) | no |  |
| enabled | boolean | no | true |
| account_non_locked | boolean | no | true |
| is_active | boolean | no | true |
| user_status | character varying(20) | no | 'ACTIVE'::character varying |
| version | bigint | no | 0 |
| created_at | timestamp with time zone | no | now() |
| updated_at | timestamp with time zone | no | now() |
| created_by | character varying(100) | yes |  |
| updated_by | character varying(100) | yes |  |
| tokens_valid_after | timestamp with time zone | yes |  |

Unique: `users_email_key` (email); `users_pkey` (id); `users_username_key` (username)
