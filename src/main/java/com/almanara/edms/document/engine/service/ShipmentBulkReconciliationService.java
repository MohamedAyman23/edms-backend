package com.almanara.edms.document.engine.service;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GenerationStatus;
import com.almanara.edms.shipment.dto.BulkOrigin;
import com.almanara.edms.shipment.dto.ShipmentBulkReconciliationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkReconciliationResponse.Item;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;

import lombok.RequiredArgsConstructor;

/**
 * The read-only, uncached reconciliation view of a shipment's documents (spec 011 REC). One direct repository read of
 * the shipment's active documents, no cache, no write. The read-only transaction only keeps the lazily referenced
 * document type loadable; nothing is flushed or written. The caller's authorization is the controller's job.
 * <p>
 * Per document type it reports the most relevant active, non-cancelled document by the duplicate precedence of
 * {@link BulkDuplicates}: a PROCESSING one, else the most recent non-FAILED one, else the most recent FAILED one.
 */
@Service
@RequiredArgsConstructor
public class ShipmentBulkReconciliationService {

    static final int MAX_FILTER_VALUES = 50;

    /** Fixed on purpose: the stored generation error is internal text and is never exposed. */
    static final String FAILURE_REASON = "Document generation failed. Submit the bulk request again to retry.";

    private static final Comparator<Item> BY_CREATION = Comparator.comparing(Item::createdAt,
            Comparator.nullsFirst(Comparator.<Instant>naturalOrder()));

    private final ShipmentRepository shipments;
    private final GeneratedDocumentRepository documents;

    /**
     * @param documentTypeIds the submitted filter values (duplicates allowed, each counts toward the limit); null (no
     *                        filter given) means every type
     * @throws BadRequestException       when more than {@value #MAX_FILTER_VALUES} values were submitted, or one of
     *                                   them was blank
     * @throws ResourceNotFoundException when the shipment is unknown or inactive
     */
    @Transactional(readOnly = true)
    public ShipmentBulkReconciliationResponse reconcile(UUID shipmentId, List<UUID> documentTypeIds) {
        if (documentTypeIds != null && documentTypeIds.size() > MAX_FILTER_VALUES) {
            throw new BadRequestException("At most " + MAX_FILTER_VALUES + " document type ids can be given.");
        }
        // An absent filter is null. A blank value binds to an empty list (alone) or to a null element (among others):
        // it is a malformed id, never the same as no filter.
        if (documentTypeIds != null && (documentTypeIds.isEmpty() || documentTypeIds.stream().anyMatch(Objects::isNull))) {
            throw new BadRequestException("Document type ids must not be blank.");
        }
        Set<UUID> wanted = documentTypeIds == null ? Set.of() : Set.copyOf(documentTypeIds);

        shipments.findPlainById(shipmentId).filter(Shipment::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + shipmentId));

        Map<UUID, List<GeneratedDocument>> byType = BulkDuplicates
                .live(documents.findByShipmentIdAndActiveTrue(shipmentId)).stream()
                .collect(Collectors.groupingBy(d -> d.getDocumentType().getId(), LinkedHashMap::new,
                        Collectors.toList()));

        List<Item> items = byType.entrySet().stream()
                .filter(e -> wanted.isEmpty() || wanted.contains(e.getKey()))
                .map(e -> item(e.getKey(), e.getValue()))
                .sorted(BY_CREATION)
                .toList();
        return new ShipmentBulkReconciliationResponse(shipmentId, Instant.now(), items);
    }

    private static Item item(UUID typeId, List<GeneratedDocument> live) {
        GeneratedDocument chosen = BulkDuplicates.blocking(live)
                .or(() -> BulkDuplicates.mostRecentFailed(live))
                .orElse(live.get(0));
        boolean failed = chosen.getGenerationStatus() == GenerationStatus.FAILED;
        return new Item(typeId, chosen.getId(), chosen.getDocumentNumber(),
                chosen.getStatus() == null ? null : chosen.getStatus().name(),
                chosen.getGenerationStatus() == null ? null : chosen.getGenerationStatus().name(),
                chosen.getGenerationAttempts(), chosen.isBulkGenerated() ? BulkOrigin.BULK : BulkOrigin.OTHER,
                chosen.getCreatedAt(), chosen.getCreatedBy(), failed, failed ? FAILURE_REASON : null, live.size());
    }
}
