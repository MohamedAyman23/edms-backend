package com.almanara.edms.document.generated;

import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.dao.OptimisticLockingFailureException;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.shipment.entity.Shipment;

/**
 * The rules for a document's shipment link (spec 009 FR-013). {@code generated_documents.shipment_id} is the only
 * relationship that is read or written; every entry point (document create/update, the shipment attach/detach
 * endpoints, shipment create/update with {@code documentIds}) goes through here, so they cannot disagree:
 * <ul>
 * <li>re-linking the same shipment is a no-op in any state;</li>
 * <li>a document linked to a different shipment is a conflict (409), never moved: detach first, then attach;</li>
 * <li>attaching or detaching needs a synced {@code DRAFT} document, otherwise 409 and nothing changes.</li>
 * </ul>
 */
public final class ShipmentDocumentLink {

    private ShipmentDocumentLink() {
    }

    /** @throws IllegalStateException (409) for a different shipment, or a document that is not a synced draft */
    public static void attach(GeneratedDocument document, Shipment shipment) {
        Shipment current = document.getShipment();
        if (current != null) {
            if (current.getId().equals(shipment.getId())) {
                return;
            }
            throw new ConflictException("Document " + document.getDocumentNumber()
                    + " is already linked to a different shipment; detach it first.");
        }
        requireLinkChangeAllowed(document);
        document.setShipment(shipment);
    }

    /**
     * @throws ResourceNotFoundException (404) when the document is not linked to this shipment
     * @throws IllegalStateException     (409) when the document is not a synced draft
     */
    public static void detach(GeneratedDocument document, UUID shipmentId) {
        Shipment current = document.getShipment();
        if (current == null || !current.getId().equals(shipmentId)) {
            throw new ResourceNotFoundException("Document not linked to this shipment: " + document.getId());
        }
        requireLinkChangeAllowed(document);
        document.setShipment(null);
    }

    /**
     * Runs a link-changing call and reports a concurrent change of the document or shipment (optimistic lock) as a
     * conflict (409, {@link IllegalStateException}) instead of a server error. Meant for the controllers of the link
     * entry points only; the mapping is deliberately not global, so unrelated endpoints keep their behavior. The lock
     * failure surfaces when the call's transaction commits, so it has to be caught outside the service.
     */
    public static <T> T conflictOnConcurrentChange(Supplier<T> call) {
        try {
            return call.get();
        } catch (OptimisticLockingFailureException e) {
            throw new ConflictException(
                    "The document or shipment was changed by someone else at the same time; reload and try again.", e);
        }
    }

    private static void requireLinkChangeAllowed(GeneratedDocument document) {
        if (document.getStatus() == GeneratedDocument.DocumentStatus.FAILED) {
            // not moved automatically: it goes back to DRAFT through the normal status workflow first
            throw new ConflictException("Document " + document.getDocumentNumber()
                    + " has failed; return it to DRAFT before changing its shipment link.");
        }
        if (document.getStatus() != GeneratedDocument.DocumentStatus.DRAFT || !document.isSynced()) {
            throw new ConflictException("The shipment link of document " + document.getDocumentNumber()
                    + " can only change while it is a synced DRAFT (status: " + document.getStatus()
                    + ", synced: " + document.isSynced() + ").");
        }
    }
}
