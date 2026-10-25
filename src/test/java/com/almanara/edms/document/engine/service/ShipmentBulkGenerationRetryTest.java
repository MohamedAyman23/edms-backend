package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.dto.TableData;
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
import com.almanara.edms.document.type.DocumentTypeReadiness.Readiness;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.BulkOrigin;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkItemRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;

/**
 * Spec 011 T029 (Red), orchestrator side: an existing FAILED document of the item's type is <em>retried</em>, not
 * recreated. The orchestrator runs the checks that need no transaction (type active, signature ownership, data
 * readable — the manual requeue's, in that spirit) and hands the atomic work to
 * {@code ShipmentBulkItemExecutor.decideRetry(RetryCommand)}, which answers with a typed {@link RetryResult}.
 * <p>
 * Contract pinned here, for T030 (none of these types exists yet):
 * <ul>
 * <li>{@code ShipmentBulkGenerationService} also takes a {@code DocumentDataAccess} (the T028 test was extended with
 * it);</li>
 * <li>{@code RetryCommand(shipmentId, documentId, userId, wantsPdf, signatureId, shipmentTables)};</li>
 * <li>{@code RetryResult(status, document, refreshed, reason)} with {@code Status} {@code REQUEUED},
 * {@code IN_PROGRESS}, {@code ALREADY_EXISTS}, {@code REJECTED}, {@code LOST_RACE}.</li>
 * </ul>
 * No template or numbering readiness decision applies to a retry (spec PRE/RETRY). Reason codes pinned exactly:
 * {@code TYPE_INACTIVE}, {@code DOCUMENT_NO_LONGER_RETRYABLE}, {@code SELECTION_ROWS_MISSING} and
 * {@code TRANSIENT_DATABASE_CONFLICT}; every other reason here only pins a fixed, client-safe code.
 */
class ShipmentBulkGenerationRetryTest {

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
    private final com.almanara.edms.document.engine.ledger.BulkTransactionRunner runner =
            new com.almanara.edms.document.engine.ledger.BulkTransactionRunner(tx);

    private final ShipmentBulkGenerationService service = new ShipmentBulkGenerationService(shipments,
            shipmentSelections, types, readiness, documents, dataResolver, selectionRules, signatures, executor, runner,
            dataAccess, auditLog);

    private static final String USER = "requester";

    private final UUID shipmentId = UUID.randomUUID();
    private final List<TableData> shipmentTables = List.of(new TableData("shipments", List.of(Map.of("id", "s"))));
    private DocumentType invoice;
    private DocumentType packing;
    private GeneratedDocument failed;
    private final Map<UUID, Readiness> readinessById = new HashMap<>();

