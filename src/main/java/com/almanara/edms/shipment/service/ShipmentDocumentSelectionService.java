package com.almanara.edms.shipment.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.selection.ShipmentGenerationAccess;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.document.type.DocumentTypeReadiness.Readiness;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.dto.ShipmentDefaultDetail;
import com.almanara.edms.document.type.dto.ShipmentDefaultSummary;
import com.almanara.edms.document.type.dto.ShipmentDefaultView;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.shipment.dto.EffectiveSelection;
import com.almanara.edms.shipment.dto.ShipmentDocumentSelectionResponse;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.entity.ShipmentDocumentSelection;
import com.almanara.edms.shipment.repository.ShipmentDocumentSelectionRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;

import lombok.RequiredArgsConstructor;

/**
 * A shipment's saved selection of document types for bulk generation (spec 011 SEL). Without saved rows the shipment
 * follows the current defaults, read live and never persisted; {@code PUT} stores a copy of the chosen types by set
 * difference under the shipment row lock; {@code DELETE} returns to the defaults. A bulk request only ever reads the
 * selection ({@link #effectiveTypes}).
 */
@Service
@RequiredArgsConstructor
public class ShipmentDocumentSelectionService {

    /** What the controller knows about the caller; the service has no security context of its own. */
    public record Caller(boolean readsDocumentTypes, boolean generatesDocuments) {
    }

    public static final String SOURCE_SAVED = "SAVED";
    public static final String SOURCE_DEFAULTS = "DEFAULTS";

    static final int MAX_TYPES = 50;

    private static final String DOCUMENT_GENERATE = "DOCUMENT_GENERATE";
    private static final String AUDIT_ENTITY_TYPE = "ShipmentDocumentSelection";
    private static final String AUDIT_UPDATE = "SELECTION_UPDATE";
    private static final String AUDIT_RESET = "SELECTION_RESET";
    private static final String AUDIT_IDS = "documentTypeIds";

    private final ShipmentRepository shipments;
    private final ShipmentDocumentSelectionRepository selections;
    private final DocumentTypeRepository types;
    private final DocumentTypeReadiness readiness;
    private final ShipmentGenerationAccess generationAccess;
    private final AuditLogService auditLogService;

    /** The saved rows, else the current defaults, with readiness and whether this caller could generate now. */
    @Transactional(readOnly = true)
    public ShipmentDocumentSelectionResponse get(UUID shipmentId, Caller caller) {
        shipments.findById(shipmentId).filter(Shipment::isActive)
                .orElseThrow(() -> shipmentNotFound(shipmentId));
        List<ShipmentDocumentSelection> rows = selections.findByShipmentId(shipmentId);
        if (!rows.isEmpty()) {
            return response(SOURCE_SAVED, typesInCodeOrder(rows), shipmentId, caller);
        }
        return response(SOURCE_DEFAULTS, types.findByShipmentDefaultTrueOrderByCodeAsc(), shipmentId, caller);
    }

    /**
     * Replaces the saved selection with the given 1-50 distinct active types. The shipment row is locked first;
     * only removed types are deleted and only new ones inserted, so an unchanged request writes and audits nothing.
     * The response is built from the data already held, not from a re-read.
     */
    @Transactional
    public ShipmentDocumentSelectionResponse replace(UUID shipmentId, List<UUID> documentTypeIds, Caller caller) {
        validate(documentTypeIds);
        Shipment shipment = lockedShipment(shipmentId);

        List<DocumentType> requested = types.findAllById(documentTypeIds);
        if (requested.size() != documentTypeIds.size()) {
            throw new BadRequestException("A selected document type does not exist.");
        }
        if (requested.stream().anyMatch(type -> !type.isActive())) {
            throw new BadRequestException("A selected document type is not active.");
        }

        List<ShipmentDocumentSelection> existing = selections.findByShipmentId(shipmentId);
        Set<UUID> requestedIds = new HashSet<>(documentTypeIds);
        Set<UUID> existingIds = new HashSet<>();
        List<ShipmentDocumentSelection> removed = new ArrayList<>();
        for (ShipmentDocumentSelection row : existing) {
            existingIds.add(row.getDocumentType().getId());
            if (!requestedIds.contains(row.getDocumentType().getId())) {
                removed.add(row);
            }
        }
        List<ShipmentDocumentSelection> added = new ArrayList<>();
        for (DocumentType type : requested) {
            if (!existingIds.contains(type.getId())) {
                ShipmentDocumentSelection row = new ShipmentDocumentSelection();
                row.setShipment(shipment);
                row.setDocumentType(type);
                added.add(row);
            }
        }

        if (!removed.isEmpty()) {
            selections.deleteAll(removed);
        }
        if (!added.isEmpty()) {
            selections.saveAll(added);
        }
        if (!removed.isEmpty() || !added.isEmpty()) {
            auditLogService.logAction(AUDIT_ENTITY_TYPE, shipmentId.toString(), AUDIT_UPDATE,
                    Map.of(AUDIT_IDS, idsInCodeOrder(existing)), Map.of(AUDIT_IDS, List.copyOf(documentTypeIds)));
        }
        return response(SOURCE_SAVED, requested.stream().sorted(BY_CODE).toList(), shipmentId, caller);
    }

