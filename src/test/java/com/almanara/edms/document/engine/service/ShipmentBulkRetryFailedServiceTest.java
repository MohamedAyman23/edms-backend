package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.TransactionSystemException;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.RetryCommand;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.RetryResult;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;
import com.almanara.edms.shipment.dto.ShipmentBulkRetryFailedRequest;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;

/**
 * Spec 011 RA-01/RA-02: retry every eligible failed bulk document of a shipment (DEC-12, DEC-15). The retry itself is
 * the bulk request's, so its snapshot refresh, requeue and outbox row (one transaction per document, through the real
 * {@link BulkTransactionRunner}) are asserted at the executor and in the PostgreSQL tests; here the orchestration is:
 * the candidates and their bound and order, the options applied to each document, the duplicate rule per type, the
 * isolation between documents, and that nothing is ever created.
 */
class ShipmentBulkRetryFailedServiceTest {

    private static final String USER = "requester";

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final DocumentDataResolver dataResolver = mock(DocumentDataResolver.class);
    private final SignatureService signatures = mock(SignatureService.class);
    private final ShipmentBulkItemExecutor executor = mock(ShipmentBulkItemExecutor.class);
    private final DocumentDataAccess dataAccess = mock(DocumentDataAccess.class);
    private final AuditLogService auditLog = mock(AuditLogService.class);
    private final RecordingTransactionManager tx = new RecordingTransactionManager();

    private final ShipmentBulkGenerationService service = new ShipmentBulkGenerationService(shipments,
            mock(ShipmentDocumentSelectionService.class), mock(DocumentTypeRepository.class),
            mock(DocumentTypeReadiness.class), documents, dataResolver, mock(DocumentSelectionService.class), signatures,
            executor, new BulkTransactionRunner(tx), dataAccess, auditLog);

    private final UUID shipmentId = UUID.randomUUID();
    private final List<TableData> tables = List.of(new TableData("shipments", List.of(Map.of("id", "s"))));
    private DocumentType invoice;
    private DocumentType packing;

    @BeforeEach
    void aShipmentWithTwoFailedBulkDocuments() {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(USER, "n/a", List.of()));
        Shipment shipment = new Shipment();
        shipment.setId(shipmentId);
        invoice = type("INV");
        packing = type("PL");
        when(shipments.findPlainById(shipmentId)).thenReturn(Optional.of(shipment));
        when(dataResolver.resolveShipmentTables(shipmentId)).thenReturn(tables);
        when(documents.findRetryFailedCandidates(eq(shipmentId), eq(DocumentStatus.FAILED), eq(DocumentStatus.CANCELLED), any(Pageable.class)))
                .thenReturn(List.of());
        org.mockito.Mockito.doAnswer(call -> {
            RetryCommand c = call.getArgument(0);
            return BulkTestSupport.retry(RetryResult.Status.REQUEUED,
                    document(c.documentTypeId().equals(invoice.getId()) ? invoice : packing, DocumentStatus.PROCESSING,
                            true, 10), true, null);
        }).when(executor).decideRetry(any());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    // ---- candidates, order, bound ----

    @Test
    void withNoCandidateNothingIsResolvedRunOrCreated() {
        ShipmentBulkGenerationResponse response = service.retryFailed(shipmentId, null);

        assertThat(response.items()).isEmpty();
        verify(dataResolver, never()).resolveShipmentTables(any());
        verifyNoInteractions(executor);
        assertThat(tx.begun).isZero();
        verify(auditLog, times(1)).logAction(eq("Shipment"), eq(shipmentId.toString()),
                eq("BULK_DOCUMENT_RETRY_FAILED"), any(), any());
    }

    @Test
    void eachEligibleDocumentIsRetriedInItsOwnTransactionInTheOrderOfTheCandidates() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument failedPacking = failed(packing, 10);
        candidates(failedInvoice, failedPacking);
        live(invoice, failedInvoice);
        live(packing, failedPacking);

        ShipmentBulkGenerationResponse response = service.retryFailed(shipmentId, null);

