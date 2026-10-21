package com.almanara.edms.document.engine.service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessageEvent;
import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.NoPublishedTemplateException;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.numbering.NumberingInactiveException;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.document.template.repository.PublishedFormat;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The body of one bulk item (spec 011). It has no transaction of its own: {@code ShipmentBulkGenerationService} runs
 * it inside {@code BulkTransactionRunner}'s {@code REQUIRES_NEW} transaction. It returns an {@link ItemDecision} and
 * the caller decides what to commit or roll back from it ({@link ItemDecision#mustRollBack}) and from the runner's
 * classification. It writes no request or ledger record.
 * <p>
 * Locking: {@link #decideCreate} takes the numbering counter and then the shipment through
 * {@code GeneratedDocumentService.create} (the manual path's order); {@link #decideRetry} locks the shipment row, then
 * updates the document row (optimistic), and never touches a numbering counter, so it cannot invert that order.
 * <p>
 * Bounds (DEC-08b): the first statement of each body sets the item transaction's {@code lock_timeout} and
 * {@code statement_timeout} ({@code SET LOCAL}, so they end with the transaction and never reach the pooled
 * connection's next user; the defaults also apply when the class is built directly, as unit tests do), and flushes
 * before it reports a queued item, so a timeout or constraint failure surfaces inside the body (a classified failure
 * with a confirmed rollback) and not from {@code commit()} (an uncertain outcome).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShipmentBulkItemExecutor {

    static final String REASON_TYPE_NOT_FOUND = "TYPE_NOT_FOUND";
    static final String REASON_NO_LONGER_RETRYABLE = "DOCUMENT_NO_LONGER_RETRYABLE";
    static final String REASON_ROWS_MISSING = "SELECTION_ROWS_MISSING";
    static final String REASON_SELECTION_INVALID = "SELECTION_INVALID";

    /**
     * @param runtimeValues the final runtime values (shipment custom values overlaid by the item's)
     * @param selections    never null
     */
    public record CreateCommand(UUID shipmentId, UUID documentTypeId, String format, boolean wantsPdf,
            UUID signatureId, String userId, Map<String, String> runtimeValues, List<SelectionRequest> selections,
            List<TableData> shipmentTables) {
    }

    /** {@code documentTypeId}, when set, is revalidated (exists, active) inside the transaction before the shipment lock. */
    public record RetryCommand(UUID shipmentId, UUID documentId, String userId, boolean wantsPdf, UUID signatureId,
            List<TableData> shipmentTables, UUID documentTypeId) {
        public RetryCommand(UUID shipmentId, UUID documentId, String userId, boolean wantsPdf, UUID signatureId,
                List<TableData> shipmentTables) {
            this(shipmentId, documentId, userId, wantsPdf, signatureId, shipmentTables, null);
        }
    }

    /** {@code reason} is set for {@code REJECTED}; {@code document} is null only for {@code LOST_RACE}. */
    public record RetryResult(Status status, GeneratedDocument document, boolean refreshed, String reason) {
        public enum Status {
            REQUEUED, IN_PROGRESS, ALREADY_EXISTS, REJECTED, LOST_RACE
        }
    }

    private final DocumentTypeRepository documentTypes;
    private final TemplateVersionRepository templateVersions;
    private final NumberingService numbering;
    private final ShipmentRepository shipments;
    private final GeneratedDocumentRepository documents;
    private final DocumentSelectionRepository selectionRepository;
    private final DataFetcherService dataFetcherService;
    private final DocumentDataResolver dataResolver;
    private final GeneratedDocumentService documentService;
    private final DocumentSelectionService selectionService;
    private final OutboxMessagePublisher outbox;
    private final ApplicationEventPublisher events;

    /** {@code lock_timeout} of each item transaction, in milliseconds (DEC-08b); 55P03 when exceeded. */
    @Value("${app.bulk.item-lock-timeout-ms:5000}")
    private int itemLockTimeoutMs = 5000;

    /** {@code statement_timeout} of each item transaction, in milliseconds (DEC-08b); 57014 when exceeded. */
    @Value("${app.bulk.item-statement-timeout-ms:15000}")
    private int itemStatementTimeoutMs = 15000;

    @PostConstruct
    void checkTimeouts() {
        // 0 would mean "no timeout" to PostgreSQL
        if (itemLockTimeoutMs < 1 || itemStatementTimeoutMs < 1) {
            throw new IllegalStateException(
                    "app.bulk.item-lock-timeout-ms and app.bulk.item-statement-timeout-ms must be at least 1");
        }
        // a lock wait must end as a retryable lock timeout (55P03), never as a statement timeout (57014, not retryable)
        if (itemLockTimeoutMs >= itemStatementTimeoutMs) {
            throw new IllegalStateException(
                    "app.bulk.item-lock-timeout-ms must be below app.bulk.item-statement-timeout-ms");
        }
    }

    /** The first statement of each item body. */
    private void boundItemTransaction() {
        documents.setLocalTimeouts(itemLockTimeoutMs + "ms", itemStatementTimeoutMs + "ms");
    }

    /**
     * Creates, snapshots and queues one document. Revalidation reads first (plan B.0.12 item 2), then the shared
     * {@code create} with the two readiness exceptions mapped by class (item 3). The duplicate rule (spec 011 DUP) is
     * re-checked under the shipment lock; if a document now exists, including a FAILED one that is to be retried
     * instead, the decision says so and {@link ItemDecision#mustRollBack()} is true (the number it took must not
     * commit). Any other exception propagates to the runner unchanged.
     */
    public ItemDecision decideCreate(CreateCommand command) {
        boundItemTransaction();
        ItemDecision unmet = revalidateCreate(command.documentTypeId(), command.format());
        if (unmet != null) {
            return unmet;
        }
        GeneratedDocumentRequest request = new GeneratedDocumentRequest(null, command.documentTypeId(), null, null,
                null, null, null, command.format(), command.runtimeValues(), command.shipmentId());
        UUID documentId;
        try {
            documentId = documentService.create(request).id();
        } catch (NumberingInactiveException e) {
            return ItemDecision.rejected(DocumentTypeReadiness.REASON_NUMBERING_INACTIVE, true);
        } catch (NoPublishedTemplateException e) {
            return ItemDecision.rejected(DocumentTypeReadiness.REASON_NO_TEMPLATE, true);
        }

        // create() has taken the shipment lock; this document is the only new row, so it is excluded
        List<GeneratedDocument> others = BulkDuplicates.live(
                documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(command.shipmentId(),
                        command.documentTypeId(), DocumentStatus.CANCELLED)).stream()
                .filter(d -> !documentId.equals(d.getId())).toList();
        Optional<GeneratedDocument> existing = BulkDuplicates.blocking(others);
        if (existing.isEmpty()) {
            existing = BulkDuplicates.mostRecentFailed(others);
        }
        if (existing.isPresent()) {
            GeneratedDocument found = existing.get();
            ItemDecision.Outcome outcome = found.getStatus() == DocumentStatus.PROCESSING
                    ? ItemDecision.Outcome.IN_PROGRESS
                    : found.getStatus() == DocumentStatus.FAILED ? ItemDecision.Outcome.EXISTING_FAILED
                            : ItemDecision.Outcome.ALREADY_EXISTS;
            return new ItemDecision(outcome, null, found, false, true);
        }

        List<DocumentSelection> selections = selectionService.saveSelectionsFromRequests(documentId,
                command.selections());
        documentService.freezeWithSnapshot(documentId,
                dataResolver.composeWithShipmentTables(selections, command.shipmentTables()));
        documentService.updateStatus(documentId, DocumentStatus.PROCESSING, command.userId());
        int attempt = documentService.markGenerationQueued(documentId);

        DocumentGenerationMessage message = new DocumentGenerationMessage(UUID.randomUUID(), null, documentId,
                command.format(), command.userId(), command.wantsPdf(), command.signatureId(), attempt);
        outbox.saveOutboxMessage(documentId, "DOCUMENT_GENERATION", message);
        events.publishEvent(new DocumentGenerationMessageEvent(message));
        documents.flush();

        GeneratedDocument created = documents.findById(documentId)
                .orElseThrow(() -> new IllegalStateException("Created document is missing: " + documentId));
        return new ItemDecision(ItemDecision.Outcome.QUEUED, null, created, false, true);
    }

    /**
     * Plain reads in the fixed order {@code TYPE_NOT_FOUND}, {@code TYPE_INACTIVE}, {@code NO_TEMPLATE},
     * {@code NUMBERING_INACTIVE}. The first unmet condition is returned as a rejection with no effects; null when all
     * hold. The reads narrow the window and do not close it.
     */
    private ItemDecision revalidateCreate(UUID documentTypeId, String format) {
        ItemDecision typeProblem = revalidateType(documentTypeId);
        if (typeProblem != null) {
            return typeProblem;
        }
        boolean published = templateVersions.findPublishedFormatsByDocumentTypeIds(List.of(documentTypeId)).stream()
                .map(PublishedFormat::format).anyMatch(f -> f != null && f.equalsIgnoreCase(format));
        if (!published) {
            return ItemDecision.rejected(DocumentTypeReadiness.REASON_NO_TEMPLATE, false);
        }
        if (!numbering.findActiveByDocumentTypeIds(List.of(documentTypeId)).containsKey(documentTypeId)) {
            return ItemDecision.rejected(DocumentTypeReadiness.REASON_NUMBERING_INACTIVE, false);
        }
        return null;
    }

    private ItemDecision revalidateType(UUID documentTypeId) {
        DocumentType type = documentTypes.findById(documentTypeId).orElse(null);
        if (type == null) {
            return ItemDecision.rejected(REASON_TYPE_NOT_FOUND, false);
        }
        return type.isActive() ? null : ItemDecision.rejected(DocumentTypeReadiness.REASON_TYPE_INACTIVE, false);
    }

    /**
     * Retry body for the item protocol. The retry path keeps its rule of no template or numbering check: only the
     * type's existence and activity are revalidated, before the shipment lock.
     */
    public ItemDecision decideRetry(RetryCommand command) {
        boundItemTransaction();
        if (command.documentTypeId() != null) {
            ItemDecision typeProblem = revalidateType(command.documentTypeId());
            if (typeProblem != null) {
                return typeProblem;
            }
        }
        RetryResult result = retry(command);
        return switch (result.status()) {
            case REQUEUED -> new ItemDecision(ItemDecision.Outcome.REQUEUED, null, result.document(),
                    result.refreshed(), true);
            case IN_PROGRESS -> new ItemDecision(ItemDecision.Outcome.IN_PROGRESS, null, result.document(), false,
                    false);
            case ALREADY_EXISTS -> new ItemDecision(ItemDecision.Outcome.ALREADY_EXISTS, null, result.document(),
                    false, false);
            // nothing is written before a retry is rejected; rolling back also covers a rollback-only mark left by a
            // check that failed through a transactional proxy (the selection row limit, AUD-03)
            case REJECTED -> new ItemDecision(ItemDecision.Outcome.REJECTED, result.reason(), result.document(),
                    false, true);
            case LOST_RACE -> new ItemDecision(ItemDecision.Outcome.LOST_RACE, null, null, false, true);
        };
    }

    /**
     * Retries one FAILED document: lock the shipment row only, re-read the document, refresh its snapshot when it is
     * an unsynced bulk document, requeue, write the outbox row. Number, template version and runtime values are
     * kept. Races and status changes are reported as a {@link RetryResult}; unexpected errors propagate.
     */
    private RetryResult retry(RetryCommand command) {
        Shipment shipment = shipments.findByIdForUpdate(command.shipmentId())
                .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + command.shipmentId()));

        GeneratedDocument document = documents.findById(command.documentId()).orElse(null);
        // Under the lock: a shipment that was deactivated, or a document that is not (or no longer) linked to it, is
        // never retried through this shipment, and the other shipment's document is not reported (R1)
        if (!shipment.isActive() || document == null || !isLinkedTo(document, command.shipmentId())) {
            return new RetryResult(RetryResult.Status.REJECTED, null, false, REASON_NO_LONGER_RETRYABLE);
        }
        if (!document.isActive() || document.getStatus() == DocumentStatus.CANCELLED) {
            return new RetryResult(RetryResult.Status.REJECTED, document, false, REASON_NO_LONGER_RETRYABLE);
        }
        if (document.getStatus() == DocumentStatus.PROCESSING) {
            return new RetryResult(RetryResult.Status.IN_PROGRESS, document, false, null);
        }
        if (document.getStatus() != DocumentStatus.FAILED) {
            return new RetryResult(RetryResult.Status.ALREADY_EXISTS, document, false, null);
        }
        // The duplicate rule (spec 011 DUP) under the lock: a live sibling of the type, committed by a request that
        // held the lock before this one (another retry of the same shipment, a bulk create, a manual document), wins
        GeneratedDocument sibling = document.getDocumentType() == null ? null
                : BulkDuplicates.blocking(BulkDuplicates.live(documents
                        .findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(command.shipmentId(),
                                document.getDocumentType().getId(), DocumentStatus.CANCELLED)))
                        .orElse(null);
        if (sibling != null) {
            return new RetryResult(sibling.getStatus() == DocumentStatus.PROCESSING ? RetryResult.Status.IN_PROGRESS
                    : RetryResult.Status.ALREADY_EXISTS, sibling, false, null);
        }

        boolean refresh = !document.isSynced() && document.isBulkGenerated();
        List<TableData> snapshot = null;
        if (refresh) {
            List<DocumentSelection> selections = selectionRepository
                    .findByGeneratedDocumentIdAndActiveTrue(command.documentId());
            String problem = selectionProblem(selections);
            if (problem != null) {
                return new RetryResult(RetryResult.Status.REJECTED, document, false, problem);
            }
            snapshot = dataResolver.composeWithShipmentTables(selections, command.shipmentTables());
        }

        GeneratedDocument queued;
        try {
            if (refresh) {
                documentService.replaceBulkSnapshot(command.documentId(), snapshot);
            }
            queued = documentService.requeueForGeneration(command.documentId(), command.userId());
        } catch (OptimisticLockingFailureException e) {
            return lostRace();
        } catch (ConflictException e) {
            // Only the requeue's optimistic-lock loss is a race; any other conflict is a state error and propagates
            if (e.getCause() instanceof OptimisticLockingFailureException) {
                return lostRace();
            }
            throw e;
        }

        DocumentGenerationMessage message = new DocumentGenerationMessage(UUID.randomUUID(), null,
                command.documentId(), formatOf(queued), command.userId(), command.wantsPdf(), command.signatureId(),
                queued.getGenerationAttempts());
        outbox.saveOutboxMessage(command.documentId(), "DOCUMENT_GENERATION", message);
        events.publishEvent(new DocumentGenerationMessageEvent(message));
        documents.flush();
        return new RetryResult(RetryResult.Status.REQUEUED, queued, refresh, null);
    }

    /** A fixed reason code when the selected rows cannot be used any more, else null. Nothing is written yet. */
    private String selectionProblem(List<DocumentSelection> selections) {
        for (DocumentSelection selection : selections) {
            Class<?> entityClass = dataFetcherService.resolveEntityClass(selection.getTableName());
            if (entityClass == null) {
                continue; // reported when the data is loaded, as the engine's own validation does
            }
            List<UUID> rowIds = selection.getRowIds();
            try {
                dataFetcherService.requireWithinRowLimit(rowIds == null ? 0 : rowIds.size(),
                        selection.getTableName());
            } catch (IllegalArgumentException e) {
                return REASON_SELECTION_INVALID;
            }
            if (dataFetcherService.countMissingRows(entityClass, rowIds) > 0) {
                return REASON_ROWS_MISSING;
            }
        }
        return null;
    }

    private static boolean isLinkedTo(GeneratedDocument document, UUID shipmentId) {
        return document.getShipment() != null && shipmentId.equals(document.getShipment().getId());
    }

    private static String formatOf(GeneratedDocument document) {
        return switch (document.getTemplateVersion().getSourceType()) {
            case UPLOADED_EXCEL -> "EXCEL";
            case UPLOADED_WORD -> "WORD";
            default -> throw new IllegalStateException("Only Excel and Word templates can be generated.");
        };
    }

    private static RetryResult lostRace() {
        return new RetryResult(RetryResult.Status.LOST_RACE, null, false, null);
    }
}
