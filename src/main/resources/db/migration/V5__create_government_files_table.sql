-- ============================================================
-- V5__create_government_files_table.sql
-- ============================================================
CREATE TABLE government_files (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    shipment_id UUID NOT NULL REFERENCES shipments(id) ON DELETE CASCADE,
    file_name VARCHAR(255) NOT NULL,
    storage_key VARCHAR(500) NOT NULL,
    file_type VARCHAR(20) NOT NULL CHECK (file_type IN ('PDF', 'WORD', 'EXCEL', 'TEXT')),
    mime_type VARCHAR(100),
    file_size BIGINT,
    description TEXT,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100)
);

CREATE INDEX idx_gov_files_shipment_id ON government_files(shipment_id);
CREATE INDEX idx_gov_files_file_type ON government_files(file_type);
CREATE INDEX idx_gov_files_file_name ON government_files(file_name);
CREATE INDEX idx_gov_files_created_at ON government_files(created_at);
CREATE INDEX idx_gov_files_shipment_type ON government_files(shipment_id, file_type);