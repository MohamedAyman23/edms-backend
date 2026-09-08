-- Create the join table for many-to-many between shipments and generated_documents
CREATE TABLE IF NOT EXISTS shipment_documents (
    shipment_id UUID NOT NULL,
    document_id UUID NOT NULL,
    PRIMARY KEY (shipment_id, document_id),
    CONSTRAINT fk_shipment_documents_shipment
        FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE CASCADE,
    CONSTRAINT fk_shipment_documents_document
        FOREIGN KEY (document_id) REFERENCES generated_documents(id) ON DELETE CASCADE
);

-- Add an index to speed up lookups by document (optional)
CREATE INDEX IF NOT EXISTS idx_shipment_documents_document_id ON shipment_documents(document_id);