package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.MissingSelectedRowsException;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.RetryResult;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.document.type.DocumentTypeReadiness.Readiness;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkItemRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;

/**
 * Spec 011 S-01/S-02: the orchestrator runs every item as its own transaction through the real
 * {@link BulkTransactionRunner} (on a transaction manager that records begin, commit and rollback), maps the
 * runner's classification, and settles an uncertain commit only from the persisted state (DEC-01, DEC-03, DEC-14).
 * The executor and the repositories are mocks; commit and rollback against PostgreSQL are separate tests.
 */
class ShipmentBulkGenerationTransactionTest {

    private static final String USER = "requester";

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final ShipmentDocumentSelectionService shipmentSelections = mock(ShipmentDocumentSelectionService.class);
    private final DocumentTypeRepository types = mock(DocumentTypeRepository.class);
    private final DocumentTypeReadiness readiness = mock(DocumentTypeReadiness.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final DocumentDataResolver dataResolver = mock(DocumentDataResolver.class);
    private final DocumentSelectionService selectionRules = mock(DocumentSelectionService.class);
    private final SignatureService signatures = mock(SignatureService.class);
    private final ShipmentBulkItemExecutor executor = mock(ShipmentBulkItemExecutor.class);
    private final DocumentDataAccess dataAccess = mock(DocumentDataAccess.class);
    private final AuditLogService auditLog = mock(AuditLogService.class);
    private final RecordingTransactionManager tx = new RecordingTransactionManager();
    private final BulkTransactionRunner runner = new BulkTransactionRunner(tx);

    private final ShipmentBulkGenerationService service = new ShipmentBulkGenerationService(shipments,
            shipmentSelections, types, readiness, documents, dataResolver, selectionRules, signatures, executor, runner,
            dataAccess, auditLog);

    private final UUID shipmentId = UUID.randomUUID();
    private DocumentType invoice;
    private DocumentType packing;

    @BeforeEach
    void aReadyShipmentAndTwoReadyTypes() {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(USER, "n/a", List.of()));
        Shipment shipment = new Shipment();
        shipment.setId(shipmentId);
        invoice = type("INV");
        packing = type("PL");
        when(shipments.findPlainById(shipmentId)).thenReturn(Optional.of(shipment));
        when(dataResolver.resolveShipmentTables(shipmentId))
                .thenReturn(List.of(new TableData("shipments", List.of(Map.of("id", "s")))));
        when(types.findAllById(anyCollection())).thenAnswer(call -> {
            List<DocumentType> found = new ArrayList<>();
            for (Object id : (Collection<?>) call.getArgument(0)) {
                for (DocumentType t : List.of(invoice, packing)) {
                    if (t.getId().equals(id)) {
                        found.add(t);
                    }
                }
            }
            return found;
        });
        when(readiness.assess(anyCollection())).thenAnswer(call -> {
            Map<UUID, Readiness> result = new HashMap<>();
            for (Object o : (Collection<?>) call.getArgument(0)) {
                result.put(((DocumentType) o).getId(), new Readiness(true, null, List.of("EXCEL")));
            }
            return result;
        });
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), any(),
                eq(DocumentStatus.CANCELLED))).thenReturn(List.of());
        when(executor.decideCreate(any())).thenAnswer(call -> BulkTestSupport.created(
                document(invoice, DocumentStatus.PROCESSING, "N-1"), true));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    // ---- one transaction per item ----

    @Test
    void everyItemIsItsOwnCommittedTransactionAndAFailedOneDoesNotStopTheOthers() {
        when(executor.decideCreate(any())).thenAnswer(call -> {
            ShipmentBulkItemExecutor.CreateCommand c = call.getArgument(0);
            if (c.documentTypeId().equals(invoice.getId())) {
                throw new IllegalStateException("db down");
            }
            return BulkTestSupport.created(document(packing, DocumentStatus.PROCESSING, "PL-1"), true);
        });

        List<ShipmentBulkItemResult> items = generate(invoice, packing).items();

        assertThat(items).extracting(ShipmentBulkItemResult::outcome)
                .containsExactly(BulkItemOutcome.FAILED_TO_QUEUE, BulkItemOutcome.QUEUED);
        assertThat(tx.begun).isEqualTo(2);
        assertThat(tx.rolledBack).isEqualTo(1);
        assertThat(tx.committed).isEqualTo(1);
    }

    @Test
    void aQueuedItemCommitsItsTransaction() {
        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.QUEUED);
        assertThat(tx.begun).isEqualTo(1);
        assertThat(tx.committed).isEqualTo(1);
        assertThat(tx.rolledBack).isZero();
    }

    @Test
    void aDuplicateFoundUnderTheLockRollsTheTransactionBackSoTheNumberIsNotConsumed() {
        GeneratedDocument winner = document(invoice, DocumentStatus.PROCESSING, "INV-WIN");
        when(executor.decideCreate(any())).thenReturn(BulkTestSupport.created(winner, false));

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentNumber()).isEqualTo("INV-WIN");
        assertThat(tx.committed).isZero();
        assertThat(tx.rolledBack).isEqualTo(1);
    }

    @Test
    void aFailedDocumentFoundUnderTheLockRollsBackTheCreateAndIsRetriedInItsOwnTransaction() {
        GeneratedDocument failed = document(invoice, DocumentStatus.FAILED, "INV-F");
        GeneratedDocument requeued = document(invoice, DocumentStatus.PROCESSING, "INV-F");
        when(executor.decideCreate(any())).thenReturn(BulkTestSupport.created(failed, false));
        when(executor.decideRetry(any()))
                .thenReturn(BulkTestSupport.retry(RetryResult.Status.REQUEUED, requeued, true, null));

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(result.refreshed()).isTrue();
        assertThat(tx.begun).isEqualTo(2);
        assertThat(tx.rolledBack).isEqualTo(1);
        assertThat(tx.committed).isEqualTo(1);
    }

    @Test
    void aRejectionAfterTheNumberWasTakenIsRolledBack() {
        when(executor.decideCreate(any())).thenReturn(ItemDecision.rejected("NUMBERING_INACTIVE", true));

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.reason()).isEqualTo("NUMBERING_INACTIVE");
        assertThat(tx.committed).isZero();
        assertThat(tx.rolledBack).isEqualTo(1);
    }

    @Test
    void aRollbackOnlyTransactionIsNeverReportedAsQueued() {
        when(executor.decideCreate(any())).thenAnswer(call -> {
            tx.markCurrentRollbackOnly(); // an exception swallowed inside a joined collaborator leaves this behind
            return BulkTestSupport.created(document(invoice, DocumentStatus.PROCESSING, "N-1"), true);
        });

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.reason()).isEqualTo("UNEXPECTED_ERROR");
        assertThat(result.retryable()).isFalse();
        assertThat(result.documentId()).isNull();
        assertThat(tx.committed).isZero();
        assertThat(tx.rolledBack).isEqualTo(1);
    }

    // ---- typed failure classification: no blanket FAILED_TO_QUEUE ----

    @Test
    void aSelectionTheRequesterMayNotReadIsRejectedNotFailedToQueue() {
        when(executor.decideCreate(any())).thenThrow(new AccessDeniedException("no"));

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.reason()).isEqualTo("SELECTION_NOT_AUTHORIZED");
        assertThat(result.retryable()).isFalse();
        assertThat(tx.rolledBack).isEqualTo(1);
    }

    @Test
    void selectedRowsThatVanishedAreRejectedNotFailedToQueue() {
        when(executor.decideCreate(any())).thenThrow(new MissingSelectedRowsException("rows"));

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.reason()).isEqualTo("SELECTION_ROWS_MISSING");
    }

    @Test
    void aDeadlockSqlStateIsATransientRetryableFailure() {
        when(executor.decideCreate(any())).thenThrow(
                new UncategorizedSQLException("task", "sql", new SQLException("deadlock detected", "40P01")));

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.retryable()).isTrue();
        assertThat(result.reason()).isEqualTo("TRANSIENT_DATABASE_CONFLICT");
        assertThat(tx.committed).isZero();
    }

    @Test
    void anUnclassifiedFailureIsNotRetryableAndCarriesNoMessage() {
        when(executor.decideCreate(any())).thenThrow(new IllegalStateException("secret sql text"));

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.retryable()).isFalse();
        assertThat(result.reason()).isEqualTo("UNEXPECTED_ERROR");
        assertThat(result.toString()).doesNotContain("secret");
    }

    // ---- uncertain commit (DEC-03, DEC-14): settle from persisted state, never guess ----

    @Test
    void anUncertainCommitWithABlockingDocumentReportsItsActualStateAndNeverQueued() {
        GeneratedDocument visible = document(invoice, DocumentStatus.PROCESSING, "INV-1");
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), any(),
                eq(DocumentStatus.CANCELLED))).thenReturn(List.of()).thenReturn(List.of(visible));
        tx.commitFailure = new TransactionSystemException("the commit acknowledgement was lost");

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentId()).isEqualTo(visible.getId());
        assertThat(result.documentNumber()).isEqualTo("INV-1");
        assertThat(result.reason()).isNull();
    }

    @Test
    void anUncertainCommitWithACompletedDocumentReportsAlreadyExists() {
        GeneratedDocument visible = document(invoice, DocumentStatus.COMPLETED, "INV-1");
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), any(),
                eq(DocumentStatus.CANCELLED))).thenReturn(List.of()).thenReturn(List.of(visible));
        tx.commitFailure = new TransactionSystemException("lost");

        assertThat(generate(invoice).items().get(0).outcome()).isEqualTo(BulkItemOutcome.ALREADY_EXISTS);
    }

    @Test
    void anUncertainCommitWithNothingFoundIsNotInferredToBeARollback() {
        tx.commitFailure = new TransactionSystemException("lost");

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.reason()).isEqualTo("COMMIT_OUTCOME_UNCERTAIN");
        assertThat(result.retryable()).isTrue();
        assertThat(result.documentId()).isNull();
        // the pre-check and exactly one re-read of the persisted state
        verify(documents, times(2)).findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), any(),
                eq(DocumentStatus.CANCELLED));
    }

    @Test
    void anUncertainCommitWhoseRereadFailsStaysUncertain() {
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), any(),
                eq(DocumentStatus.CANCELLED))).thenReturn(List.of()).thenThrow(new IllegalStateException("db down"));
        tx.commitFailure = new TransactionSystemException("lost");

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.reason()).isEqualTo("COMMIT_OUTCOME_UNCERTAIN");
        assertThat(result.retryable()).isTrue();
    }

    @Test
    void aConfirmedRollbackIsSettledWithoutAnyRereadOfTheState() {
        when(executor.decideCreate(any())).thenThrow(new IllegalStateException("boom"));

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.reason()).isEqualTo("UNEXPECTED_ERROR");
        verify(documents, times(1)).findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), any(),
                eq(DocumentStatus.CANCELLED));
    }

    @Test
    void anUncertainRetryCommitWhoseDocumentIsNowProcessingReportsItInProgress() {
        GeneratedDocument failed = document(invoice, DocumentStatus.FAILED, "INV-F");
        GeneratedDocument nowProcessing = document(invoice, DocumentStatus.PROCESSING, "INV-F");
        nowProcessing.setId(failed.getId());
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), any(),
                eq(DocumentStatus.CANCELLED))).thenReturn(List.of(failed)).thenReturn(List.of(nowProcessing));
        when(executor.decideRetry(any()))
                .thenReturn(BulkTestSupport.retry(RetryResult.Status.REQUEUED, nowProcessing, true, null));
        tx.commitFailure = new TransactionSystemException("lost");

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentStatus()).isEqualTo("PROCESSING");
    }

    @Test
    void anUncertainRetryCommitWhoseDocumentIsStillFailedStaysUncertain() {
        GeneratedDocument failed = document(invoice, DocumentStatus.FAILED, "INV-F");
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), any(),
                eq(DocumentStatus.CANCELLED))).thenReturn(List.of(failed)).thenReturn(List.of(failed));
        when(executor.decideRetry(any()))
                .thenReturn(BulkTestSupport.retry(RetryResult.Status.REQUEUED, failed, true, null));
        tx.commitFailure = new TransactionSystemException("lost");

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.reason()).isEqualTo("COMMIT_OUTCOME_UNCERTAIN");
        assertThat(result.retryable()).isTrue();
    }

    @Test
    void aTransactionThatCannotStartIsUncertainAndNothingIsClaimed() {
        tx.beginFailure = new org.springframework.transaction.CannotCreateTransactionException("no connection");

        ShipmentBulkItemResult result = generate(invoice).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.reason()).isEqualTo("COMMIT_OUTCOME_UNCERTAIN");
        assertThat(tx.committed).isZero();
    }

    // ---- helpers ----

    private com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse generate(DocumentType... requested) {
        List<ShipmentBulkItemRequest> items = new ArrayList<>();
        for (DocumentType t : requested) {
            items.add(new ShipmentBulkItemRequest(t.getId(), null, null, null, null, null));
        }
        return service.generate(shipmentId, new ShipmentBulkGenerationRequest(items));
    }

    private static DocumentType type(String code) {
        DocumentType t = new DocumentType();
        t.setId(UUID.randomUUID());
        t.setCode(code);
        t.setName(code + " name");
        return t;
    }

    private GeneratedDocument document(DocumentType type, DocumentStatus status, String number) {
        GeneratedDocument d = new GeneratedDocument();
        d.setId(UUID.randomUUID());
        d.setDocumentType(type);
        d.setDocumentNumber(number);
        d.setStatus(status);
        d.setBulkGenerated(true);
        d.setGenerationAttempts(1);
        d.setCreatedAt(Instant.parse("2026-07-01T10:00:00Z"));
        d.setCreatedBy(USER);
        return d;
    }
}
