package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessageEvent;
import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.CreateCommand;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.NoPublishedTemplateException;
import com.almanara.edms.document.numbering.NumberingInactiveException;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.template.repository.PublishedFormat;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.shipment.repository.ShipmentRepository;

/**
 * Spec 011 T030.5: the create body of {@link ShipmentBulkItemExecutor} — the revalidation reads, the class-based
 * mapping of the two readiness exceptions, the order of its steps, what it asks {@code GeneratedDocumentService.create}
 * for, the duplicate re-check and the decision that reports the existing document. The executor has no transaction and
 * marks none. Mock-based: it pins the order and the arguments of the calls, <em>not</em> that a transaction really
 * rolls back or commits; that is the item protocol's (T030.6) and the PostgreSQL tests'.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShipmentBulkItemExecutorCreateTest {

    @Mock
    private DocumentTypeRepository documentTypes;
    @Mock
    private TemplateVersionRepository templateVersions;
    @Mock
    private NumberingService numbering;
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
    private DocumentSelectionService selectionService;
    @Mock
    private OutboxMessagePublisher outbox;
    @Mock
    private ApplicationEventPublisher events;
    @InjectMocks
    private ShipmentBulkItemExecutor executor;

    private static final String USER = "requester";

    private final UUID shipmentId = UUID.randomUUID();
    private final UUID typeId = UUID.randomUUID();
    private final UUID documentId = UUID.randomUUID();
    private final UUID signatureId = UUID.randomUUID();
    private final List<TableData> shipmentTables = List.of(new TableData("shipments", List.of(Map.of("id", "s"))));
    private final List<TableData> composed = List.of(new TableData("customers", List.of(Map.of("name", "n"))));
    private final List<SelectionRequest> selectionRequests = List.of(
            new SelectionRequest("customers", List.of(UUID.randomUUID()), List.of("name")));
    private final Map<String, String> runtimeValues = Map.of("a", "shipment-a", "b", "item-b");
    private DocumentSelection savedSelection;
    private GeneratedDocument created;

    /** The executor no longer returns this shape; the decision is mapped here so the assertions read as before. */
    private record CreateResult(GeneratedDocument document, boolean created) {
    }

    private CreateResult createDocument(CreateCommand command) {
        ItemDecision decision = executor.decideCreate(command);
        return switch (decision.outcome()) {
            case QUEUED -> new CreateResult(decision.document(), true);
            case IN_PROGRESS, ALREADY_EXISTS, EXISTING_FAILED -> new CreateResult(decision.document(), false);
            default -> throw new IllegalStateException("Bulk item not created: " + decision.outcome());
        };
    }

    @BeforeEach
    void aCreatableItem() {
        GeneratedDocumentResponse response = mock(GeneratedDocumentResponse.class);
        when(response.id()).thenReturn(documentId);
        when(documentService.create(any())).thenReturn(response);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of());
        savedSelection = new DocumentSelection();
        savedSelection.setTableName("customers");
        when(selectionService.saveSelectionsFromRequests(documentId, selectionRequests))
                .thenReturn(List.of(savedSelection));
        when(dataResolver.composeWithShipmentTables(List.of(savedSelection), shipmentTables)).thenReturn(composed);
        when(documentService.markGenerationQueued(documentId)).thenReturn(1);
        DocumentType type = new DocumentType();
        type.setId(typeId);
        type.setActive(true);
        when(documentTypes.findById(typeId)).thenReturn(Optional.of(type));
        when(templateVersions.findPublishedFormatsByDocumentTypeIds(List.of(typeId)))
                .thenReturn(List.of(new PublishedFormat(typeId, "EXCEL")));
        when(numbering.findActiveByDocumentTypeIds(List.of(typeId)))
                .thenReturn(Map.of(typeId, new NumberingConfiguration()));
        created = new GeneratedDocument();
        created.setId(documentId);
        created.setStatus(DocumentStatus.PROCESSING);
        when(documents.findById(documentId)).thenReturn(Optional.of(created));
    }

    // ---- boundaries ----

    @Test
    void theExecutorHasNoTransactionOfItsOwnAndSetsNoRollbackMarker() {
        assertThat(AnnotatedElementUtils.hasAnnotation(ShipmentBulkItemExecutor.class, Transactional.class)).isFalse();
        for (Method method : ShipmentBulkItemExecutor.class.getDeclaredMethods()) {
            assertThat(AnnotatedElementUtils.hasAnnotation(method, Transactional.class))
                    .as(method.getName()).isFalse();
            assertThat(method.getName()).as("no rollback marker").isNotEqualToIgnoringCase("rollBack");
        }
    }

    @Test
    void theOrchestratorIsNotTransactionalAsAClassOrOnAnyOfItsMethods() {
        assertThat(AnnotatedElementUtils.hasAnnotation(ShipmentBulkGenerationService.class, Transactional.class))
                .isFalse();
        for (Method method : ShipmentBulkGenerationService.class.getDeclaredMethods()) {
            assertThat(AnnotatedElementUtils.hasAnnotation(method, Transactional.class))
                    .as(method.getName()).isFalse();
        }
    }


    // ---- what create() is asked for ----

    @Test
    void theDocumentIsCreatedFromTheTypeFormatRuntimeValuesAndShipmentWithAnAutomaticNumber() {
        createDocument(command());

        ArgumentCaptor<GeneratedDocumentRequest> request = ArgumentCaptor.forClass(GeneratedDocumentRequest.class);
        verify(documentService).create(request.capture());
        GeneratedDocumentRequest sent = request.getValue();
        assertThat(sent.documentTypeId()).isEqualTo(typeId);
        assertThat(sent.format()).isEqualTo("EXCEL");
        assertThat(sent.runtimeValues()).isEqualTo(runtimeValues);
        assertThat(sent.shipmentId()).isEqualTo(shipmentId);
        // the number, status and file metadata are the service's to set, never the bulk caller's
        assertThat(sent.documentNumber()).isNull();
        assertThat(sent.status()).isNull();
        assertThat(sent.fileName()).isNull();
        assertThat(sent.storageKey()).isNull();
    }

    // ---- order of the steps ----

    @Test
    void theStepsRunInOrderFromCreateToTheEventAndTheResultIsTheReloadedDocument() {
        CreateResult result = createDocument(command());

        assertThat(result.created()).isTrue();
        assertThat(result.document()).isSameAs(created);
        InOrder order = inOrder(documentService, documents, selectionService, dataResolver, outbox, events);
        order.verify(documentService).create(any());
        order.verify(documents).findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED);
        order.verify(selectionService).saveSelectionsFromRequests(documentId, selectionRequests);
        order.verify(dataResolver).composeWithShipmentTables(List.of(savedSelection), shipmentTables);
        order.verify(documentService).freezeWithSnapshot(documentId, composed);
        order.verify(documentService).updateStatus(documentId, DocumentStatus.PROCESSING, USER);
        order.verify(documentService).markGenerationQueued(documentId);
        order.verify(outbox).saveOutboxMessage(eq(documentId), eq("DOCUMENT_GENERATION"),
                any(DocumentGenerationMessage.class));
        order.verify(events).publishEvent(any(DocumentGenerationMessageEvent.class));
    }

    @Test
    void theQueuedMessageCarriesTheFormatTheOptionsAndTheAttemptTheServiceRecorded() {
        when(documentService.markGenerationQueued(documentId)).thenReturn(1);

        createDocument(command());

        ArgumentCaptor<DocumentGenerationMessage> message = ArgumentCaptor.forClass(DocumentGenerationMessage.class);
        verify(outbox).saveOutboxMessage(eq(documentId), eq("DOCUMENT_GENERATION"), message.capture());
        assertThat(message.getValue().documentId()).isEqualTo(documentId);
        assertThat(message.getValue().format()).isEqualTo("EXCEL");
        assertThat(message.getValue().userId()).isEqualTo(USER);
        assertThat(message.getValue().wantsPdf()).isTrue();
        assertThat(message.getValue().signatureId()).isEqualTo(signatureId);
        assertThat(message.getValue().attempt()).isEqualTo(1);
        assertThat(message.getValue().messageId()).isNotNull();
        ArgumentCaptor<DocumentGenerationMessageEvent> event = ArgumentCaptor
                .forClass(DocumentGenerationMessageEvent.class);
        verify(events).publishEvent(event.capture());
        assertThat(event.getValue().message()).isSameAs(message.getValue());
    }

    @Test
    void anItemWithoutSelectionsStillGetsASnapshotFromTheShipmentTables() {
        when(selectionService.saveSelectionsFromRequests(documentId, List.of())).thenReturn(List.of());
        when(dataResolver.composeWithShipmentTables(List.of(), shipmentTables)).thenReturn(shipmentTables);

        createDocument(new CreateCommand(shipmentId, typeId, "EXCEL", false, null, USER, runtimeValues,
                List.of(), shipmentTables));

        verify(documentService).freezeWithSnapshot(documentId, shipmentTables);
    }

    // ---- duplicate re-check under the shipment lock ----

    @Test
    void theDuplicateReadIsOneQueryThatExcludesCancelledAndNeverCountsTheDocumentJustCreated() {
        GeneratedDocument own = new GeneratedDocument();
        own.setId(documentId);
        own.setStatus(DocumentStatus.DRAFT);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of(own));

        CreateResult result = createDocument(command());

        assertThat(result.created()).isTrue();
        verify(documents).findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED);
        verify(documentService).freezeWithSnapshot(documentId, composed);
    }

    @Test
    void cancelledAndInactiveOthersDoNotBlockTheCreate() {
        GeneratedDocument cancelled = other(DocumentStatus.CANCELLED, true);
        GeneratedDocument inactive = other(DocumentStatus.COMPLETED, false);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of(cancelled, inactive));

        CreateResult result = createDocument(command());

        assertThat(result.created()).isTrue();
    }

    @Test
    void aDocumentThatAppearedBeforeTheLockIsReturnedAndNothingIsSnapshotQueuedOrPublished() {
        GeneratedDocument winner = other(DocumentStatus.COMPLETED, true);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of(winner));

        CreateResult result = createDocument(command());

        assertThat(result.created()).isFalse();
        assertThat(result.document()).isSameAs(winner);
        verifyNoInteractions(selectionService, outbox, events);
        verify(dataResolver, never()).composeWithShipmentTables(any(), any());
        verify(documentService, never()).freezeWithSnapshot(any(), any());
        verify(documentService, never()).updateStatus(any(), any(), any());
        verify(documentService, never()).markGenerationQueued(any());
        verify(documents, never()).findById(any());
    }

    @Test
    void aProcessingDocumentWinsOverANonFailedOneInTheDuplicateBranch() {
        GeneratedDocument draft = other(DocumentStatus.DRAFT, true);
        GeneratedDocument processing = other(DocumentStatus.PROCESSING, true);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of(draft, processing));

        CreateResult result = createDocument(command());

        assertThat(result.created()).isFalse();
        assertThat(result.document()).isSameAs(processing);
    }

    @Test
    void aFailedDocumentThatAppearedBeforeTheLockIsReturnedForRetryInsteadOfCreatingASecondDocument() {
        GeneratedDocument failed = other(DocumentStatus.FAILED, true);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of(failed));

        CreateResult result = createDocument(command());

        assertThat(result.created()).isFalse();
        assertThat(result.document()).isSameAs(failed);
        verifyNoInteractions(selectionService, outbox, events);
        verify(documentService, never()).freezeWithSnapshot(any(), any());
        verify(documentService, never()).updateStatus(any(), any(), any());
        verify(documentService, never()).markGenerationQueued(any());
    }

    @Test
    void aNonFailedDocumentWinsOverAFailedOneAndTheMostRecentFailedOneIsReturnedOtherwise() {
        GeneratedDocument olderFailed = other(DocumentStatus.FAILED, true);
        olderFailed.setCreatedAt(java.time.Instant.parse("2026-06-01T00:00:00Z"));
        GeneratedDocument newerFailed = other(DocumentStatus.FAILED, true);
        newerFailed.setCreatedAt(java.time.Instant.parse("2026-06-02T00:00:00Z"));
        GeneratedDocument draft = other(DocumentStatus.DRAFT, true);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of(olderFailed, draft, newerFailed));

        assertThat(createDocument(command()).document()).isSameAs(draft);

        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of(olderFailed, newerFailed));

        assertThat(createDocument(command()).document()).isSameAs(newerFailed);
    }

    @Test
    void theDuplicateBranchStillGoesThroughCreateFirstSoTheNumberAndTheShipmentLockComeFromThereInThatOrder() {
        GeneratedDocument winner = other(DocumentStatus.COMPLETED, true);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of(winner));

        createDocument(command());

        InOrder order = inOrder(documentService, documents);
        order.verify(documentService).create(any());
        order.verify(documents).findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(any(), any(), any());
        verify(shipments, never()).findByIdForUpdate(any());
    }

    // ---- revalidation reads (plan B.0.12 item 2) ----

    @Test
    void aSuccessfulDecisionIsQueuedWithEffectsAndNeedsNoRollback() {
        ItemDecision decision = executor.decideCreate(command());

        assertThat(decision.outcome()).isEqualTo(ItemDecision.Outcome.QUEUED);
        assertThat(decision.document()).isSameAs(created);
        assertThat(decision.effectsWritten()).isTrue();
        assertThat(decision.mustRollBack()).isFalse();
    }

    @Test
    void aMissingTypeIsRejectedAsTypeNotFoundBeforeAnyOtherReadOrWrite() {
        when(documentTypes.findById(typeId)).thenReturn(Optional.empty());

        assertRejectedWithoutEffects(executor.decideCreate(command()), "TYPE_NOT_FOUND");
        verifyNoInteractions(templateVersions, numbering, documentService);
    }

    @Test
    void anInactiveTypeIsRejectedBeforeTemplateAndNumberingAreRead() {
        DocumentType inactive = new DocumentType();
        inactive.setId(typeId);
        inactive.setActive(false);
        when(documentTypes.findById(typeId)).thenReturn(Optional.of(inactive));
        when(templateVersions.findPublishedFormatsByDocumentTypeIds(List.of(typeId))).thenReturn(List.of());

        assertRejectedWithoutEffects(executor.decideCreate(command()), "TYPE_INACTIVE");
        verifyNoInteractions(numbering, documentService);
    }

    @Test
    void anUnpublishedFormatIsRejectedAsNoTemplateBeforeNumberingIsRead() {
        when(templateVersions.findPublishedFormatsByDocumentTypeIds(List.of(typeId)))
                .thenReturn(List.of(new PublishedFormat(typeId, "WORD")));
        when(numbering.findActiveByDocumentTypeIds(List.of(typeId))).thenReturn(Map.of());

        assertRejectedWithoutEffects(executor.decideCreate(command()), "NO_TEMPLATE");
        verifyNoInteractions(numbering, documentService);
    }

    @Test
    void anInactiveNumberingConfigurationIsRejectedBeforeCreateIsCalled() {
        when(numbering.findActiveByDocumentTypeIds(List.of(typeId))).thenReturn(Map.of());

        assertRejectedWithoutEffects(executor.decideCreate(command()), "NUMBERING_INACTIVE");
        verifyNoInteractions(documentService);
    }

    // ---- class-based mapping around the shared create (plan B.0.12 item 3) ----

    @Test
    void numberingInactiveExceptionMapsToNumberingInactiveByClass() {
        when(documentService.create(any())).thenThrow(new NumberingInactiveException("Numbering is deactivated"));

        ItemDecision decision = executor.decideCreate(command());

        assertThat(decision.outcome()).isEqualTo(ItemDecision.Outcome.REJECTED);
        assertThat(decision.reason()).isEqualTo("NUMBERING_INACTIVE");
        assertThat(decision.effectsWritten()).isTrue();
        verifyNoInteractions(selectionService, outbox, events);
    }

    @Test
    void noPublishedTemplateExceptionMapsToNoTemplateByClass() {
        when(documentService.create(any())).thenThrow(new NoPublishedTemplateException("No published template"));

        ItemDecision decision = executor.decideCreate(command());

        assertThat(decision.outcome()).isEqualTo(ItemDecision.Outcome.REJECTED);
        assertThat(decision.reason()).isEqualTo("NO_TEMPLATE");
        verifyNoInteractions(selectionService, outbox, events);
    }

    @Test
    void aDifferentConflictWithTheSameMessageIsNotMappedAndPropagatesForTheRunner() {
        when(documentService.create(any())).thenThrow(new ConflictException(
                "Numbering is deactivated for document type: INV"));
        assertThatThrownBy(() -> executor.decideCreate(command())).isExactlyInstanceOf(ConflictException.class);

        doThrow(new ConflictException(
                "No published template found for format: EXCEL. Please publish a template first."))
                .when(documentService).create(any());
        assertThatThrownBy(() -> executor.decideCreate(command())).isExactlyInstanceOf(ConflictException.class);
        verifyNoInteractions(selectionService, outbox, events);
    }

    // ---- duplicate decisions ----

    @Test
    void aDuplicateFoundAfterTheNumberWasTakenMustRollBackAndKeepsThePrecedence() {
        GeneratedDocument failed = other(DocumentStatus.FAILED, true);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of(failed));
        ItemDecision failedDecision = executor.decideCreate(command());
        assertThat(failedDecision.outcome()).isEqualTo(ItemDecision.Outcome.EXISTING_FAILED);
        assertThat(failedDecision.document()).isSameAs(failed);
        assertThat(failedDecision.mustRollBack()).isTrue();

        GeneratedDocument processing = other(DocumentStatus.PROCESSING, true);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of(failed, processing));
        assertThat(executor.decideCreate(command()).outcome()).isEqualTo(ItemDecision.Outcome.IN_PROGRESS);

        GeneratedDocument done = other(DocumentStatus.COMPLETED, true);
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of(done));
        ItemDecision exists = executor.decideCreate(command());
        assertThat(exists.outcome()).isEqualTo(ItemDecision.Outcome.ALREADY_EXISTS);
        assertThat(exists.mustRollBack()).isTrue();
    }

    private static void assertRejectedWithoutEffects(ItemDecision decision, String reason) {
        assertThat(decision.outcome()).isEqualTo(ItemDecision.Outcome.REJECTED);
        assertThat(decision.reason()).isEqualTo(reason);
        assertThat(decision.document()).isNull();
        assertThat(decision.effectsWritten()).isFalse();
        assertThat(decision.mustRollBack()).isFalse();
    }

    // ---- failures roll the item back by propagating ----

    @Test
    void anErrorWritingTheOutboxRowPropagatesAndNothingIsPublished() {
        doThrow(new IllegalStateException("outbox down")).when(outbox).saveOutboxMessage(any(), any(), any());

        assertThatThrownBy(() -> createDocument(command())).isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(events);
    }

    @Test
    void anErrorFreezingTheSnapshotPropagatesBeforeAnyStatusChangeOrQueueing() {
        doThrow(new IllegalStateException("freeze failed")).when(documentService).freezeWithSnapshot(any(), any());

        assertThatThrownBy(() -> createDocument(command())).isInstanceOf(IllegalStateException.class);

        verify(documentService, never()).updateStatus(any(), any(), any());
        verify(documentService, never()).markGenerationQueued(any());
        verifyNoInteractions(outbox, events);
    }

    // ---- helpers ----

    private CreateCommand command() {
        return new CreateCommand(shipmentId, typeId, "EXCEL", true, signatureId, USER, runtimeValues,
                selectionRequests, shipmentTables);
    }

    private static GeneratedDocument other(DocumentStatus status, boolean active) {
        GeneratedDocument d = new GeneratedDocument();
        d.setId(UUID.randomUUID());
        d.setStatus(status);
        d.setActive(active);
        return d;
    }
}