        assertThat(response.items()).extracting(ShipmentBulkItemResult::documentTypeCode).containsExactly("INV", "PL");
        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome)
                .containsOnly(BulkItemOutcome.REQUEUED);
        assertThat(tx.begun).isEqualTo(2);
        assertThat(tx.committed).isEqualTo(2);
        verify(dataResolver, times(1)).resolveShipmentTables(shipmentId);
        ArgumentCaptor<RetryCommand> commands = ArgumentCaptor.forClass(RetryCommand.class);
        verify(executor, times(2)).decideRetry(commands.capture());
        assertThat(commands.getAllValues()).extracting(RetryCommand::documentId)
                .containsExactly(failedInvoice.getId(), failedPacking.getId());
        assertThat(commands.getAllValues()).allSatisfy(c -> assertThat(c.shipmentTables()).isSameAs(tables));
    }

    @Test
    void theCandidateQueryIsBoundedToFiftyDocuments() {
        service.retryFailed(shipmentId, null);

        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(documents).findRetryFailedCandidates(eq(shipmentId), eq(DocumentStatus.FAILED), eq(DocumentStatus.CANCELLED), page.capture());
        assertThat(page.getValue().getPageNumber()).isZero();
        assertThat(page.getValue().getPageSize()).isEqualTo(50);
    }

    @Test
    void anUnknownOrInactiveShipmentIs404BeforeAnyCandidateIsRead() {
        UUID unknown = UUID.randomUUID();
        when(shipments.findPlainById(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.retryFailed(unknown, null)).isInstanceOf(ResourceNotFoundException.class);

        verify(documents, never()).findRetryFailedCandidates(any(), any(), any(), any());
    }

    // ---- options (DEC-15) ----

    @Test
    void anOmittedBodyMeansNoPdfAndNoSignature() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        candidates(failedInvoice);
        live(invoice, failedInvoice);

        service.retryFailed(shipmentId, null);
        service.retryFailed(shipmentId, new ShipmentBulkRetryFailedRequest(null, null));

        ArgumentCaptor<RetryCommand> commands = ArgumentCaptor.forClass(RetryCommand.class);
        verify(executor, times(2)).decideRetry(commands.capture());
        assertThat(commands.getAllValues()).allSatisfy(c -> {
            assertThat(c.wantsPdf()).isFalse();
            assertThat(c.signatureId()).isNull();
        });
    }

    @Test
    void theSuppliedOptionsApplyToEveryRetriedDocument() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument failedPacking = failed(packing, 10);
        candidates(failedInvoice, failedPacking);
        live(invoice, failedInvoice);
        live(packing, failedPacking);
        UUID signature = UUID.randomUUID();
        when(signatures.resolveForStamping(signature, USER)).thenReturn(mock(Signature.class));

        service.retryFailed(shipmentId, new ShipmentBulkRetryFailedRequest(true, signature));

        ArgumentCaptor<RetryCommand> commands = ArgumentCaptor.forClass(RetryCommand.class);
        verify(executor, times(2)).decideRetry(commands.capture());
        assertThat(commands.getAllValues()).allSatisfy(c -> {
            assertThat(c.wantsPdf()).isTrue();
            assertThat(c.signatureId()).isEqualTo(signature);
        });
    }

    @Test
    void aSignatureTheRequesterDoesNotOwnRejectsEveryItemAndNothingRuns() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument failedPacking = failed(packing, 10);
        candidates(failedInvoice, failedPacking);
        live(invoice, failedInvoice);
        live(packing, failedPacking);
        UUID signature = UUID.randomUUID();
        when(signatures.resolveForStamping(signature, USER)).thenReturn(null);

        ShipmentBulkGenerationResponse response = service.retryFailed(shipmentId,
                new ShipmentBulkRetryFailedRequest(false, signature));

        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome)
                .containsOnly(BulkItemOutcome.REJECTED);
        assertThat(response.items()).extracting(ShipmentBulkItemResult::reason).containsOnly("SIGNATURE_NOT_OWNED");
        verify(executor, never()).decideRetry(any());
        assertThat(tx.begun).isZero();
    }

    // ---- the duplicate rule per type; never a creation ----

    @Test
    void aCandidateBlockedByAProcessingDocumentIsRejectedAsItself() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument processing = document(invoice, DocumentStatus.PROCESSING, false, 20);
        candidates(failedInvoice);
        live(invoice, failedInvoice, processing);

        ShipmentBulkItemResult result = service.retryFailed(shipmentId, null).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.documentId()).isEqualTo(failedInvoice.getId());
        assertThat(result.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        verify(executor, never()).decideRetry(any());
    }

    @Test
    void aCandidateBlockedByACompletedDocumentIsRejectedAsItself() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument completed = document(invoice, DocumentStatus.COMPLETED, false, 20);
        candidates(failedInvoice);
        live(invoice, failedInvoice, completed);

        ShipmentBulkItemResult result = service.retryFailed(shipmentId, null).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.documentId()).isEqualTo(failedInvoice.getId());
        assertThat(result.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        verify(executor, never()).decideRetry(any());
    }

    @Test
    void aBlockingDocumentReportsEveryFailedCandidateOfTheTypeAndNoneIsRetried() {
        GeneratedDocument older = failed(invoice, 10);
        GeneratedDocument newer = failed(invoice, 20);
        GeneratedDocument processing = document(invoice, DocumentStatus.PROCESSING, false, 30);
        candidates(older, newer);
        live(invoice, older, newer, processing);

        List<ShipmentBulkItemResult> items = service.retryFailed(shipmentId, null).items();

        assertThat(items).hasSize(2);
        assertThat(items).extracting(ShipmentBulkItemResult::outcome).containsOnly(BulkItemOutcome.REJECTED);
        assertThat(items).extracting(ShipmentBulkItemResult::documentId).containsExactly(older.getId(),
                newer.getId());
        assertThat(items).extracting(ShipmentBulkItemResult::reason).containsOnly("DOCUMENT_NO_LONGER_RETRYABLE");
        verify(executor, never()).decideRetry(any());
        verify(executor, never()).decideCreate(any());
    }

    @Test
    void severalFailedDocumentsOfATypeGiveOneItemEachAndOnlyTheMostRecentIsRequeued() {
        GeneratedDocument older = failed(invoice, 10);
        GeneratedDocument newer = failed(invoice, 20);
        candidates(older, newer);
        live(invoice, older, newer);
        requeueMarksProcessing(older, newer);

        List<ShipmentBulkItemResult> items = service.retryFailed(shipmentId, null).items();

        // one item per candidate, in the order of the candidates; the older one is blocked by the live newer one and
        // is reported as itself, rejected (D-D)
        assertThat(items).hasSize(2);
        assertThat(items.get(0).outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(items.get(0).documentId()).isEqualTo(older.getId());
        assertThat(items.get(0).reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        assertThat(items.get(1).outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(items.get(1).documentId()).isEqualTo(newer.getId());
        ArgumentCaptor<RetryCommand> command = ArgumentCaptor.forClass(RetryCommand.class);
        verify(executor, times(1)).decideRetry(command.capture());
        assertThat(command.getValue().documentId()).isEqualTo(newer.getId());
        assertThat(older.getStatus()).isEqualTo(DocumentStatus.FAILED);
    }

    @Test
    void whenTheMostRecentFailedDocumentCannotBeQueuedTheNextOlderOneIsTried() {
        GeneratedDocument older = failed(invoice, 10);
        GeneratedDocument newer = failed(invoice, 20);
        candidates(older, newer);
        live(invoice, older, newer);
        org.mockito.Mockito.doAnswer(call -> {
            RetryCommand c = call.getArgument(0);
            if (c.documentId().equals(newer.getId())) {
                throw new UncategorizedSQLException("t", "sql", new SQLException("deadlock detected", "40P01"));
            }
            older.setStatus(DocumentStatus.PROCESSING);
            return BulkTestSupport.retry(RetryResult.Status.REQUEUED, older, true, null);
        }).when(executor).decideRetry(any());

        List<ShipmentBulkItemResult> items = service.retryFailed(shipmentId, null).items();

        assertThat(items).extracting(ShipmentBulkItemResult::outcome).containsExactly(BulkItemOutcome.REQUEUED,
                BulkItemOutcome.FAILED_TO_QUEUE);
        verify(executor, times(2)).decideRetry(any());
    }

    @Test
    void aFailedManualDocumentOfTheTypeIsNotAnEligibleCandidateAndStaysFailed() {
        GeneratedDocument oldBulk = failed(invoice, 10);
        GeneratedDocument newerManual = document(invoice, DocumentStatus.FAILED, false, 30);
        candidates(oldBulk);
        live(invoice, oldBulk, newerManual);

        ShipmentBulkGenerationResponse response = service.retryFailed(shipmentId, null);

        assertThat(response.items()).hasSize(1);
        ArgumentCaptor<RetryCommand> command = ArgumentCaptor.forClass(RetryCommand.class);
        verify(executor, times(1)).decideRetry(command.capture());
        assertThat(command.getValue().documentId()).isEqualTo(oldBulk.getId());
        assertThat(newerManual.getStatus()).isEqualTo(DocumentStatus.FAILED);
        verify(executor, never()).decideCreate(any());
    }

    @Test
    void aCandidateThatDisappearedBeforeTheLockStillGetsItsItemFromTheLockedRecheckAndNothingIsCreated() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        candidates(failedInvoice);
        live(invoice); // cancelled or deactivated meanwhile
        org.mockito.Mockito.doReturn(BulkTestSupport.retry(RetryResult.Status.REJECTED, null, false,
                "DOCUMENT_NO_LONGER_RETRYABLE")).when(executor).decideRetry(any());

        List<ShipmentBulkItemResult> items = service.retryFailed(shipmentId, null).items();

        assertThat(items).hasSize(1);
        assertThat(items.get(0).outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(items.get(0).reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        verify(executor, never()).decideCreate(any());
    }

    @Test
    void fiftyCandidatesOfTwoTypesGiveFiftyItemsAndOnlyOneRequeuePerType() {
        List<GeneratedDocument> invoices = new ArrayList<>();
        List<GeneratedDocument> packings = new ArrayList<>();
        List<GeneratedDocument> all = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            invoices.add(failed(invoice, i));
            packings.add(failed(packing, i));
        }
        all.addAll(invoices);
        all.addAll(packings);
        candidates(all.toArray(new GeneratedDocument[0]));
        live(invoice, invoices.toArray(new GeneratedDocument[0]));
        live(packing, packings.toArray(new GeneratedDocument[0]));
        requeueMarksProcessing(all.toArray(new GeneratedDocument[0]));

        List<ShipmentBulkItemResult> items = service.retryFailed(shipmentId, null).items();

        assertThat(items).hasSize(50);
        assertThat(items.subList(0, 25)).extracting(ShipmentBulkItemResult::documentTypeCode).containsOnly("INV");
        assertThat(items.subList(25, 50)).extracting(ShipmentBulkItemResult::documentTypeCode).containsOnly("PL");
        assertThat(items).filteredOn(i -> i.outcome() == BulkItemOutcome.REQUEUED).hasSize(2);
        verify(executor, times(2)).decideRetry(any());
    }

    @Test
    void fiftyCandidatesOfDistinctTypesAreAllRetriedEachInItsOwnTransaction() {
        List<GeneratedDocument> all = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            DocumentType t = type("T" + String.format("%02d", i));
            GeneratedDocument d = failed(t, i);
            all.add(d);
            live(t, d);
        }
        candidates(all.toArray(new GeneratedDocument[0]));
        org.mockito.Mockito.doAnswer(call -> {
            RetryCommand c = call.getArgument(0);
            GeneratedDocument d = all.stream().filter(x -> x.getId().equals(c.documentId())).findFirst().orElseThrow();
            return BulkTestSupport.retry(RetryResult.Status.REQUEUED, d, true, null);
        }).when(executor).decideRetry(any());

        List<ShipmentBulkItemResult> items = service.retryFailed(shipmentId, null).items();

        assertThat(items).hasSize(50);
        assertThat(items).extracting(ShipmentBulkItemResult::outcome).containsOnly(BulkItemOutcome.REQUEUED);
        assertThat(tx.begun).isEqualTo(50);
        assertThat(tx.committed).isEqualTo(50);
    }

    @Test
    void anInactiveTypeAndUnreadableDataAreRejectedPerItem() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument failedPacking = failed(packing, 10);
        invoice.setActive(false);
        candidates(failedInvoice, failedPacking);
        live(invoice, failedInvoice);
        live(packing, failedPacking);
        doThrow(new AccessDeniedException("no")).when(dataAccess).requireDocumentDataReadable(failedPacking.getId());

        List<ShipmentBulkItemResult> items = service.retryFailed(shipmentId, null).items();

        assertThat(items).extracting(ShipmentBulkItemResult::reason).containsExactly("TYPE_INACTIVE",
                "DATA_NOT_READABLE");
        verify(executor, never()).decideRetry(any());
    }

    // ---- isolation and outcomes ----

    @Test
    void aFailedItemDoesNotStopTheOthers() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument failedPacking = failed(packing, 10);
        candidates(failedInvoice, failedPacking);
        live(invoice, failedInvoice);
        live(packing, failedPacking);
        org.mockito.Mockito.doAnswer(call -> {
            RetryCommand c = call.getArgument(0);
            if (c.documentTypeId().equals(invoice.getId())) {
                throw new UncategorizedSQLException("t", "sql", new SQLException("deadlock detected", "40P01"));
            }
            return BulkTestSupport.retry(RetryResult.Status.REQUEUED, failedPacking, true, null);
        }).when(executor).decideRetry(any());

        List<ShipmentBulkItemResult> items = service.retryFailed(shipmentId, null).items();

        assertThat(items).extracting(ShipmentBulkItemResult::outcome).containsExactly(BulkItemOutcome.FAILED_TO_QUEUE,
                BulkItemOutcome.REQUEUED);
        assertThat(items.get(0).retryable()).isTrue();
        assertThat(items.get(0).reason()).isEqualTo("TRANSIENT_DATABASE_CONFLICT");
        assertThat(tx.rolledBack).isEqualTo(1);
        assertThat(tx.committed).isEqualTo(1);
    }

    @Test
    void aLostRaceIsInProgressAndKeepsNothing() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        candidates(failedInvoice);
        live(invoice, failedInvoice);
        winnerRereadAfterTheRace(failedInvoice);
        org.mockito.Mockito.doReturn(BulkTestSupport.retry(RetryResult.Status.LOST_RACE, null, false, null))
                .when(executor).decideRetry(any());

        ShipmentBulkItemResult result = service.retryFailed(shipmentId, null).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentId()).isEqualTo(failedInvoice.getId());
        assertThat(tx.committed).isZero();
        assertThat(tx.rolledBack).isEqualTo(1);
    }

    @Test
    void aWrappedOptimisticLockFailureIsALostRace() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        candidates(failedInvoice);
        live(invoice, failedInvoice);
        winnerRereadAfterTheRace(failedInvoice);
        org.mockito.Mockito.doThrow(new RuntimeException(
                new org.springframework.orm.ObjectOptimisticLockingFailureException(GeneratedDocument.class,
                        failedInvoice.getId()))).when(executor).decideRetry(any());

        ShipmentBulkItemResult result = service.retryFailed(shipmentId, null).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentId()).isEqualTo(failedInvoice.getId());
        assertThat(tx.committed).isZero();
        assertThat(tx.rolledBack).isEqualTo(1);
    }

    @Test
    void aSiblingFoundUnderTheLockRejectsTheCandidateAsItself() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument sibling = document(invoice, DocumentStatus.PROCESSING, false, 20);
        candidates(failedInvoice);
        live(invoice, failedInvoice); // the sibling committed after the cheap read
        org.mockito.Mockito.doReturn(BulkTestSupport.retry(RetryResult.Status.IN_PROGRESS, sibling, false, null))
                .when(executor).decideRetry(any());

        ShipmentBulkItemResult result = service.retryFailed(shipmentId, null).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.documentId()).isEqualTo(failedInvoice.getId());
        assertThat(result.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
    }

    @Test
    void anErrorInOneCandidateStillWritesTheRequestAuditAndPropagates() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument failedPacking = failed(packing, 10);
        candidates(failedInvoice, failedPacking);
        live(invoice, failedInvoice);
        live(packing, failedPacking);
        // processed by type code: INV first (requeued), then PL (the Error)
        org.mockito.Mockito.doAnswer(call -> {
            RetryCommand c = call.getArgument(0);
            if (c.documentTypeId().equals(packing.getId())) {
                throw new AssertionError("boom");
            }
            return BulkTestSupport.retry(RetryResult.Status.REQUEUED, document(invoice, DocumentStatus.PROCESSING,
                    true, 10), true, null);
        }).when(executor).decideRetry(any());

        assertThatThrownBy(() -> service.retryFailed(shipmentId, null)).isInstanceOf(AssertionError.class);

        ArgumentCaptor<Object> summary = ArgumentCaptor.forClass(Object.class);
        verify(auditLog, times(1)).logAction(eq("Shipment"), eq(shipmentId.toString()),
                eq("BULK_DOCUMENT_RETRY_FAILED"), any(), summary.capture());
        Map<?, ?> audited = (Map<?, ?>) summary.getValue();
        assertThat(audited.get("items")).isEqualTo(1);
        assertThat(audited.get("interrupted")).isEqualTo(true);
        assertThat(((Map<?, ?>) audited.get("outcomes")).get("REQUEUED")).isEqualTo(List.of("INV"));
    }

    @Test
    void aDocumentNoLongerEligibleUnderTheLockIsRejectedNotRetried() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        candidates(failedInvoice);
        live(invoice, failedInvoice);
        org.mockito.Mockito.doReturn(BulkTestSupport.retry(RetryResult.Status.REJECTED, null, false,
                "DOCUMENT_NO_LONGER_RETRYABLE")).when(executor).decideRetry(any());

        ShipmentBulkItemResult result = service.retryFailed(shipmentId, null).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        assertThat(result.documentId()).isNull();
    }

    @Test
    void aCandidateAnotherRequestAlreadyRequeuedIsInProgressNotRejected() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument nowProcessing = document(invoice, DocumentStatus.PROCESSING, true, 10);
        nowProcessing.setId(failedInvoice.getId());
        candidates(failedInvoice);
        live(invoice, nowProcessing);

        ShipmentBulkItemResult result = service.retryFailed(shipmentId, null).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentId()).isEqualTo(failedInvoice.getId());
        assertThat(result.retryable()).isFalse();
        assertThat(result.reason()).isNull();
        verify(executor, never()).decideRetry(any());
    }

    @Test
    void aCandidateAnotherRequestAlreadyRequeuedAndFinishedIsAlreadyExistsNotRejected() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument nowCompleted = document(invoice, DocumentStatus.COMPLETED, true, 10);
        nowCompleted.setId(failedInvoice.getId());
        candidates(failedInvoice);
        live(invoice, nowCompleted);

        ShipmentBulkItemResult result = service.retryFailed(shipmentId, null).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.ALREADY_EXISTS);
        assertThat(result.documentId()).isEqualTo(failedInvoice.getId());
        assertThat(result.retryable()).isFalse();
        assertThat(result.reason()).isNull();
        verify(executor, never()).decideRetry(any());
    }

    // decision Q-UC: the named document is re-read and reported as itself, never a live sibling of its type
    @Test
    void anUncertainCommitIsSettledFromTheNamedDocumentAsItIsNow() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument sibling = document(invoice, DocumentStatus.PROCESSING, false, 30);
        candidates(failedInvoice);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), eq(invoice.getId()),
                eq(DocumentStatus.CANCELLED))).thenReturn(List.of(failedInvoice))
                .thenReturn(List.of(failedInvoice, sibling));
        winnerRereadAfterTheRace(failedInvoice); // the named document, now PROCESSING and linked
        tx.commitFailure = new TransactionSystemException("lost");

        ShipmentBulkItemResult result = service.retryFailed(shipmentId, null).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentId()).isEqualTo(failedInvoice.getId());
    }

    @Test
    void anUncertainCommitOfANamedDocumentNoLongerFailedIsAlreadyExists() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        candidates(failedInvoice);
        live(invoice, failedInvoice);
        GeneratedDocument completed = document(invoice, DocumentStatus.COMPLETED, true, 10);
        completed.setId(failedInvoice.getId());
        Shipment linked = new Shipment();
        linked.setId(shipmentId);
        completed.setShipment(linked);
        when(documents.findById(failedInvoice.getId())).thenReturn(Optional.of(completed));
        tx.commitFailure = new TransactionSystemException("lost");

        ShipmentBulkItemResult result = service.retryFailed(shipmentId, null).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.ALREADY_EXISTS);
        assertThat(result.documentId()).isEqualTo(failedInvoice.getId());
    }

    @Test
    void anUncertainCommitThatLeavesTheDocumentFailedStaysUncertain() {
        GeneratedDocument failedInvoice = failed(invoice, 10);
        GeneratedDocument sibling = document(invoice, DocumentStatus.PROCESSING, false, 30);
        candidates(failedInvoice);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), eq(invoice.getId()),
                eq(DocumentStatus.CANCELLED))).thenReturn(List.of(failedInvoice))
                .thenReturn(List.of(failedInvoice, sibling));
        when(documents.findById(failedInvoice.getId())).thenReturn(Optional.of(failedInvoice));
        tx.commitFailure = new TransactionSystemException("lost");

        ShipmentBulkItemResult result = service.retryFailed(shipmentId, null).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.reason()).isEqualTo("COMMIT_OUTCOME_UNCERTAIN");
        assertThat(result.retryable()).isTrue();
    }

    // ---- helpers ----

    /** A requeue turns the retried document live, as the database would show it to the next read. */
    private void requeueMarksProcessing(GeneratedDocument... docs) {
        org.mockito.Mockito.doAnswer(call -> {
            RetryCommand c = call.getArgument(0);
            GeneratedDocument d = List.of(docs).stream().filter(x -> x.getId().equals(c.documentId())).findFirst()
                    .orElseThrow();
            d.setStatus(DocumentStatus.PROCESSING);
            return BulkTestSupport.retry(RetryResult.Status.REQUEUED, d, true, null);
        }).when(executor).decideRetry(any());
    }

    /** The lost-race re-read by id: the winner's document, the same id, processing and linked to the shipment. */
    private void winnerRereadAfterTheRace(GeneratedDocument candidate) {
        GeneratedDocument winner = document(candidate.getDocumentType(), DocumentStatus.PROCESSING, true, 10);
        winner.setId(candidate.getId());
        Shipment linked = new Shipment();
        linked.setId(shipmentId);
        winner.setShipment(linked);
        when(documents.findById(candidate.getId())).thenReturn(Optional.of(winner));
    }

    private void candidates(GeneratedDocument... docs) {
        when(documents.findRetryFailedCandidates(eq(shipmentId), eq(DocumentStatus.FAILED), eq(DocumentStatus.CANCELLED), any(Pageable.class)))
                .thenReturn(List.of(docs));
    }

    private void live(DocumentType type, GeneratedDocument... docs) {
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), eq(type.getId()),
                eq(DocumentStatus.CANCELLED))).thenReturn(new ArrayList<>(List.of(docs)));
    }

    private static DocumentType type(String code) {
        DocumentType t = new DocumentType();
        t.setId(UUID.randomUUID());
        t.setCode(code);
        t.setName(code + " name");
        return t;
    }

    private GeneratedDocument failed(DocumentType type, int minute) {
        return document(type, DocumentStatus.FAILED, true, minute);
    }

    private GeneratedDocument document(DocumentType type, DocumentStatus status, boolean bulk, int minute) {
        GeneratedDocument d = new GeneratedDocument();
        d.setId(UUID.randomUUID());
        d.setDocumentType(type);
        d.setDocumentNumber(type.getCode() + "-" + minute);
        d.setStatus(status);
        d.setSynced(false);
        d.setBulkGenerated(bulk);
        d.setGenerationAttempts(2);
        d.setCreatedAt(Instant.parse("2026-07-01T10:00:00Z").plusSeconds(60L * minute));
        d.setCreatedBy(USER);
        return d;
    }
}
