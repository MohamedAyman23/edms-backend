package com.almanara.edms.document.engine.service;

import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.NewItem;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.NewRequest;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.RunOutcome;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The acceptance transaction of a bulk generation request (spec 011 T030.4; plan A.6.2 item 1, B.0.4, "Gate G-A
 * decisions"). One runner transaction persists the request ({@code OPEN}), every item ({@code PENDING}, in request
 * order, with its immutable target) and the {@code REQUEST_ACCEPTED} event, or nothing. Item workers are started only
 * after the commit was confirmed. Deliberately not transactional itself: the runner owns the transaction.
 * <p>
 * Failure mapping (no exception text reaches the client, BR-008):
 * <ul>
 * <li>invalid input or an empty list: {@code 400}, before the transaction; an unknown/invalid DOCUMENT target:
 * {@code 400}, checked inside the transaction before its first write, so nothing is written;</li>
 * <li>confirmed rollback, transient or availability-related: {@code 503};</li>
 * <li>confirmed rollback, anything else: {@code 500};</li>
 * <li>uncertain outcome: {@code 503} with a message that claims neither acceptance nor rejection.</li>
 * </ul>
 * {@code requestId} is server-issued identity, not an idempotency key; recovering a lost response is not solved here
 * (plan A.10 C5).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BulkAcceptanceService {

    static final String MESSAGE_UNAVAILABLE = "Bulk document generation is temporarily unavailable. "
            + "The request was not accepted. Please try again later.";
    static final String MESSAGE_UNKNOWN = "The acceptance status of the request could not be confirmed. "
            + "Do not assume that it was accepted or that it was rejected.";
    static final String MESSAGE_INTERNAL = "Unexpected error occurred";

    private static final Set<String> SELECTION_SOURCES = Set.of("EXPLICIT", "SAVED_SELECTION", "DEFAULTS");
    private static final Set<String> TRANSIENT_SQL_STATES = Set.of("40001", "40P01", "55P03");

    /**
     * @param targetDocumentId null for an item that creates a new document ({@code CREATE}); the exact existing
     *                         document for an item on the retry path ({@code DOCUMENT})
     */
    public record AcceptedItem(UUID documentTypeId, String typeCode, String typeName, String selectionSource,
            UUID targetDocumentId) {
    }

    public record AcceptanceCommand(UUID shipmentId, String shipmentNumber, UUID requestedById,
            String requestedByName, List<AcceptedItem> items) {
    }

    private final BulkTransactionRunner runner;
    private final BulkGenerationLedger ledger;
    private final GeneratedDocumentRepository documents;

    /**
     * @param afterCommit started only when the acceptance transaction is confirmed committed; a failure of it never
     *                    turns the accepted request into an error response
     * @return the server-issued id of the accepted request
     */
    public UUID accept(AcceptanceCommand command, Runnable afterCommit) {
        validate(command);

        UUID requestId = UUID.randomUUID();
        RunOutcome<UUID> outcome = runner.run(() -> {
            // inside the transaction and before the first write: an unknown target rolls back with nothing written
            checkTargets(command);
            ledger.insertRequest(new NewRequest(requestId, command.shipmentId(), command.shipmentNumber(),
                    command.requestedById(), command.requestedByName()));
            int position = 1;
            for (AcceptedItem item : command.items()) {
                ledger.insertItem(new NewItem(UUID.randomUUID(), requestId, position++, item.documentTypeId(),
                        item.typeCode(), item.typeName(), item.selectionSource(),
                        item.targetDocumentId() == null ? "CREATE" : "DOCUMENT", item.targetDocumentId()));
            }
            ledger.insertRequestAcceptedEvent(requestId);
            return requestId;
        });

        switch (outcome.classification()) {
            case COMMITTED -> {
                startWorkers(afterCommit, requestId);
                return requestId;
            }
            case CONFIRMED_ROLLBACK -> {
                if (outcome.bodyFailure() instanceof BadRequestException invalidTarget) {
                    throw invalidTarget;
                }
                if (isTransient(outcome.bodyFailure())) {
                    log.warn("Bulk acceptance for shipment {} rolled back: transient ({})", command.shipmentId(),
                            name(outcome.bodyFailure()));
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MESSAGE_UNAVAILABLE);
                }
                log.error("Bulk acceptance for shipment {} rolled back ({})", command.shipmentId(),
                        name(outcome.bodyFailure()));
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, MESSAGE_INTERNAL);
            }
            default -> {
                log.error("Bulk acceptance for shipment {} has an uncertain outcome (request {})",
                        command.shipmentId(), requestId);
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MESSAGE_UNKNOWN);
            }
        }
    }

    // ---- validation: before any write ----

    private void validate(AcceptanceCommand command) {
        if (command == null || command.items() == null || command.items().isEmpty()) {
            throw new BadRequestException("Select at least one document type.");
        }
        if (command.shipmentId() == null || blank(command.shipmentNumber()) || command.requestedById() == null
                || blank(command.requestedByName())) {
            throw new BadRequestException("Invalid bulk generation request.");
        }
        Set<UUID> typeIds = new HashSet<>();
        for (AcceptedItem item : command.items()) {
            if (item == null || item.documentTypeId() == null || blank(item.typeCode()) || blank(item.typeName())
                    || item.selectionSource() == null || !SELECTION_SOURCES.contains(item.selectionSource())) {
                throw new BadRequestException("Invalid bulk generation item.");
            }
            if (!typeIds.add(item.documentTypeId())) {
                throw new BadRequestException("Each document type can appear only once.");
            }
        }
    }

    /** Runs inside the acceptance transaction; a lookup failure propagates and is mapped like any rollback. */
    private void checkTargets(AcceptanceCommand command) {
        for (AcceptedItem item : command.items()) {
            if (item.targetDocumentId() != null && !isKnownTarget(command.shipmentId(), item)) {
                throw new BadRequestException("The document to retry was not found for this shipment and type.");
            }
        }
    }

    /** The target must be an existing, non-cancelled document of this shipment and type; it is never looked up again. */
    private boolean isKnownTarget(UUID shipmentId, AcceptedItem item) {
        List<GeneratedDocument> candidates = documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(
                shipmentId, item.documentTypeId(), DocumentStatus.CANCELLED);
        return candidates.stream().anyMatch(d -> item.targetDocumentId().equals(d.getId()));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    // ---- after the outcome ----

    private void startWorkers(Runnable afterCommit, UUID requestId) {
        if (afterCommit == null) {
            return;
        }
        try {
            afterCommit.run();
        } catch (RuntimeException e) {
            // the request is committed and authoritative; a worker start failure is not an acceptance failure
            log.error("Bulk request {} was accepted but its workers could not be started ({})", requestId,
                    e.getClass().getSimpleName());
        }
    }

    /** Transient or availability-related: worth resubmitting; nothing else says why. */
    private static boolean isTransient(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof TransientDataAccessException || t instanceof QueryTimeoutException
                    || t instanceof DataAccessResourceFailureException || t instanceof CannotCreateTransactionException) {
                return true;
            }
            if (t instanceof SQLException sql && sql.getSQLState() != null
                    && (sql.getSQLState().startsWith("08") || sql.getSQLState().startsWith("53")
                            || TRANSIENT_SQL_STATES.contains(sql.getSQLState()))) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    private static String name(Throwable t) {
        return t == null ? "none" : t.getClass().getSimpleName();
    }
}