    @BeforeEach
    void aShipmentWithAFailedInvoice() {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(USER, "n/a", List.of()));
        Shipment shipment = new Shipment();
        shipment.setId(shipmentId);
        invoice = type("INV");
        packing = type("PL");
        failed = document(invoice, DocumentStatus.FAILED, 3, true, false);
        when(shipments.findPlainById(shipmentId)).thenReturn(Optional.of(shipment));
        when(dataResolver.resolveShipmentTables(shipmentId)).thenReturn(shipmentTables);
        when(types.findAllById(anyCollection())).thenAnswer(call -> {
            List<DocumentType> found = new java.util.ArrayList<>();
            for (Object id : (java.util.Collection<?>) call.getArgument(0)) {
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
            for (Object o : (java.util.Collection<?>) call.getArgument(0)) {
                DocumentType t = (DocumentType) o;
                result.put(t.getId(), readinessById.getOrDefault(t.getId(),
                        new Readiness(true, null, List.of("EXCEL"))));
            }
            return result;
        });
        existing(invoice, failed);
        existing(packing);
        when(executor.decideRetry(any())).thenAnswer(call -> {
            RetryCommand c = call.getArgument(0);
            if (c == null) {
                return null; // a later when(executor...(any())) re-stubbing call evaluates this answer once
            }
            GeneratedDocument queued = document(invoice, DocumentStatus.PROCESSING, 3, failed.isBulkGenerated(),
                    false);
            queued.setId(c.documentId());
            queued.setDocumentNumber(failed.getDocumentNumber());
            queued.setGenerationAttempts(4);
            return BulkTestSupport.retry(RetryResult.Status.REQUEUED, queued, failed.isBulkGenerated() && !failed.isSynced(),
                    null);
        });
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // ---- a FAILED document is retried, with no template or numbering check ----

    @Test
    void aFailedDocumentIsRetriedEvenWhenItsNumberingWasDeactivatedAfterCreation() {
        readinessById.put(invoice.getId(),
                new Readiness(false, DocumentTypeReadiness.REASON_NUMBERING_INACTIVE, List.of("EXCEL")));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        verify(executor).decideRetry(any());
    }

    @Test
    void aFailedDocumentIsRetriedEvenWhenItsTemplateWasUnpublishedAfterCreation() {
        readinessById.put(invoice.getId(), new Readiness(false, DocumentTypeReadiness.REASON_NO_TEMPLATE, List.of()));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        verify(executor, never()).decideCreate(any());
    }

    @Test
    void aRetryNeverGoesThroughTheCreatePath() {
        run(item(invoice.getId()));

        verify(executor, never()).decideCreate(any());
        verifyNoInteractions(selectionRules);
    }

    @Test
    void theRetryCommandCarriesTheDocumentTheRequesterTheOptionsThatApplyAndTheBatchsShipmentTables() {
        UUID signature = UUID.randomUUID();
        when(signatures.resolveForStamping(signature, USER)).thenReturn(mock(Signature.class));

        run(new ShipmentBulkItemRequest(invoice.getId(), null, true, signature, null, null));

        RetryCommand command = retryCommand();
        assertThat(command.shipmentId()).isEqualTo(shipmentId);
        assertThat(command.documentId()).isEqualTo(failed.getId());
        assertThat(command.userId()).isEqualTo(USER);
        assertThat(command.wantsPdf()).isTrue();
        assertThat(command.signatureId()).isEqualTo(signature);
        assertThat(command.shipmentTables()).isSameAs(shipmentTables);
        verify(dataResolver, times(1)).resolveShipmentTables(shipmentId);
    }

    @Test
    void theMostRecentFailedDocumentIsTheOneRetried() {
        GeneratedDocument older = document(invoice, DocumentStatus.FAILED, 9, true, false);
        GeneratedDocument newest = document(invoice, DocumentStatus.FAILED, 1, true, false);
        existing(invoice, older, failed, newest);

        run(item(invoice.getId()));

        assertThat(retryCommand().documentId()).isEqualTo(newest.getId());
    }

    @Test
    void cancelledAndInactiveFailedDocumentsAreNotRetried() {
        GeneratedDocument cancelled = document(invoice, DocumentStatus.CANCELLED, 1, true, false);
        GeneratedDocument inactive = document(invoice, DocumentStatus.FAILED, 2, true, false);
        inactive.setActive(false);
        existing(invoice, cancelled, inactive, failed);

        run(item(invoice.getId()));

        assertThat(retryCommand().documentId()).isEqualTo(failed.getId());
    }

    // ---- result mapping: refreshed versus plain ----

    @Test
    void aRefreshedRetryIsRequeuedWithTheDocumentFactsAndTheBulkOrigin() {
        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.refreshed()).isTrue();
        assertThat(result.documentId()).isEqualTo(failed.getId());
        assertThat(result.documentNumber()).isEqualTo(failed.getDocumentNumber());
        assertThat(result.documentStatus()).isEqualTo("PROCESSING");
        assertThat(result.attempt()).isEqualTo(4);
        assertThat(result.origin()).isEqualTo(BulkOrigin.BULK);
        assertThat(result.documentTypeCode()).isEqualTo("INV");
        assertThat(result.reason()).isNull();
    }

