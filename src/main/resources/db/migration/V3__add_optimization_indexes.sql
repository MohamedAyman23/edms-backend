-- ============================================================
-- V3__add_optimization_indexes.sql
-- Indexes for performance optimization on all modules
-- ============================================================

-- ==================== CUSTOMERS ====================
CREATE INDEX IF NOT EXISTS idx_customers_customer_code ON customers (customer_code);
CREATE INDEX IF NOT EXISTS idx_customers_email ON customers (email);
CREATE INDEX IF NOT EXISTS idx_customers_phone ON customers (phone);
CREATE INDEX IF NOT EXISTS idx_customers_country ON customers (country);
CREATE INDEX IF NOT EXISTS idx_customers_company_name ON customers (company_name);
CREATE INDEX IF NOT EXISTS idx_customers_preferred_currency ON customers (preferred_currency);
CREATE INDEX IF NOT EXISTS idx_customers_active ON customers (is_active);
CREATE INDEX IF NOT EXISTS idx_customers_country_active ON customers (country, is_active);
CREATE INDEX IF NOT EXISTS idx_customers_email_active ON customers (email, is_active);

-- ==================== SUPPLIERS ====================
CREATE INDEX IF NOT EXISTS idx_suppliers_supplier_code ON suppliers (supplier_code);
CREATE INDEX IF NOT EXISTS idx_suppliers_email ON suppliers (email);
CREATE INDEX IF NOT EXISTS idx_suppliers_company_name ON suppliers (company_name);
CREATE INDEX IF NOT EXISTS idx_suppliers_active ON suppliers (is_active);
CREATE INDEX IF NOT EXISTS idx_suppliers_supplier_code_active ON suppliers (supplier_code, is_active);
CREATE INDEX IF NOT EXISTS idx_suppliers_email_active ON suppliers (email, is_active);

-- ==================== PRODUCTS ====================
CREATE INDEX IF NOT EXISTS idx_products_product_code ON products (product_code);
CREATE INDEX IF NOT EXISTS idx_products_product_name ON products (product_name);
CREATE INDEX IF NOT EXISTS idx_products_category ON products (category);
CREATE INDEX IF NOT EXISTS idx_products_hs_code ON products (hs_code);
CREATE INDEX IF NOT EXISTS idx_products_country_of_origin ON products (country_of_origin);
CREATE INDEX IF NOT EXISTS idx_products_active ON products (is_active);
CREATE INDEX IF NOT EXISTS idx_products_product_code_active ON products (product_code, is_active);
CREATE INDEX IF NOT EXISTS idx_products_category_active ON products (category, is_active);

-- ==================== PRODUCT SPECIFICATIONS ====================
CREATE INDEX IF NOT EXISTS idx_product_specifications_product_code ON product_specifications (product_code);
CREATE INDEX IF NOT EXISTS idx_product_specifications_grade ON product_specifications (grade);
CREATE INDEX IF NOT EXISTS idx_product_specifications_crop_year ON product_specifications (crop_year);
CREATE INDEX IF NOT EXISTS idx_product_specifications_active ON product_specifications (is_active);

-- ==================== BANKS ====================
CREATE INDEX IF NOT EXISTS idx_banks_swift_code ON banks (swift_code);
CREATE INDEX IF NOT EXISTS idx_banks_iban ON banks (iban);
CREATE INDEX IF NOT EXISTS idx_banks_account_number ON banks (account_number);
CREATE INDEX IF NOT EXISTS idx_banks_bank_name ON banks (bank_name);
CREATE INDEX IF NOT EXISTS idx_banks_active ON banks (is_active);
CREATE INDEX IF NOT EXISTS idx_banks_swift_code_active ON banks (swift_code, is_active);
CREATE INDEX IF NOT EXISTS idx_banks_iban_active ON banks (iban, is_active);

