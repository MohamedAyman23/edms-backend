-- ============================================================
-- V21__add_generated_document_shipment.sql
--
-- A generated document can belong to one shipment (nullable for
-- now: not every document type is shipment-bound). Synced
-- documents resolve shipment data through this FK; document_selections
-- still carries any extra records the user picks.
--
-- The older shipment_documents join table is left in place.
-- ============================================================

SET search_path TO edms;

ALTER TABLE generated_documents
    ADD COLUMN shipment_id UUID REFERENCES shipments(id) ON DELETE SET NULL;

CREATE INDEX idx_generated_documents_shipment ON generated_documents(shipment_id);

-- Backfill from the join table where the link is unambiguous (document linked to exactly one shipment).
UPDATE generated_documents d
SET shipment_id = sd.shipment_id
FROM (
    SELECT document_id, min(shipment_id::text)::uuid AS shipment_id
    FROM shipment_documents
    GROUP BY document_id
    HAVING count(*) = 1
) sd
WHERE sd.document_id = d.id;
