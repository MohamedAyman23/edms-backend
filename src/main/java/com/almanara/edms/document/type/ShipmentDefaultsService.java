package com.almanara.edms.document.type;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.document.type.DocumentTypeReadiness.Readiness;
import com.almanara.edms.document.type.dto.ShipmentDefaultDetail;
import com.almanara.edms.document.type.dto.ShipmentDefaultSummary;
import com.almanara.edms.document.type.dto.ShipmentDefaultView;
import com.almanara.edms.document.type.entity.DocumentType;

import lombok.RequiredArgsConstructor;

/**
 * The document types a shipment's bulk generation falls back to (spec 011 DEF). The set is replaced as a whole and
 * only the {@code shipment_default} flag is ever written; the document-type CRUD path cannot reach it.
 */
@Service
@RequiredArgsConstructor
public class ShipmentDefaultsService {

    static final int MAX_DEFAULTS = 50;

    // Arbitrary fixed key of the advisory lock that serialises replacing the shipment default set (spec 011 DEF).
    static final long LOCK_KEY = 7_011_050_001L;

    private static final String AUDIT_ENTITY_TYPE = "DocumentType";
    private static final String AUDIT_ENTITY_ID = "shipment-defaults";
    private static final String AUDIT_ACTION = "SHIPMENT_DEFAULTS_UPDATE";

    private final DocumentTypeRepository types;
    private final DocumentTypeReadiness readiness;
    private final AuditLogService auditLogService;

    /**
     * The current defaults in code order. {@code fullReadiness} (the caller holds {@code DOCUMENT_TYPE_READ}) adds
     * the reason and published formats; otherwise only id, code, name and ready are returned.
     */
    @Transactional(readOnly = true)
    public List<ShipmentDefaultView> list(boolean fullReadiness) {
        return views(types.findByShipmentDefaultTrueOrderByCodeAsc(), fullReadiness);
    }

    /**
     * Replaces the whole set with the given 1-50 distinct active types, in one transaction, audited with the
     * before and after ids. Other types lose the flag; nothing else on any type changes.
     *
     * <p>A transaction-scoped advisory lock is taken before any read, so concurrent replacements run one after the
     * other on fresh data and the flagged set can never merge past {@link #MAX_DEFAULTS}.
     */
    @Transactional
    public List<ShipmentDefaultView> replace(List<UUID> documentTypeIds, boolean fullReadiness) {
        if (documentTypeIds == null || documentTypeIds.isEmpty()) {
            throw new BadRequestException("Select at least one document type.");
        }
        if (documentTypeIds.size() > MAX_DEFAULTS) {
            throw new BadRequestException("Select at most " + MAX_DEFAULTS + " document types.");
        }
        if (new HashSet<>(documentTypeIds).size() != documentTypeIds.size()) {
            throw new BadRequestException("Document types must be distinct.");
        }

        types.lockShipmentDefaults(LOCK_KEY);

        List<DocumentType> requested = types.findAllById(documentTypeIds);
        if (requested.size() != documentTypeIds.size()) {
            throw new BadRequestException("A selected document type does not exist.");
        }
        if (requested.stream().anyMatch(type -> !type.isActive())) {
            throw new BadRequestException("A selected document type is not active.");
        }

        List<DocumentType> current = types.findByShipmentDefaultTrueOrderByCodeAsc();
        List<UUID> before = current.stream().map(DocumentType::getId).toList();
        Set<UUID> keep = new HashSet<>(documentTypeIds);

        List<DocumentType> changed = new ArrayList<>();
        for (DocumentType type : current) {
            if (!keep.contains(type.getId())) {
                type.setShipmentDefault(false);
                changed.add(type);
            }
        }
        for (DocumentType type : requested) {
            if (!type.isShipmentDefault()) {
                type.setShipmentDefault(true);
                changed.add(type);
            }
        }
        if (!changed.isEmpty()) {
            types.saveAll(changed);
        }

        auditLogService.logAction(AUDIT_ENTITY_TYPE, AUDIT_ENTITY_ID, AUDIT_ACTION,
                Map.of("documentTypeIds", before), Map.of("documentTypeIds", List.copyOf(documentTypeIds)));

        return views(requested.stream().sorted(Comparator.comparing(DocumentType::getCode)).toList(), fullReadiness);
    }

    /** Templates and numbering are read once for the whole list, not once per type. */
    private List<ShipmentDefaultView> views(List<DocumentType> list, boolean fullReadiness) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<UUID, Readiness> readinessById = readiness.assess(list);

        List<ShipmentDefaultView> views = new ArrayList<>(list.size());
        for (DocumentType type : list) {
            Readiness r = readinessById.get(type.getId());
            views.add(fullReadiness
                    ? new ShipmentDefaultDetail(type.getId(), type.getCode(), type.getName(), r.ready(), r.reason(),
                            r.publishedFormats())
                    : new ShipmentDefaultSummary(type.getId(), type.getCode(), type.getName(), r.ready()));
        }
        return views;
    }
}