-- ==================== PORTS ====================
CREATE INDEX IF NOT EXISTS idx_ports_unlocode ON ports (unlocode);
CREATE INDEX IF NOT EXISTS idx_ports_country ON ports (country);
CREATE INDEX IF NOT EXISTS idx_ports_port_type ON ports (port_type);
CREATE INDEX IF NOT EXISTS idx_ports_name ON ports (name);
CREATE INDEX IF NOT EXISTS idx_ports_active ON ports (is_active);
CREATE INDEX IF NOT EXISTS idx_ports_unlocode_active ON ports (unlocode, is_active);
CREATE INDEX IF NOT EXISTS idx_ports_country_active ON ports (country, is_active);

-- ==================== COUNTRIES ====================
CREATE INDEX IF NOT EXISTS idx_countries_name ON countries (name);
CREATE INDEX IF NOT EXISTS idx_countries_iso_code ON countries (iso_code);
CREATE INDEX IF NOT EXISTS idx_countries_active ON countries (is_active);
CREATE INDEX IF NOT EXISTS idx_countries_iso_code_active ON countries (iso_code, is_active);

-- ==================== CURRENCIES ====================
CREATE INDEX IF NOT EXISTS idx_currencies_code ON currencies (code);
CREATE INDEX IF NOT EXISTS idx_currencies_name ON currencies (name);
CREATE INDEX IF NOT EXISTS idx_currencies_active ON currencies (is_active);
CREATE INDEX IF NOT EXISTS idx_currencies_code_active ON currencies (code, is_active);

-- ==================== INCOTERMS ====================
CREATE INDEX IF NOT EXISTS idx_incoterms_code ON incoterms (code);
CREATE INDEX IF NOT EXISTS idx_incoterms_name ON incoterms (name);
CREATE INDEX IF NOT EXISTS idx_incoterms_active ON incoterms (is_active);
CREATE INDEX IF NOT EXISTS idx_incoterms_code_active ON incoterms (code, is_active);

-- ==================== PAYMENT TERMS ====================
CREATE INDEX IF NOT EXISTS idx_payment_terms_name ON payment_terms (name);
CREATE INDEX IF NOT EXISTS idx_payment_terms_active ON payment_terms (is_active);
CREATE INDEX IF NOT EXISTS idx_payment_terms_name_active ON payment_terms (name, is_active);

-- ==================== SHIPPING TERMS ====================
CREATE INDEX IF NOT EXISTS idx_shipping_terms_name ON shipping_terms (name);
CREATE INDEX IF NOT EXISTS idx_shipping_terms_active ON shipping_terms (is_active);

-- ==================== CONTAINER TYPES ====================
CREATE INDEX IF NOT EXISTS idx_container_types_code ON container_types (code);
CREATE INDEX IF NOT EXISTS idx_container_types_active ON container_types (is_active);

-- ==================== DOCUMENT TYPES ====================
CREATE INDEX IF NOT EXISTS idx_document_types_code ON document_types (code);
CREATE INDEX IF NOT EXISTS idx_document_types_name ON document_types (name);
CREATE INDEX IF NOT EXISTS idx_document_types_active ON document_types (is_active);
CREATE INDEX IF NOT EXISTS idx_document_types_code_active ON document_types (code, is_active);

-- ==================== DOCUMENT TEMPLATES ====================
CREATE INDEX IF NOT EXISTS idx_document_templates_doc_type ON document_templates (document_type_id);
CREATE INDEX IF NOT EXISTS idx_document_templates_active ON document_templates (is_active);

-- ==================== GENERATED DOCUMENTS ====================
CREATE INDEX IF NOT EXISTS idx_generated_docs_number ON generated_documents (document_number);
CREATE INDEX IF NOT EXISTS idx_generated_docs_type ON generated_documents (document_type_id);
CREATE INDEX IF NOT EXISTS idx_generated_docs_status ON generated_documents (status);
CREATE INDEX IF NOT EXISTS idx_generated_docs_active ON generated_documents (is_active);
CREATE INDEX IF NOT EXISTS idx_generated_docs_type_status ON generated_documents (document_type_id, status);
CREATE INDEX IF NOT EXISTS idx_generated_docs_created_at_status ON generated_documents (created_at, status);