    /** Removes the saved selection so the shipment follows the defaults again; audited only if rows were removed. */
    @Transactional
    public void reset(UUID shipmentId) {
        lockedShipment(shipmentId);
        List<ShipmentDocumentSelection> rows = selections.findByShipmentId(shipmentId);
        if (rows.isEmpty()) {
            return;
        }
        List<UUID> before = idsInCodeOrder(rows);
        selections.deleteAll(rows);
        auditLogService.logAction(AUDIT_ENTITY_TYPE, shipmentId.toString(), AUDIT_RESET,
                Map.of(AUDIT_IDS, before), Map.of(AUDIT_IDS, List.of()));
    }

    /**
     * What a bulk request with no {@code items} uses: the saved rows else the flagged defaults, as ids in code order.
     * Read-only: no lock, write, audit, readiness calculation or strict-access check. Inactive types are kept so the
     * caller can report them rejected; an empty result is the caller's to reject.
     */
    @Transactional(readOnly = true)
    public EffectiveSelection effectiveTypes(UUID shipmentId) {
        List<ShipmentDocumentSelection> rows = selections.findByShipmentId(shipmentId);
        if (!rows.isEmpty()) {
            return new EffectiveSelection(SOURCE_SAVED, idsInCodeOrder(rows));
        }
        return new EffectiveSelection(SOURCE_DEFAULTS,
                types.findByShipmentDefaultTrueOrderByCodeAsc().stream().map(DocumentType::getId).toList());
    }

    // ---- helpers ----

    private static final Comparator<DocumentType> BY_CODE = Comparator.comparing(DocumentType::getCode);

    private Shipment lockedShipment(UUID shipmentId) {
        return shipments.findByIdForUpdate(shipmentId).filter(Shipment::isActive)
                .orElseThrow(() -> shipmentNotFound(shipmentId));
    }

    private static ResourceNotFoundException shipmentNotFound(UUID shipmentId) {
        return new ResourceNotFoundException("Shipment not found: " + shipmentId);
    }

    private static void validate(List<UUID> documentTypeIds) {
        if (documentTypeIds == null || documentTypeIds.isEmpty()) {
            throw new BadRequestException("Select at least one document type.");
        }
        if (documentTypeIds.size() > MAX_TYPES) {
            throw new BadRequestException("Select at most " + MAX_TYPES + " document types.");
        }
        if (documentTypeIds.stream().anyMatch(id -> id == null)) {
            throw new BadRequestException("A selected document type id is missing.");
        }
        if (new HashSet<>(documentTypeIds).size() != documentTypeIds.size()) {
            throw new BadRequestException("Document types must be distinct.");
        }
    }

    private static List<DocumentType> typesInCodeOrder(List<ShipmentDocumentSelection> rows) {
        return rows.stream().map(ShipmentDocumentSelection::getDocumentType).sorted(BY_CODE).toList();
    }

    private static List<UUID> idsInCodeOrder(List<ShipmentDocumentSelection> rows) {
        return typesInCodeOrder(rows).stream().map(DocumentType::getId).toList();
    }

    /** Views in the given order plus the caller's verdict; readiness and the strict check are read once each. */
    private ShipmentDocumentSelectionResponse response(String source, List<DocumentType> ordered, UUID shipmentId,
            Caller caller) {
        Set<String> missing = new TreeSet<>(generationAccess.missingReadAuthorities(shipmentId));
        if (!caller.generatesDocuments()) {
            missing.add(DOCUMENT_GENERATE);
        }
        return new ShipmentDocumentSelectionResponse(source, views(ordered, caller.readsDocumentTypes()),
                missing.isEmpty(), List.copyOf(missing));
    }

    private List<ShipmentDefaultView> views(List<DocumentType> ordered, boolean fullReadiness) {
        if (ordered.isEmpty()) {
            return List.of();
        }
        Map<UUID, Readiness> readinessById = readiness.assess(ordered);
        List<ShipmentDefaultView> views = new ArrayList<>(ordered.size());
        for (DocumentType type : ordered) {
            Readiness r = readinessById.get(type.getId());
            views.add(fullReadiness
                    ? new ShipmentDefaultDetail(type.getId(), type.getCode(), type.getName(), r.ready(), r.reason(),
                            r.publishedFormats())
                    : new ShipmentDefaultSummary(type.getId(), type.getCode(), type.getName(), r.ready()));
        }
        return views;
    }
}