    @Test
    void aSyncedOrHandMadeFailedDocumentIsRequeuedWithoutARefresh() {
        failed.setSynced(true);
        failed.setBulkGenerated(false);

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(result.refreshed()).isFalse();
        assertThat(result.origin()).isEqualTo(BulkOrigin.OTHER);
    }

    // ---- ignored options ----

    @Test
    void selectionsFormatAndRuntimeValuesOfARetryItemAreIgnoredAndReported() {
        ShipmentBulkItemResult result = run(new ShipmentBulkItemRequest(invoice.getId(), "WORD", false, null,
                Map.of("k", "v"), List.of(new SelectionRequest("customers", List.of(UUID.randomUUID()),
                        List.of("name")))));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(result.ignoredOptions()).containsExactly("selections", "format", "runtimeValues");
        verifyNoInteractions(selectionRules);
    }

    @Test
    void onlyTheOptionsActuallySuppliedAreReportedAsIgnored() {
        ShipmentBulkItemResult result = run(new ShipmentBulkItemRequest(invoice.getId(), "EXCEL", false, null, null,
                null));

        assertThat(result.ignoredOptions()).containsExactly("format");
    }

    @Test
    void aRetryItemWithNoIgnoredOptionsReportsNone() {
        assertThat(run(item(invoice.getId())).ignoredOptions()).isEmpty();
    }

    @Test
    void anEmptyRuntimeValuesMapOrSelectionsListCountsAsNotSupplied() {
        ShipmentBulkItemResult result = run(new ShipmentBulkItemRequest(invoice.getId(), null, false, null, Map.of(),
                List.of()));

        assertThat(result.ignoredOptions()).isEmpty();
    }

    @Test
    void anInvalidIgnoredFormatDoesNotRejectTheRetry() {
        ShipmentBulkItemResult result = run(new ShipmentBulkItemRequest(invoice.getId(), "NOT-A-FORMAT", false, null,
                null, null));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
    }

    // ---- rejections that need no transaction (and no number) ----