-- ==================== DOCUMENT SELECTIONS ====================
CREATE INDEX IF NOT EXISTS idx_doc_selections_doc_id ON document_selections (generated_document_id);
CREATE INDEX IF NOT EXISTS idx_doc_selections_table ON document_selections (table_name);
CREATE INDEX IF NOT EXISTS idx_doc_selections_active ON document_selections (is_active);
CREATE INDEX IF NOT EXISTS idx_doc_selections_doc_table ON document_selections (generated_document_id, table_name);

-- ==================== SHIPMENTS ====================
CREATE INDEX IF NOT EXISTS idx_shipments_number ON shipments (shipment_number);
CREATE INDEX IF NOT EXISTS idx_shipments_customer ON shipments (customer_id);
CREATE INDEX IF NOT EXISTS idx_shipments_status ON shipments (status);
CREATE INDEX IF NOT EXISTS idx_shipments_shipping_date ON shipments (shipping_date);
CREATE INDEX IF NOT EXISTS idx_shipments_active ON shipments (is_active);
CREATE INDEX IF NOT EXISTS idx_shipments_customer_status ON shipments (customer_id, status);
CREATE INDEX IF NOT EXISTS idx_shipments_shipping_date_status ON shipments (shipping_date, status);

-- ==================== CONTAINERS ====================
CREATE INDEX IF NOT EXISTS idx_containers_shipment ON containers (shipment_id);
CREATE INDEX IF NOT EXISTS idx_containers_number ON containers (container_number);
CREATE INDEX IF NOT EXISTS idx_containers_active ON containers (is_active);
CREATE INDEX IF NOT EXISTS idx_containers_shipment_active ON containers (shipment_id, is_active);
CREATE INDEX IF NOT EXISTS idx_containers_number_active ON containers (container_number, is_active);

-- ==================== AUDIT LOGS ====================
CREATE INDEX IF NOT EXISTS idx_audit_entity_type ON audit_logs (entity_type);
CREATE INDEX IF NOT EXISTS idx_audit_entity_id ON audit_logs (entity_id);
CREATE INDEX IF NOT EXISTS idx_audit_action ON audit_logs (action);
CREATE INDEX IF NOT EXISTS idx_audit_user_id ON audit_logs (user_id);
CREATE INDEX IF NOT EXISTS idx_audit_created_at ON audit_logs (created_at);
CREATE INDEX IF NOT EXISTS idx_audit_user_entity ON audit_logs (user_id, entity_type);
CREATE INDEX IF NOT EXISTS idx_audit_entity_action ON audit_logs (entity_type, action);

-- ==================== NUMBERING CONFIGURATIONS ====================
CREATE INDEX IF NOT EXISTS idx_numbering_config_doc_type ON numbering_configurations (document_type_id);
CREATE INDEX IF NOT EXISTS idx_numbering_config_active ON numbering_configurations (is_active);

-- ==================== USERS ====================
CREATE INDEX IF NOT EXISTS idx_users_username ON users (username);
CREATE INDEX IF NOT EXISTS idx_users_email ON users (email);
CREATE INDEX IF NOT EXISTS idx_users_active ON users (is_active);

-- ==================== PASSWORD RESET TOKENS ====================
CREATE INDEX IF NOT EXISTS idx_password_reset_tokens_token ON password_reset_tokens (token);
CREATE INDEX IF NOT EXISTS idx_password_reset_tokens_user_id ON password_reset_tokens (user_id);

-- ==================== USER ROLES ====================
CREATE INDEX IF NOT EXISTS idx_user_roles_user_id ON user_roles (user_id);
CREATE INDEX IF NOT EXISTS idx_user_roles_role_id ON user_roles (role_id);
CREATE INDEX IF NOT EXISTS idx_user_roles_user_role ON user_roles (user_id, role_id);

-- ==================== ROLE PERMISSIONS ====================
CREATE INDEX IF NOT EXISTS idx_role_permissions_role_id ON role_permissions (role_id);
CREATE INDEX IF NOT EXISTS idx_role_permissions_permission_id ON role_permissions (permission_id);
CREATE INDEX IF NOT EXISTS idx_role_permissions_role_permission ON role_permissions (role_id, permission_id);

-- ==================== EMAIL TEMPLATES ====================
CREATE INDEX IF NOT EXISTS idx_email_templates_name ON email_templates (name);
CREATE INDEX IF NOT EXISTS idx_email_templates_active ON email_templates (is_active);

