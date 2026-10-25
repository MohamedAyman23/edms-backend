package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.InjectMocks;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessageEvent;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.CreateCommand;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.RetryCommand;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.RetryResult;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;

/**
 * Spec 011 T029 (Red), executor side: the atomic retry of one FAILED document ({@code ShipmentBulkItemExecutor
 * .retryDocument}, plan "Item algorithm" step 4). No transaction of its own (it runs in the runner's): lock the shipment row only,
 * re-read the document and its status, validate and compose the refreshed snapshot when the document is an unsynced
 * bulk one, replace the snapshot, requeue, write the outbox row. The typed {@link RetryResult} reports races and
 * status changes; only unexpected errors propagate (so the transaction rolls back and the orchestrator reports
 * {@code FAILED_TO_QUEUE}).
 * <p>
 * Not provable here, left to the PostgreSQL concurrency tests (T036/T040): that a {@code REJECTED} or
 * {@code LOST_RACE} result after a write really rolls the earlier write back. These tests pin the order of the
 * checks and writes so that, in the cases that can be decided before any write, nothing is written at all.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShipmentBulkItemExecutorTest {

    @Mock
    private com.almanara.edms.document.type.DocumentTypeRepository documentTypes;
    @Mock
    private ShipmentRepository shipments;
    @Mock
    private GeneratedDocumentRepository documents;
    @Mock
    private DocumentSelectionRepository selectionRepository;
    @Mock
    private DataFetcherService dataFetcherService;
    @Mock
    private DocumentDataResolver dataResolver;
    @Mock
    private GeneratedDocumentService documentService;
    @Mock
    private OutboxMessagePublisher outbox;
    @Mock
    private ApplicationEventPublisher events;
    @InjectMocks
    private ShipmentBulkItemExecutor executor;

    private static final String USER = "requester";

    private final UUID shipmentId = UUID.randomUUID();
    private final UUID documentId = UUID.randomUUID();
    private final List<TableData> shipmentTables = List.of(new TableData("shipments", List.of(Map.of("id", "s"))));
    private final List<TableData> composed = List.of(new TableData("customers", List.of(Map.of("name", "n"))),
            new TableData("shipments", List.of(Map.of("id", "s"))));
    private GeneratedDocument document;
    private GeneratedDocument requeued;
    private DocumentSelection selection;
    private final UUID rowId = UUID.randomUUID();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void aFailedUnsyncedBulkDocumentWithOneSelection() {
        document = failedBulkDocument();
        requeued = failedBulkDocument();
        requeued.setStatus(DocumentStatus.PROCESSING);
        requeued.setGenerationAttempts(4);
        selection = new DocumentSelection();
        selection.setTableName("customers");
        selection.setRowIds(List.of(rowId));
        selection.setFieldNames(List.of("name"));

        when(shipments.findByIdForUpdate(shipmentId)).thenReturn(Optional.of(new Shipment()));
        when(documents.findById(documentId)).thenReturn(Optional.of(document));
        when(selectionRepository.findByGeneratedDocumentIdAndActiveTrue(documentId)).thenReturn(List.of(selection));
        when(dataFetcherService.resolveEntityClass("customers")).thenReturn((Class) Object.class);
        when(dataFetcherService.countMissingRows(Object.class, List.of(rowId))).thenReturn(0);
        when(dataResolver.composeWithShipmentTables(List.of(selection), shipmentTables)).thenReturn(composed);
        when(documentService.requeueForGeneration(documentId, USER)).thenReturn(requeued);
    }

    // ---- transaction boundary ----

    @Test
    void theExecutorIsASpringBeanWithoutATransactionOfItsOwn() throws Exception {
        Method retry = ShipmentBulkItemExecutor.class.getMethod("decideCreate", CreateCommand.class);
        Method decide = ShipmentBulkItemExecutor.class.getMethod("decideRetry", RetryCommand.class);

        assertThat(AnnotatedElementUtils.findMergedAnnotation(retry, Transactional.class)).isNull();
        assertThat(AnnotatedElementUtils.findMergedAnnotation(decide, Transactional.class)).isNull();
        assertThat(AnnotatedElementUtils.findMergedAnnotation(ShipmentBulkItemExecutor.class, Transactional.class))
                .isNull();
        assertThat(AnnotatedElementUtils.hasAnnotation(ShipmentBulkItemExecutor.class, Component.class)).isTrue();
    }

    // ---- decideRetry: revalidation and decisions ----

    // ---- R1: under the shipment lock the document must still belong to an active shipment ----

    @Test
    void aDocumentLinkedToAnotherShipmentIsNotRetriedAndItsFactsAreNotReported() {
        Shipment other = new Shipment();
        other.setId(UUID.randomUUID());
        document.setShipment(other);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.REJECTED);
        assertThat(result.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        assertThat(result.document()).isNull();
        org.mockito.Mockito.verifyNoInteractions(documentService, outbox, events);
    }

    @Test
    void aDocumentThatIsNoLongerLinkedToAnyShipmentIsNotRetried() {
        document.setShipment(null);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.REJECTED);
        assertThat(result.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        assertThat(result.document()).isNull();
        org.mockito.Mockito.verifyNoInteractions(documentService, outbox, events);
    }

    @Test
    void aShipmentDeactivatedBeforeTheLockIsNotRetried() {
        Shipment inactive = new Shipment();
        inactive.setActive(false);
        when(shipments.findByIdForUpdate(shipmentId)).thenReturn(Optional.of(inactive));

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.REJECTED);
        assertThat(result.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        org.mockito.Mockito.verifyNoInteractions(documentService, outbox, events);
    }

    @Test
    void aRetryRejectedBeforeAnyWriteIsStillRolledBack() {
        // FX-03: also covers a rollback-only mark left by a collaborator's transactional proxy
        document.setShipment(null);

        ItemDecision decision = executor.decideRetry(command(false, null));

        assertThat(decision.outcome()).isEqualTo(ItemDecision.Outcome.REJECTED);
        assertThat(decision.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        assertThat(decision.effectsWritten()).isTrue();
        assertThat(decision.mustRollBack()).isTrue();
        org.mockito.Mockito.verifyNoInteractions(documentService, outbox, events);
    }

    @Test
    void decideRetryRevalidatesOnlyTheTypeBeforeTheShipmentLock() {
        com.almanara.edms.document.type.entity.DocumentType type = new com.almanara.edms.document.type.entity.DocumentType();
        type.setActive(false);
        UUID typeId = UUID.randomUUID();
        when(documentTypes.findById(typeId)).thenReturn(Optional.of(type));

        ItemDecision inactive = executor.decideRetry(commandWithType(typeId));
        assertThat(inactive.outcome()).isEqualTo(ItemDecision.Outcome.REJECTED);
        assertThat(inactive.reason()).isEqualTo("TYPE_INACTIVE");
        assertThat(inactive.effectsWritten()).isFalse();

        when(documentTypes.findById(typeId)).thenReturn(Optional.empty());
        assertThat(executor.decideRetry(commandWithType(typeId)).reason()).isEqualTo("TYPE_NOT_FOUND");
        org.mockito.Mockito.verifyNoInteractions(shipments);

        type.setActive(true);
        when(documentTypes.findById(typeId)).thenReturn(Optional.of(type));
        ItemDecision requeuedDecision = executor.decideRetry(commandWithType(typeId));
        assertThat(requeuedDecision.outcome()).isEqualTo(ItemDecision.Outcome.REQUEUED);
        assertThat(requeuedDecision.refreshed()).isTrue();
        assertThat(requeuedDecision.effectsWritten()).isTrue();
        assertThat(requeuedDecision.mustRollBack()).isFalse();
    }

    @Test
    void decideRetryMapsAStatusChangeWithoutEffectsAndALostRaceWithAnObligationToRollBack() {
        document.setStatus(DocumentStatus.PROCESSING);
        ItemDecision inProgress = executor.decideRetry(command(false, null));
        assertThat(inProgress.outcome()).isEqualTo(ItemDecision.Outcome.IN_PROGRESS);
        assertThat(inProgress.mustRollBack()).isFalse();

        document.setStatus(DocumentStatus.FAILED);
        when(documentService.requeueForGeneration(documentId, USER)).thenThrow(
                new org.springframework.dao.OptimisticLockingFailureException("race"));
        ItemDecision lost = executor.decideRetry(command(false, null));
        assertThat(lost.outcome()).isEqualTo(ItemDecision.Outcome.LOST_RACE);
        assertThat(lost.mustRollBack()).isTrue();
    }

    // ---- the refreshing retry ----

    @Test
    void anUnsyncedBulkFailedDocumentIsRefreshedRequeuedAndQueuedInThatOrder() {
        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.REQUEUED);
        assertThat(result.refreshed()).isTrue();
        assertThat(result.document()).isSameAs(requeued);
        InOrder order = inOrder(shipments, documents, selectionRepository, dataFetcherService, dataResolver,
                documentService, outbox, events);
        order.verify(shipments).findByIdForUpdate(shipmentId);
        order.verify(documents).findById(documentId);
        order.verify(selectionRepository).findByGeneratedDocumentIdAndActiveTrue(documentId);
        order.verify(dataFetcherService).countMissingRows(Object.class, List.of(rowId));
        order.verify(dataResolver).composeWithShipmentTables(List.of(selection), shipmentTables);
        order.verify(documentService).replaceBulkSnapshot(documentId, composed);
        order.verify(documentService).requeueForGeneration(documentId, USER);
        order.verify(outbox).saveOutboxMessage(eq(documentId), eq("DOCUMENT_GENERATION"),
                any(DocumentGenerationMessage.class));
        order.verify(events).publishEvent(any(DocumentGenerationMessageEvent.class));
    }

    @Test
    void theShipmentRowIsLockedAloneBeforeTheDocumentIsReadAgain() {
        retryDocument(command(false, null));

        InOrder order = inOrder(shipments, documents);
        order.verify(shipments).findByIdForUpdate(shipmentId);
        order.verify(documents).findById(documentId);
        verify(shipments, never()).findById(any());
    }

    @Test
    void theSnapshotIsRecomposedFromTheDocumentsCurrentSelectionsAndTheBatchsShipmentTablesNotReResolved() {
        retryDocument(command(false, null));

        verify(dataResolver).composeWithShipmentTables(List.of(selection), shipmentTables);
        verify(dataResolver, never()).resolveShipmentTables(any());
        verify(dataResolver, never()).resolve(any());
    }

    @Test
    void anUnsyncedBulkDocumentWithNoSelectionsIsStillRefreshedFromTheShipmentTables() {
        when(selectionRepository.findByGeneratedDocumentIdAndActiveTrue(documentId)).thenReturn(List.of());
        when(dataResolver.composeWithShipmentTables(List.of(), shipmentTables)).thenReturn(shipmentTables);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.refreshed()).isTrue();
        verify(documentService).replaceBulkSnapshot(documentId, shipmentTables);
        verify(dataFetcherService, never()).countMissingRows(any(), anyList());
    }

    @Test
    void numberTemplateVersionAndRuntimeValuesAreNeverTouchedByTheRetry() {
        retryDocument(command(false, null));

        verify(documentService).replaceBulkSnapshot(documentId, composed);
        verify(documentService).requeueForGeneration(documentId, USER);
        verifyNoMoreInteractions(documentService);
        assertThat(document.getDocumentNumber()).isEqualTo("INV-2026-0001");
        assertThat(document.getRuntimeValues()).containsEntry("k", "v");
    }

    @Test
    void theQueuedMessageCarriesTheFormatTheOptionsAndTheNewAttempt() {
        UUID signature = UUID.randomUUID();
        retryDocument(new RetryCommand(shipmentId, documentId, USER, true, signature, shipmentTables));

        ArgumentCaptor<DocumentGenerationMessage> message = ArgumentCaptor.forClass(DocumentGenerationMessage.class);
        verify(outbox).saveOutboxMessage(eq(documentId), eq("DOCUMENT_GENERATION"), message.capture());
        assertThat(message.getValue().documentId()).isEqualTo(documentId);
        assertThat(message.getValue().format()).isEqualTo("EXCEL");
        assertThat(message.getValue().userId()).isEqualTo(USER);
        assertThat(message.getValue().wantsPdf()).isTrue();
        assertThat(message.getValue().signatureId()).isEqualTo(signature);
        assertThat(message.getValue().attempt()).isEqualTo(4);
        assertThat(message.getValue().messageId()).isNotNull();
        ArgumentCaptor<DocumentGenerationMessageEvent> event = ArgumentCaptor
                .forClass(DocumentGenerationMessageEvent.class);
        verify(events).publishEvent(event.capture());
        assertThat(event.getValue().message()).isEqualTo(message.getValue());
    }

    @Test
    void aWordTemplateIsQueuedAsWord() {
        requeued.getTemplateVersion().setSourceType(TemplateVersion.SourceType.UPLOADED_WORD);

        retryDocument(command(false, null));

        ArgumentCaptor<DocumentGenerationMessage> message = ArgumentCaptor.forClass(DocumentGenerationMessage.class);
        verify(outbox).saveOutboxMessage(eq(documentId), eq("DOCUMENT_GENERATION"), message.capture());
        assertThat(message.getValue().format()).isEqualTo("WORD");
    }

    // ---- the plain retry (no refresh) ----

    @Test
    void aSyncedFailedDocumentIsRequeuedWithoutAnySnapshotWork() {
        document.setSynced(true);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.REQUEUED);
        assertThat(result.refreshed()).isFalse();
        verifyNoInteractions(selectionRepository, dataResolver, dataFetcherService);
        verify(documentService, never()).replaceBulkSnapshot(any(), any());
        InOrder order = inOrder(documentService, outbox);
        order.verify(documentService).requeueForGeneration(documentId, USER);
        order.verify(outbox).saveOutboxMessage(eq(documentId), eq("DOCUMENT_GENERATION"), any());
    }

    @Test
    void aFailedDocumentThatIsNotBulkGeneratedIsRequeuedWithoutRefreshEvenIfUnsynced() {
        document.setSynced(false);
        document.setBulkGenerated(false);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.REQUEUED);
        assertThat(result.refreshed()).isFalse();
        verify(documentService, never()).replaceBulkSnapshot(any(), any());
        verifyNoInteractions(selectionRepository, dataResolver, dataFetcherService);
    }

    // ---- missing selected rows: reject before any write ----

    @Test
    void missingSelectedRowsRejectTheRetryAndNothingIsWrittenQueuedOrPublished() {
        when(dataFetcherService.countMissingRows(Object.class, List.of(rowId))).thenReturn(2);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.REJECTED);
        assertThat(result.refreshed()).isFalse();
        assertThat(result.document()).isSameAs(document);
        assertThat(result.reason()).isNotBlank().matches("[A-Z_]+").doesNotContain("customers");
        assertThat(result.reason()).isEqualTo("SELECTION_ROWS_MISSING");
        verify(documentService, never()).replaceBulkSnapshot(any(), any());
        verify(documentService, never()).requeueForGeneration(any(), any());
        verifyNoInteractions(outbox, events);
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.FAILED);
    }

    @Test
    void aSelectionOverTheRowLimitIsRejectedAsInvalid() {
        doThrow(new com.almanara.edms.common.exception.BadRequestException("Too many rows")).when(dataFetcherService)
                .requireWithinRowLimit(1, "customers");

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.REJECTED);
        assertThat(result.reason()).isNotBlank().matches("[A-Z_]+").doesNotContain("customers");
        assertThat(result.reason()).isEqualTo("SELECTION_INVALID");
        verify(documentService, never()).requeueForGeneration(any(), any());
        verifyNoInteractions(outbox, events);
    }

    // ---- the status seen under the lock ----

    @Test
    void aProcessingDocumentUnderTheLockIsInProgressAndNothingIsChanged() {
        document.setStatus(DocumentStatus.PROCESSING);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.IN_PROGRESS);
        assertThat(result.document()).isSameAs(document);
        assertNothingChanged();
    }

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = { "DRAFT", "COMPLETED", "PENDING_APPROVAL", "APPROVED",
            "ISSUED", "ARCHIVED", "SENT" })
    void anyOtherActiveNonFailedStatusUnderTheLockIsAlreadyExists(DocumentStatus status) {
        document.setStatus(status);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.ALREADY_EXISTS);
        assertThat(result.document()).isSameAs(document);
        assertNothingChanged();
    }

    @Test
    void aCancelledDocumentUnderTheLockIsNoLongerRetryable() {
        document.setStatus(DocumentStatus.CANCELLED);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.REJECTED);
        assertThat(result.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        assertNothingChanged();
    }

    @Test
    void anInactiveDocumentUnderTheLockIsNoLongerRetryable() {
        document.setActive(false);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.REJECTED);
        assertThat(result.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        assertNothingChanged();
    }

    @Test
    void aProcessingSiblingOfTheTypeUnderTheLockWinsAndNothingIsChanged() {
        com.almanara.edms.document.type.entity.DocumentType type = siblingType();
        GeneratedDocument processing = sibling(type, DocumentStatus.PROCESSING);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.IN_PROGRESS);
        assertThat(result.document()).isSameAs(processing);
        assertNothingChanged();
    }

    @Test
    void aCompletedSiblingOfTheTypeUnderTheLockWinsAndNothingIsChanged() {
        com.almanara.edms.document.type.entity.DocumentType type = siblingType();
        GeneratedDocument completed = sibling(type, DocumentStatus.COMPLETED);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.ALREADY_EXISTS);
        assertThat(result.document()).isSameAs(completed);
        assertNothingChanged();
    }

    @Test
    void aFailedSiblingOfTheTypeDoesNotBlockTheRetry() {
        com.almanara.edms.document.type.entity.DocumentType type = siblingType();
        sibling(type, DocumentStatus.FAILED);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.REQUEUED);
    }

    private com.almanara.edms.document.type.entity.DocumentType siblingType() {
        com.almanara.edms.document.type.entity.DocumentType type = new com.almanara.edms.document.type.entity.DocumentType();
        type.setId(UUID.randomUUID());
        document.setDocumentType(type);
        return type;
    }

    private GeneratedDocument sibling(com.almanara.edms.document.type.entity.DocumentType type, DocumentStatus status) {
        GeneratedDocument other = failedBulkDocument();
        other.setId(UUID.randomUUID());
        other.setStatus(status);
        other.setDocumentType(type);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, type.getId(),
                DocumentStatus.CANCELLED)).thenReturn(List.of(document, other));
        return other;
    }

    @Test
    void aCancelledStatusWinsOverAnInactiveFlagInTheSameCodeAndNothingIsRefreshedForIt() {
        document.setStatus(DocumentStatus.CANCELLED);
        document.setActive(false);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.reason()).isEqualTo("DOCUMENT_NO_LONGER_RETRYABLE");
        verifyNoInteractions(selectionRepository, dataResolver);
    }

    // ---- optimistic-lock loss ----

    @Test
    void anOptimisticLockLossWhenRequeuingIsLostRaceWithoutAnOutboxRowOrPublish() {
        when(documentService.requeueForGeneration(documentId, USER))
                .thenThrow(new ObjectOptimisticLockingFailureException(GeneratedDocument.class, documentId));

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.LOST_RACE);
        assertThat(result.refreshed()).isFalse();
        verifyNoInteractions(outbox, events);
    }

    @Test
    void aConflictCausedByAnOptimisticLockLossIsLostRaceWithoutAnOutboxRowOrPublish() {
        // requeueForGeneration reports the lock loss as a ConflictException that keeps the lock failure as its cause
        when(documentService.requeueForGeneration(documentId, USER)).thenThrow(new ConflictException(
                "Document is already being requeued: " + documentId,
                new ObjectOptimisticLockingFailureException(GeneratedDocument.class, documentId)));

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.LOST_RACE);
        verifyNoInteractions(outbox, events);
    }

    @Test
    void anOrdinaryStateConflictWithoutAnOptimisticCauseIsNotLostRaceAndPropagates() {
        when(documentService.requeueForGeneration(documentId, USER))
                .thenThrow(new ConflictException("Cannot requeue document with status: COMPLETED"));

        assertThatThrownBy(() -> retryDocument(command(false, null))).isInstanceOf(ConflictException.class)
                .hasNoCause();

        verifyNoInteractions(outbox, events);
    }

    @Test
    void anOptimisticLockLossWhenReplacingTheSnapshotIsLostRaceAndNothingIsRequeued() {
        // Defensive: replaceBulkSnapshot only saves (no flush), so the lock check normally fires in the requeue's
        // flush; if it ever surfaces here it must still be a lost race, not an error.
        doThrow(new ObjectOptimisticLockingFailureException(GeneratedDocument.class, documentId))
                .when(documentService).replaceBulkSnapshot(documentId, composed);

        RetryResult result = retryDocument(command(false, null));

        assertThat(result.status()).isEqualTo(RetryResult.Status.LOST_RACE);
        verify(documentService, never()).requeueForGeneration(any(), any());
        verifyNoInteractions(outbox, events);
    }

    @Test
    void anUnexpectedErrorPropagatesSoTheTransactionRollsBack() {
        when(documentService.requeueForGeneration(documentId, USER)).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> retryDocument(command(false, null)))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(outbox, events);
    }

    // ---- helpers ----

    private void assertNothingChanged() {
        verify(documentService, never()).replaceBulkSnapshot(any(), any());
        verify(documentService, never()).requeueForGeneration(any(), any());
        verifyNoInteractions(outbox, events, selectionRepository, dataResolver);
    }

    private RetryCommand command(boolean wantsPdf, UUID signatureId) {
        return new RetryCommand(shipmentId, documentId, USER, wantsPdf, signatureId, shipmentTables);
    }

    private RetryCommand commandWithType(UUID typeId) {
        return new RetryCommand(shipmentId, documentId, USER, false, null, shipmentTables, typeId);
    }

    /** The executor was given a transaction by the runner in production; its decisions are asserted here. */
    private RetryResult retryDocument(RetryCommand command) {
        return BulkTestSupport.retryResult(executor.decideRetry(command));
    }

    private GeneratedDocument failedBulkDocument() {
        GeneratedDocument d = new GeneratedDocument();
        d.setId(documentId);
        Shipment linked = new Shipment();
        linked.setId(shipmentId);
        d.setShipment(linked);
        d.setDocumentNumber("INV-2026-0001");
        d.setStatus(DocumentStatus.FAILED);
        d.setSynced(false);
        d.setBulkGenerated(true);
        d.setGenerationAttempts(3);
        d.setRuntimeValues(new java.util.HashMap<>(Map.of("k", "v")));
        TemplateVersion version = new TemplateVersion();
        version.setId(UUID.randomUUID());
        version.setSourceType(TemplateVersion.SourceType.UPLOADED_EXCEL);
        d.setTemplateVersion(version);
        return d;
    }
}