    @Test
    void aDeactivatedTypeRejectsTheRetryWithTypeInactive() {
        invoice.setActive(false);

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.reason()).isEqualTo("TYPE_INACTIVE");
        verify(executor, never()).decideRetry(any());
    }

    @Test
    void aSignatureTheRequesterDoesNotOwnRejectsTheRetryBeforeTheExecutor() {
        UUID foreign = UUID.randomUUID();
        when(signatures.resolveForStamping(foreign, USER)).thenReturn(null);

        ShipmentBulkItemResult result = run(new ShipmentBulkItemRequest(invoice.getId(), null, false, foreign, null,
                null));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertClientSafe(result.reason(), foreign.toString());
        verify(executor, never()).decideRetry(any());
    }

    @Test
    void dataTheRequesterCannotReadRejectsTheRetryBeforeTheExecutorAndLeaksNothing() {
        doThrow(new AccessDeniedException("Missing authority CUSTOMER_READ for table customers")).when(dataAccess)
                .requireDocumentDataReadable(failed.getId());

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.retryable()).isFalse();
        assertClientSafe(result.reason(), "CUSTOMER_READ");
        verify(executor, never()).decideRetry(any());
    }

    @Test
    void theReadableCheckRunsForTheFailedDocumentBeforeTheExecutor() {
        run(item(invoice.getId()));

        InOrder order = inOrder(dataAccess, executor);
        order.verify(dataAccess).requireDocumentDataReadable(failed.getId());
        order.verify(executor).decideRetry(any());
    }

    @Test
    void aRejectedRetryCarriesTheDocumentIdentityButQueuesNothing() {
        invoice.setActive(false);

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.refreshed()).isFalse();
        verify(executor, never()).decideCreate(any());
    }

    // ---- the executor's typed answers ----

    @Test
    void anExecutorRejectionBecauseSelectedRowsAreMissingIsRejectedAndNotRefreshed() {
        when(executor.decideRetry(any())).thenReturn(
                BulkTestSupport.retry(RetryResult.Status.REJECTED, failed, false, "SELECTION_ROWS_MISSING"));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.refreshed()).isFalse();
        assertThat(result.documentId()).isEqualTo(failed.getId());
        assertThat(result.documentStatus()).isEqualTo("FAILED");
        assertClientSafe(result.reason(), "customers");
        assertThat(result.reason()).isEqualTo("SELECTION_ROWS_MISSING");
    }

    @Test
    void aDocumentThatIsNoLongerRetryableIsRejectedWithItsFixedCode() {
        when(executor.decideRetry(any())).thenReturn(BulkTestSupport.retry(RetryResult.Status.REJECTED, failed, false,
                "DOCUMENT_NO_LONGER_RETRYABLE"));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
    }

    @Test
    void aDocumentProcessingByTheTimeTheLockWasTakenIsInProgress() {
        GeneratedDocument processing = document(invoice, DocumentStatus.PROCESSING, 3, true, false);
        when(executor.decideRetry(any()))
                .thenReturn(BulkTestSupport.retry(RetryResult.Status.IN_PROGRESS, processing, false, null));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.retryable()).isFalse();
        assertThat(result.documentId()).isEqualTo(processing.getId());
        assertThat(result.documentStatus()).isEqualTo("PROCESSING");
    }

    @Test
    void aDocumentThatBecameNonFailedByTheTimeTheLockWasTakenIsAlreadyExists() {
        GeneratedDocument completed = document(invoice, DocumentStatus.COMPLETED, 3, true, false);
        when(executor.decideRetry(any()))
                .thenReturn(BulkTestSupport.retry(RetryResult.Status.ALREADY_EXISTS, completed, false, null));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.ALREADY_EXISTS);
        assertThat(result.documentId()).isEqualTo(completed.getId());
        assertThat(result.documentStatus()).isEqualTo("COMPLETED");
    }

    @Test
    void anOptimisticLockLossIsInProgressAndReportsTheDocumentThatWasBeingRetried() {
        when(documents.findById(failed.getId())).thenReturn(Optional.of(reread(DocumentStatus.PROCESSING, 4)));
        when(executor.decideRetry(any())).thenReturn(BulkTestSupport.retry(RetryResult.Status.LOST_RACE, null, false,
                null));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.retryable()).isFalse();
        assertThat(result.refreshed()).isFalse();
        assertThat(result.documentId()).isEqualTo(failed.getId());
    }

    @Test
    void anOptimisticFailureThatEscapesTheExecutorIsAlsoInProgressNotAnError() {
        when(documents.findById(failed.getId())).thenReturn(Optional.of(reread(DocumentStatus.PROCESSING, 4)));
        when(executor.decideRetry(any())).thenThrow(new OptimisticLockingFailureException("stale row"));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentId()).isEqualTo(failed.getId());
    }

    // ---- a lost optimistic race: the document is re-read after the confirmed rollback (S07-D10) ----

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aLostRaceReportsTheFreshStatusAndAttemptOfTheDocumentNotTheStaleOne(boolean viaBodyFailure) {
        when(documents.findById(failed.getId())).thenReturn(Optional.of(reread(DocumentStatus.PROCESSING, 4)));
        loseRace(viaBodyFailure);

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentId()).isEqualTo(failed.getId());
        assertThat(result.documentStatus()).isEqualTo("PROCESSING");
        assertThat(result.attempt()).isEqualTo(4);
        assertThat(result.retryable()).isFalse();
        assertThat(result.refreshed()).isFalse();
        assertThat(result.reason()).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aLostRaceWhoseDocumentCompletedOrFailedAgainIsInProgressWithThatStatus(boolean viaBodyFailure) {
        loseRace(viaBodyFailure);

        when(documents.findById(failed.getId())).thenReturn(Optional.of(reread(DocumentStatus.COMPLETED, 4)));
        ShipmentBulkItemResult completed = run(item(invoice.getId()));
        when(documents.findById(failed.getId())).thenReturn(Optional.of(reread(DocumentStatus.FAILED, 5)));
        ShipmentBulkItemResult failedAgain = run(item(invoice.getId()));

        assertThat(completed.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(completed.documentStatus()).isEqualTo("COMPLETED");
        assertThat(failedAgain.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(failedAgain.documentStatus()).isEqualTo("FAILED");
    }

    // decision Q-LR: still FAILED with the pre-lock attempt count means nobody requeued it
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aLostRaceWhoseDocumentIsStillFailedIsRetryable(boolean viaBodyFailure) {
        loseRace(viaBodyFailure);
        when(documents.findById(failed.getId())).thenReturn(Optional.of(reread(DocumentStatus.FAILED, 3)));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.retryable()).isTrue();
        assertThat(result.reason()).isEqualTo("TRANSIENT_DATABASE_CONFLICT");
        assertThat(result.documentId()).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aLostRaceWhoseDocumentIsGoneOrBelongsToAnotherShipmentIsRejectedWithoutDocumentFields(
            boolean viaBodyFailure) {
        loseRace(viaBodyFailure);
        GeneratedDocument foreign = reread(DocumentStatus.PROCESSING, 4);
        Shipment other = new Shipment();
        other.setId(UUID.randomUUID());
        foreign.setShipment(other);

        when(documents.findById(failed.getId())).thenReturn(Optional.empty());
        ShipmentBulkItemResult missing = run(item(invoice.getId()));
        when(documents.findById(failed.getId())).thenReturn(Optional.of(foreign));
        ShipmentBulkItemResult unlinked = run(item(invoice.getId()));

        for (ShipmentBulkItemResult result : List.of(missing, unlinked)) {
            assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
            assertThat(result.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
            assertThat(result.documentId()).isNull();
            assertThat(result.documentNumber()).isNull();
            assertThat(result.documentStatus()).isNull();
            assertThat(result.attempt()).isNull();
            assertThat(result.retryable()).isFalse();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aLostRaceWhoseDocumentIsInactiveOrCancelledIsRejectedWithItsCurrentFields(boolean viaBodyFailure) {
        loseRace(viaBodyFailure);
        GeneratedDocument inactive = reread(DocumentStatus.PROCESSING, 4);
        inactive.setActive(false);
        GeneratedDocument cancelled = reread(DocumentStatus.CANCELLED, 4);

        when(documents.findById(failed.getId())).thenReturn(Optional.of(inactive));
        ShipmentBulkItemResult inactiveResult = run(item(invoice.getId()));
        when(documents.findById(failed.getId())).thenReturn(Optional.of(cancelled));
        ShipmentBulkItemResult cancelledResult = run(item(invoice.getId()));

        assertThat(inactiveResult.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(inactiveResult.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        assertThat(inactiveResult.documentId()).isEqualTo(failed.getId());
        assertThat(inactiveResult.documentStatus()).isEqualTo("PROCESSING");
        assertThat(inactiveResult.retryable()).isFalse();
        assertThat(cancelledResult.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(cancelledResult.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        assertThat(cancelledResult.documentId()).isEqualTo(failed.getId());
        assertThat(cancelledResult.documentStatus()).isEqualTo("CANCELLED");
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aLostRaceWhoseReReadFailsIsInProgressWithTheDocumentIdOnly(boolean viaBodyFailure) {
        loseRace(viaBodyFailure);
        when(documents.findById(failed.getId())).thenThrow(new IllegalStateException("secret SQL"));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentId()).isEqualTo(failed.getId());
        assertThat(result.documentNumber()).isNull();
        assertThat(result.documentStatus()).isNull();
        assertThat(result.attempt()).isNull();
        assertThat(result.createdAt()).isNull();
        assertThat(result.createdBy()).isNull();
        assertThat(result.origin()).isNull();
        assertThat(result.retryable()).isFalse();
        assertThat(result.refreshed()).isFalse();
        assertThat(result.reason()).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aLostRaceWhoseLinkageCheckFailsIsInProgressWithTheDocumentIdOnly(boolean viaBodyFailure) {
        loseRace(viaBodyFailure);
        GeneratedDocument current = reread(DocumentStatus.PROCESSING, 4);
        Shipment unloadable = mock(Shipment.class);
        when(unloadable.getId()).thenThrow(new org.hibernate.LazyInitializationException("no session"));
        current.setShipment(unloadable);
        when(documents.findById(failed.getId())).thenReturn(Optional.of(current));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentId()).isEqualTo(failed.getId());
        assertThat(result.documentNumber()).isNull();
        assertThat(result.documentStatus()).isNull();
        assertThat(result.attempt()).isNull();
        assertThat(result.origin()).isNull();
        assertThat(result.retryable()).isFalse();
        assertThat(result.refreshed()).isFalse();
        assertThat(result.reason()).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aLostRaceWhoseRollbackIsUncertainIsNotReReadByIdAndStaysUncertain(boolean viaBodyFailure) {
        loseRace(viaBodyFailure);
        tx.rollbackFailure = new org.springframework.transaction.TransactionSystemException("rollback failed");

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.reason()).isEqualTo("COMMIT_OUTCOME_UNCERTAIN");
        assertThat(result.retryable()).isTrue();
        verify(documents, never()).findById(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aLostRaceWritesOnlyTheRequestLevelAuditEntry(boolean viaBodyFailure) {
        when(documents.findById(failed.getId())).thenReturn(Optional.of(reread(DocumentStatus.PROCESSING, 4)));
        loseRace(viaBodyFailure);

        run(item(invoice.getId()));

        verify(auditLog, times(1)).logAction(eq("Shipment"), eq(shipmentId.toString()),
                eq("BULK_DOCUMENT_GENERATION"), org.mockito.ArgumentMatchers.isNull(), any());
        verifyNoMoreInteractions(auditLog);
    }

    @Test
    @SuppressWarnings("deprecation") // covers the deprecated Spring lock exception types on purpose
    void aDeadlockDuringARetryIsFailedToQueueAndRetryableWithNoExceptionText() {
        when(executor.decideRetry(any())).thenThrow(new DeadlockLoserDataAccessException("deadlock on x", null));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.retryable()).isTrue();
        assertClientSafe(result.reason(), "deadlock on x");
        assertThat(result.reason()).isEqualTo("TRANSIENT_DATABASE_CONFLICT");
    }

    @Test
    void anyOtherUnexpectedErrorDuringARetryIsFailedToQueueAndNotRetryable() {
        when(executor.decideRetry(any())).thenThrow(new IllegalStateException("secret SQL"));

        ShipmentBulkItemResult result = run(item(invoice.getId()));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.retryable()).isFalse();
        assertClientSafe(result.reason(), "secret SQL");
    }

    // ---- retry and create items in one request stay independent ----

    @Test
    void aRetryAndACreateInOneRequestAreProcessedIndependentlyInRequestOrder() {
        when(executor.decideCreate(any())).thenAnswer(call -> {
            ShipmentBulkItemExecutor.CreateCommand c = call.getArgument(0);
            return BulkTestSupport.created(
                    document(packing, DocumentStatus.PROCESSING, 0, true, false), true);
        });

        List<ShipmentBulkItemResult> results = service.generate(shipmentId, new ShipmentBulkGenerationRequest(
                List.of(item(invoice.getId()), item(packing.getId())))).items();

        assertThat(results).extracting(ShipmentBulkItemResult::outcome)
                .containsExactly(BulkItemOutcome.REQUEUED, BulkItemOutcome.QUEUED);
        verify(dataResolver, times(1)).resolveShipmentTables(shipmentId);
    }

    // ---- a FAILED document that only the locked re-check of the create item saw ----

    @Test
    void aFailedDocumentReturnedByTheCreateItemsLockedRecheckIsRetriedExactlyOnce() {
        existing(invoice); // the pre-read saw nothing, so the item takes the create path
        // WORD is published, so the create-path checks accept the item before the executor is reached
        readinessById.put(invoice.getId(), new Readiness(true, null, List.of("EXCEL", "WORD")));
        org.mockito.Mockito.doReturn(BulkTestSupport.created(failed, false)).when(executor)
                .decideCreate(any());

        ShipmentBulkItemResult result = run(new ShipmentBulkItemRequest(invoice.getId(), "WORD", false, null,
                Map.of("k", "v"), null));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(result.documentId()).isEqualTo(failed.getId());
        assertThat(result.refreshed()).isTrue();
        // the retry ignores what a create would have used, and says so
        assertThat(result.ignoredOptions()).containsExactly("format", "runtimeValues");
        verify(executor, times(1)).decideCreate(any());
        assertThat(retryCommand().documentId()).isEqualTo(failed.getId());
        InOrder order = inOrder(executor);
        order.verify(executor).decideCreate(any());
        order.verify(executor).decideRetry(any());
    }

    @Test
    void theRetryOfARecheckedFailedDocumentStillRunsTheRetryPreChecks() {
        existing(invoice);
        org.mockito.Mockito.doReturn(BulkTestSupport.created(failed, false)).when(executor)
                .decideCreate(any());
        UUID foreign = UUID.randomUUID();
        when(signatures.resolveForStamping(foreign, USER)).thenReturn(null);

        ShipmentBulkItemResult result = run(new ShipmentBulkItemRequest(invoice.getId(), null, false, foreign, null,
                null));

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        verify(executor, never()).decideRetry(any());
    }

    // ---- helpers ----

    private ShipmentBulkItemResult run(ShipmentBulkItemRequest item) {
        return service.generate(shipmentId, new ShipmentBulkGenerationRequest(List.of(item))).items().get(0);
    }

    private RetryCommand retryCommand() {
        ArgumentCaptor<RetryCommand> command = ArgumentCaptor.forClass(RetryCommand.class);
        verify(executor).decideRetry(command.capture());
        return command.getValue();
    }

    /** The executor loses the optimistic race: as a typed LOST_RACE decision, or as an escaping body failure. */
    private void loseRace(boolean viaBodyFailure) {
        if (viaBodyFailure) {
            when(executor.decideRetry(any())).thenThrow(new OptimisticLockingFailureException("stale row"));
        } else {
            when(executor.decideRetry(any())).thenReturn(
                    BulkTestSupport.retry(RetryResult.Status.LOST_RACE, null, false, null));
        }
    }

    /** What the re-read after a lost race finds: the same document id, linked to this shipment. */
    private GeneratedDocument reread(DocumentStatus status, int attempts) {
        GeneratedDocument d = document(invoice, status, 0, true, false);
        d.setId(failed.getId());
        d.setGenerationAttempts(attempts);
        Shipment linked = new Shipment();
        linked.setId(shipmentId);
        d.setShipment(linked);
        return d;
    }

    private void existing(DocumentType type, GeneratedDocument... found) {
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), eq(type.getId()),
                eq(DocumentStatus.CANCELLED))).thenReturn(List.of(found));
    }

    /** {@code ageDays}: a smaller number is more recent. */
    private GeneratedDocument document(DocumentType type, DocumentStatus status, int ageDays, boolean bulk,
            boolean synced) {
        GeneratedDocument d = new GeneratedDocument();
        d.setId(UUID.randomUUID());
        d.setDocumentType(type);
        d.setDocumentNumber("N-" + UUID.randomUUID());
        d.setStatus(status);
        d.setBulkGenerated(bulk);
        d.setSynced(synced);
        d.setGenerationAttempts(3);
        d.setCreatedAt(Instant.parse("2026-06-30T00:00:00Z").minusSeconds(ageDays * 86_400L));
        d.setCreatedBy(USER);
        return d;
    }

    private static void assertClientSafe(String reason, String forbidden) {
        assertThat(reason).isNotBlank().doesNotContain(forbidden).matches("[A-Z_]+");
    }

    private static DocumentType type(String code) {
        DocumentType t = new DocumentType();
        t.setId(UUID.randomUUID());
        t.setCode(code);
        t.setName(code + " name");
        return t;
    }

    private static ShipmentBulkItemRequest item(UUID typeId) {
        return new ShipmentBulkItemRequest(typeId, null, null, null, null, null);
    }
}
