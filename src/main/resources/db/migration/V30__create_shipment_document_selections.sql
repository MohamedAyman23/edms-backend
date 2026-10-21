-- ============================================================
-- V30__create_shipment_document_selections.sql
--
-- Spec 011 (SEL): a shipment's saved choice of document types for bulk
-- generation. One row per (shipment, type). Rows are a user's choice list,
-- replaced as a whole, so removed rows are deleted (audited), not
-- soft-deleted; the BaseEntity columns exist because the entity extends it.
-- A selection means nothing without its shipment (ON DELETE CASCADE);
-- referenced master data is never removed (the document type FK is RESTRICT).
-- Additive: a new table, no existing table is changed.
-- ============================================================
CREATE TABLE shipment_document_selections (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    shipment_id UUID NOT NULL REFERENCES shipments(id) ON DELETE CASCADE,
    document_type_id UUID NOT NULL REFERENCES document_types(id),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    user_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    CONSTRAINT uk_shipment_document_selections_pair UNIQUE (shipment_id, document_type_id)
);

-- The unique index serves lookups by shipment; this one serves the type FK
-- (the RESTRICT check when a document type is purged).
CREATE INDEX idx_shipment_document_selections_type ON shipment_document_selections (document_type_id);