-- ==================== SYSTEM SETTINGS ====================
CREATE INDEX IF NOT EXISTS idx_system_settings_key ON system_settings (setting_key);
CREATE INDEX IF NOT EXISTS idx_system_settings_active ON system_settings (is_active);

-- ==================== COMPANIES ====================
CREATE INDEX IF NOT EXISTS idx_companies_company_name ON companies (company_name);
CREATE INDEX IF NOT EXISTS idx_companies_email ON companies (email);
CREATE INDEX IF NOT EXISTS idx_companies_active ON companies (is_active);

-- ==================== CONSIGNEES ====================
CREATE INDEX IF NOT EXISTS idx_consignees_country ON consignees (country);
CREATE INDEX IF NOT EXISTS idx_consignees_consignee_name ON consignees (consignee_name);
CREATE INDEX IF NOT EXISTS idx_consignees_active ON consignees (is_active);

-- ==================== NOTIFY PARTIES ====================
CREATE INDEX IF NOT EXISTS idx_notify_parties_country ON notify_parties (country);
CREATE INDEX IF NOT EXISTS idx_notify_parties_notify_party_name ON notify_parties (notify_party_name);
CREATE INDEX IF NOT EXISTS idx_notify_parties_active ON notify_parties (is_active);

-- ==================== FREIGHT FORWARDERS ====================
CREATE INDEX IF NOT EXISTS idx_freight_forwarders_company_name ON freight_forwarders (company_name);
CREATE INDEX IF NOT EXISTS idx_freight_forwarders_email ON freight_forwarders (email);
CREATE INDEX IF NOT EXISTS idx_freight_forwarders_active ON freight_forwarders (is_active);

-- ==================== SHIPPING LINES ====================
CREATE INDEX IF NOT EXISTS idx_shipping_lines_company_name ON shipping_lines (company_name);
CREATE INDEX IF NOT EXISTS idx_shipping_lines_active ON shipping_lines (is_active);

-- ==================== CUSTOMS BROKERS ====================
CREATE INDEX IF NOT EXISTS idx_customs_brokers_company_name ON customs_brokers (company_name);
CREATE INDEX IF NOT EXISTS idx_customs_brokers_active ON customs_brokers (is_active);

-- ==================== INSPECTION COMPANIES ====================
CREATE INDEX IF NOT EXISTS idx_inspection_companies_name ON inspection_companies (name);
CREATE INDEX IF NOT EXISTS idx_inspection_companies_active ON inspection_companies (is_active);

-- ==================== CERTIFICATE TYPES ====================
CREATE INDEX IF NOT EXISTS idx_certificate_types_name ON certificate_types (name);
CREATE INDEX IF NOT EXISTS idx_certificate_types_active ON certificate_types (is_active);

-- ==================== SHIPPING MARKS ====================
CREATE INDEX IF NOT EXISTS idx_shipping_marks_customer_code ON shipping_marks (customer_code);
CREATE INDEX IF NOT EXISTS idx_shipping_marks_name ON shipping_marks (name);
CREATE INDEX IF NOT EXISTS idx_shipping_marks_active ON shipping_marks (is_active);

-- ==================== STANDARD CLAUSES ====================
CREATE INDEX IF NOT EXISTS idx_standard_clauses_category ON standard_clauses (category);
CREATE INDEX IF NOT EXISTS idx_standard_clauses_title ON standard_clauses (title);
CREATE INDEX IF NOT EXISTS idx_standard_clauses_active ON standard_clauses (is_active);

-- ==================== PACKING TYPES ====================
CREATE INDEX IF NOT EXISTS idx_packing_types_name ON packing_types (name);
CREATE INDEX IF NOT EXISTS idx_packing_types_active ON packing_types (is_active);

-- ==================== UNITS OF MEASURE ====================
CREATE INDEX IF NOT EXISTS idx_units_of_measure_code ON units_of_measure (code);
CREATE INDEX IF NOT EXISTS idx_units_of_measure_name ON units_of_measure (name);
CREATE INDEX IF NOT EXISTS idx_units_of_measure_active ON units_of_measure (is_active);