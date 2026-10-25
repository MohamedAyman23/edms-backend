package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.CannotSerializeTransactionException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.InvalidFilterException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.DocumentGenerationException;
import com.almanara.edms.document.engine.exception.MissingSelectedRowsException;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.CreateCommand;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.document.type.DocumentTypeReadiness.Readiness;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.BulkOrigin;
import com.almanara.edms.shipment.dto.EffectiveSelection;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkItemRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;

/**
 * Spec 011 T028 (Red): the create path of {@code ShipmentBulkGenerationService}. The orchestrator is not
 * transactional; it decides what each item is, rejects what cannot be created <em>before</em> the per-item executor
 * (the only caller of numbering) is reached, and maps the executor's result or failure to the per-item outcome.
 * <p>
 * Contract pinned here, for T030 to implement (none of these types exists yet):
 * <ul>
 * <li>{@code ShipmentBulkGenerationService.generate(UUID shipmentId, ShipmentBulkGenerationRequest)} returning
 * {@link ShipmentBulkGenerationResponse}; collaborators are injected by type;</li>
 * <li>{@code ShipmentBulkItemExecutor.decideCreate(CreateCommand)} returning {@link CreateResult} — the later
 * {@code REQUIRES_NEW} bean; {@code created=false} means the duplicate re-check under the shipment lock found
 * {@code document};</li>
 * <li>{@code GeneratedDocumentRepository.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId,
 * typeId, CANCELLED)}: the bounded duplicate read, one per item;</li>
 * <li>{@code DocumentSelectionService.requireSelectionsUsableForGeneration(List<SelectionRequest>)}: the existing
 * table/relation authority, row-limit and active-row rules without persisting anything.</li>
 * </ul>
 * Reason codes pinned: {@code TYPE_INACTIVE}, {@code NO_TEMPLATE}, {@code NUMBERING_INACTIVE} (spec SEL/PRE) and
 * {@code FORMAT_REQUIRED} (approved for T028). Other rejections only pin {@code REJECTED} and a fixed, client-safe,
 * non-blank reason, because the spec names no further codes.
 */
class ShipmentBulkGenerationServiceTest {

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
            shipmentSelections, types, readiness, documents, dataResolver, selectionRules, signatures, executor, runner, dataAccess, auditLog);

    private static final String USER = "requester";

    private final UUID shipmentId = UUID.randomUUID();
    private final List<TableData> shipmentTables = List.of(new TableData("shipments", List.of(Map.of("id", "s"))));
    private Shipment shipment;
    private DocumentType invoice;
    private DocumentType packing;
    private final Map<UUID, Readiness> readinessById = new HashMap<>();

    @BeforeEach
    void readyShipmentAndTypes() {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(USER, "n/a", List.of()));
        shipment = new Shipment();
        shipment.setId(shipmentId);
        invoice = type("INV");
        packing = type("PL");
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
                result.put(t.getId(), readinessById.getOrDefault(t.getId(), ready("EXCEL")));
            }
            return result;
        });
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(eq(shipmentId), any(),
                eq(DocumentStatus.CANCELLED))).thenReturn(List.of());
        when(executor.decideCreate(any())).thenAnswer(call -> {
            CreateCommand c = call.getArgument(0);
            if (c == null) {
                return null; // a later when(executor...(any())) re-stubbing call evaluates this answer once
            }
            return BulkTestSupport.created(document(c.documentTypeId(), DocumentStatus.PROCESSING, "N-" + c.documentTypeId(),
                    true), true);
        });
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // ---- item choice order: request, saved selection, defaults; each read once ----

    @Test
    void requestItemsAreUsedInRequestOrderAndTheSavedSelectionIsNotRead() {
        ShipmentBulkGenerationResponse response = service.generate(shipmentId,
                request(item(packing.getId()), item(invoice.getId())));

        assertThat(response.shipmentId()).isEqualTo(shipmentId);
        assertThat(response.items()).extracting(ShipmentBulkItemResult::documentTypeCode)
                .containsExactly("PL", "INV");
        verify(shipmentSelections, never()).effectiveTypes(any());
    }

    // ---- strict access re-checked on the tables actually resolved (DL-21) ----

    @Test
    void theTablesActuallyResolvedAreCheckedForReadAccess() {
        service.generate(shipmentId, request(item(invoice.getId())));

        verify(dataAccess).requireTablesReadable(List.of("shipments"));
    }

    @Test
    void aResolvedTableTheCallerCannotReadRefusesTheRequestBeforeAnyItem() {
        org.mockito.Mockito.doThrow(new AccessDeniedException("Missing authority NOTIFY_PARTY_READ"))
                .when(dataAccess).requireTablesReadable(any());

        assertThatThrownBy(() -> service.generate(shipmentId, request(item(invoice.getId()))))
                .isInstanceOf(AccessDeniedException.class);

        verify(executor, never()).decideCreate(any());
        verifyNoInteractions(auditLog);
    }

    @Test
    void aRetryAllWhoseResolvedTablesAreNotReadableRetriesNothing() {
        when(documents.findRetryFailedCandidates(eq(shipmentId), eq(DocumentStatus.FAILED), eq(DocumentStatus.CANCELLED),
                any())).thenReturn(List.of(document(invoice.getId(), DocumentStatus.FAILED, "N-1", true)));
        org.mockito.Mockito.doThrow(new AccessDeniedException("Missing authority NOTIFY_PARTY_READ"))
                .when(dataAccess).requireTablesReadable(any());

        assertThatThrownBy(() -> service.retryFailed(shipmentId, null)).isInstanceOf(AccessDeniedException.class);

        verify(executor, never()).decideRetry(any());
        verifyNoInteractions(auditLog);
    }

    @Test
    void withoutRequestItemsTheEffectiveSelectionIsReadOnceAndUsedInItsOrder() {
        when(shipmentSelections.effectiveTypes(shipmentId))
                .thenReturn(new EffectiveSelection("SAVED", List.of(invoice.getId(), packing.getId())));

        ShipmentBulkGenerationResponse response = service.generate(shipmentId, new ShipmentBulkGenerationRequest(null));

        assertThat(response.items()).extracting(ShipmentBulkItemResult::documentTypeCode)
                .containsExactly("INV", "PL");
        verify(shipmentSelections, times(1)).effectiveTypes(shipmentId);
        verify(executor, times(2)).decideCreate(any());
    }

    @Test
    void aNullRequestFollowsTheEffectiveSelectionToo() {
        when(shipmentSelections.effectiveTypes(shipmentId))
                .thenReturn(new EffectiveSelection("DEFAULTS", List.of(invoice.getId())));

        ShipmentBulkGenerationResponse response = service.generate(shipmentId, null);

        assertThat(response.items()).extracting(ShipmentBulkItemResult::documentTypeCode).containsExactly("INV");
        verify(shipmentSelections, times(1)).effectiveTypes(shipmentId);
    }

    @Test
    void anEmptyEffectiveSelectionIsAWholeRequestErrorBeforeAnyItemIsProcessed() {
        when(shipmentSelections.effectiveTypes(shipmentId))
                .thenReturn(new EffectiveSelection("DEFAULTS", List.of()));

        assertThatThrownBy(() -> service.generate(shipmentId, new ShipmentBulkGenerationRequest(null)))
                .isInstanceOf(BadRequestException.class);

        verifyNoInteractions(executor, documents, signatures, selectionRules);
        verify(dataResolver, never()).resolveShipmentTables(any());
    }

    @Test
    void theShipmentTablesAreResolvedOncePerRequestAndSharedByEveryCreatedItem() {
        service.generate(shipmentId, request(item(invoice.getId()), item(packing.getId())));

        verify(dataResolver, times(1)).resolveShipmentTables(shipmentId);
        ArgumentCaptor<CreateCommand> commands = ArgumentCaptor.forClass(CreateCommand.class);
        verify(executor, times(2)).decideCreate(commands.capture());
        assertThat(commands.getAllValues()).allSatisfy(c -> assertThat(c.shipmentTables()).isSameAs(shipmentTables));
    }

    // ---- outcome mapping and retryable classification ----

    @Test
    void aCreatedItemIsQueuedWithTheDocumentFactsAndTheBulkOrigin() {
        GeneratedDocument created = document(invoice.getId(), DocumentStatus.PROCESSING, "INV-2026-0001", true);
        created.setGenerationAttempts(1);
        when(executor.decideCreate(any())).thenReturn(BulkTestSupport.created(created, true));

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.QUEUED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.documentTypeId()).isEqualTo(invoice.getId());
        assertThat(result.documentTypeCode()).isEqualTo("INV");
        assertThat(result.documentId()).isEqualTo(created.getId());
        assertThat(result.documentNumber()).isEqualTo("INV-2026-0001");
        assertThat(result.documentStatus()).isEqualTo("PROCESSING");
        assertThat(result.attempt()).isEqualTo(1);
        assertThat(result.createdAt()).isEqualTo(created.getCreatedAt());
        assertThat(result.createdBy()).isEqualTo(USER);
        assertThat(result.origin()).isEqualTo(BulkOrigin.BULK);
        assertThat(result.refreshed()).isFalse();
        assertThat(result.ignoredOptions()).isEmpty();
        assertThat(result.reason()).isNull();
    }

    @Test
    void aDuplicateFoundUnderTheShipmentLockIsReportedNotCreated() {
        GeneratedDocument winner = document(invoice.getId(), DocumentStatus.DRAFT, "INV-W", false);
        when(executor.decideCreate(any())).thenReturn(BulkTestSupport.created(winner, false));

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.ALREADY_EXISTS);
        assertThat(result.documentId()).isEqualTo(winner.getId());
        assertThat(result.origin()).isEqualTo(BulkOrigin.OTHER);
        assertThat(result.retryable()).isFalse();
    }

    @Test
    void aProcessingDuplicateFoundUnderTheShipmentLockIsInProgress() {
        GeneratedDocument winner = document(invoice.getId(), DocumentStatus.PROCESSING, "INV-W", true);
        when(executor.decideCreate(any())).thenReturn(BulkTestSupport.created(winner, false));

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentId()).isEqualTo(winner.getId());
    }

    @Test
    @SuppressWarnings("deprecation") // covers the deprecated Spring lock exception types on purpose
    void transientDatabaseConflictsAreFailedToQueueAndRetryable() {
        for (RuntimeException transientFailure : List.<RuntimeException>of(
                new DeadlockLoserDataAccessException("deadlock detected in table x", null),
                new CannotAcquireLockException("lock timeout on relation y"),
                new CannotSerializeTransactionException("could not serialize access"),
                new OptimisticLockingFailureException("row was updated by another transaction"))) {
            org.mockito.Mockito.doThrow(transientFailure).when(executor).decideCreate(any());

            ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items()
                    .get(0);

            assertThat(result.outcome()).as(transientFailure.getClass().getSimpleName())
                    .isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
            assertThat(result.retryable()).isTrue();
            assertThat(result.documentId()).isNull();
            assertThat(result.documentNumber()).isNull();
            assertThat(result.attempt()).isNull();
            assertThat(result.origin()).isNull();
            assertClientSafe(result.reason(), transientFailure.getMessage());
            assertThat(result.reason()).isEqualTo("TRANSIENT_DATABASE_CONFLICT");
        }
    }

    @Test
    void anyOtherUnexpectedErrorIsFailedToQueueAndNotRetryableWithNoExceptionText() {
        when(executor.decideCreate(any())).thenThrow(new IllegalStateException("secret SQL select * from x"));

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.retryable()).isFalse();
        assertClientSafe(result.reason(), "secret SQL select * from x");
        assertThat(result.reason()).isEqualTo("UNEXPECTED_ERROR");
    }

    @Test
    @SuppressWarnings("deprecation") // covers the deprecated Spring lock exception types on purpose
    void oneItemsFailureDoesNotStopTheOthersAndResultsKeepRequestOrder() {
        when(executor.decideCreate(any())).thenAnswer(call -> {
            CreateCommand c = call.getArgument(0);
            if (c.documentTypeId().equals(invoice.getId())) {
                throw new DeadlockLoserDataAccessException("deadlock", null);
            }
            return BulkTestSupport.created(document(c.documentTypeId(), DocumentStatus.PROCESSING, "PL-1", true), true);
        });

        ShipmentBulkGenerationResponse response = service.generate(shipmentId,
                request(item(invoice.getId()), item(packing.getId())));

        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome)
                .containsExactly(BulkItemOutcome.FAILED_TO_QUEUE, BulkItemOutcome.QUEUED);
    }

    @Test
    void httpStatusInputsAreVisibleInTheOutcomesAnyQueuedItemAmongRejectedOnes() {
        packing.setActive(false);
        readinessById.put(packing.getId(), new Readiness(false, DocumentTypeReadiness.REASON_TYPE_INACTIVE,
                List.of("EXCEL")));

        List<BulkItemOutcome> mixed = service.generate(shipmentId,
                request(item(packing.getId()), item(invoice.getId()))).items().stream()
                .map(ShipmentBulkItemResult::outcome).toList();
        List<BulkItemOutcome> onlyRejected = service.generate(shipmentId, request(item(packing.getId()))).items()
                .stream().map(ShipmentBulkItemResult::outcome).toList();

        assertThat(mixed).containsExactly(BulkItemOutcome.REJECTED, BulkItemOutcome.QUEUED);
        assertThat(onlyRejected).containsExactly(BulkItemOutcome.REJECTED);
    }

    // ---- DUP precedence ----

    @Test
    void anyProcessingDocumentWinsOverEveryOtherDuplicate() {
        existing(invoice, doc(invoice, DocumentStatus.DRAFT, 3), doc(invoice, DocumentStatus.PROCESSING, 2),
                doc(invoice, DocumentStatus.FAILED, 1));

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentStatus()).isEqualTo("PROCESSING");
        verify(executor, never()).decideCreate(any());
    }

    @Test
    void aNonFailedDocumentIncludingDraftIsAlreadyExistsAndTheMostRecentIsReported() {
        GeneratedDocument older = doc(invoice, DocumentStatus.COMPLETED, 5);
        GeneratedDocument newer = doc(invoice, DocumentStatus.DRAFT, 2);
        GeneratedDocument failedNewest = doc(invoice, DocumentStatus.FAILED, 1);
        existing(invoice, older, failedNewest, newer);

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.ALREADY_EXISTS);
        assertThat(result.documentId()).isEqualTo(newer.getId());
        verify(executor, never()).decideCreate(any());
    }

    @Test
    void aFailedOnlyDocumentIsNotCreatedAgainOnTheCreatePath() {
        existing(invoice, doc(invoice, DocumentStatus.FAILED, 1));

        service.generate(shipmentId, request(item(invoice.getId())));

        // the retry itself is T029/T030; the create executor must not be used for a type that has a FAILED document
        verify(executor, never()).decideCreate(any());
    }

    @Test
    void cancelledAndInactiveDocumentsAreIgnoredSoTheItemIsCreated() {
        GeneratedDocument cancelled = doc(invoice, DocumentStatus.CANCELLED, 3);
        GeneratedDocument inactive = doc(invoice, DocumentStatus.COMPLETED, 2);
        inactive.setActive(false);
        existing(invoice, cancelled, inactive);

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.QUEUED);
        verify(executor, times(1)).decideCreate(any());
    }

    @Test
    void theDuplicateReadIsOneBoundedQueryPerItemExcludingCancelled() {
        service.generate(shipmentId, request(item(invoice.getId()), item(packing.getId())));

        verify(documents, times(1)).findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId,
                invoice.getId(), DocumentStatus.CANCELLED);
        verify(documents, times(1)).findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId,
                packing.getId(), DocumentStatus.CANCELLED);
        verify(documents, never()).findByShipmentIdAndActiveTrue(any());
    }

    @Test
    void existingInProgressAndAlreadyExistsDocumentsAreReportedWithoutFurtherChecks() {
        existing(invoice, doc(invoice, DocumentStatus.PROCESSING, 1));
        existing(packing, doc(packing, DocumentStatus.COMPLETED, 1));
        // a create-path check that would reject: unready types, a foreign signature, unusable selections
        readinessById.put(invoice.getId(), new Readiness(false, DocumentTypeReadiness.REASON_NO_TEMPLATE, List.of()));
        readinessById.put(packing.getId(), new Readiness(false, DocumentTypeReadiness.REASON_NUMBERING_INACTIVE,
                List.of("EXCEL")));
        UUID foreign = UUID.randomUUID();

        List<ShipmentBulkItemResult> results = service.generate(shipmentId, request(
                new ShipmentBulkItemRequest(invoice.getId(), "WORD", false, foreign, null, List.of(selection())),
                new ShipmentBulkItemRequest(packing.getId(), null, false, foreign, null, List.of(selection()))))
                .items();

        assertThat(results).extracting(ShipmentBulkItemResult::outcome)
                .containsExactly(BulkItemOutcome.IN_PROGRESS, BulkItemOutcome.ALREADY_EXISTS);
        verifyNoInteractions(signatures, selectionRules, executor);
    }

    // ---- rejections happen before the executor (and so before NumberingService) ----

    @Test
    void anInactiveTypeIsRejectedWithTypeInactive() {
        invoice.setActive(false);
        readinessById.put(invoice.getId(),
                new Readiness(false, DocumentTypeReadiness.REASON_TYPE_INACTIVE, List.of("EXCEL")));

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertRejected(result, "TYPE_INACTIVE");
    }

    @Test
    void aTypeDeactivatedAfterItWasSavedInTheSelectionIsRejectedNotDropped() {
        invoice.setActive(false);
        readinessById.put(invoice.getId(),
                new Readiness(false, DocumentTypeReadiness.REASON_TYPE_INACTIVE, List.of("EXCEL")));
        when(shipmentSelections.effectiveTypes(shipmentId))
                .thenReturn(new EffectiveSelection("SAVED", List.of(invoice.getId(), packing.getId())));

        ShipmentBulkGenerationResponse response = service.generate(shipmentId, null);

        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome)
                .containsExactly(BulkItemOutcome.REJECTED, BulkItemOutcome.QUEUED);
        assertThat(response.items().get(0).reason()).isEqualTo("TYPE_INACTIVE");
    }

    @Test
    void aTypeWithoutAPublishedTemplateIsRejectedWithNoTemplate() {
        readinessById.put(invoice.getId(), new Readiness(false, DocumentTypeReadiness.REASON_NO_TEMPLATE, List.of()));

        assertRejected(service.generate(shipmentId, request(item(invoice.getId()))).items().get(0), "NO_TEMPLATE");
    }

    @Test
    void aTypeWhoseNumberingIsDeactivatedIsRejectedWithNumberingInactive() {
        readinessById.put(invoice.getId(),
                new Readiness(false, DocumentTypeReadiness.REASON_NUMBERING_INACTIVE, List.of("EXCEL")));

        assertRejected(service.generate(shipmentId, request(item(invoice.getId()))).items().get(0),
                "NUMBERING_INACTIVE");
    }

    @Test
    void aSignatureTheRequesterDoesNotOwnIsRejectedAndLeaksNothing() {
        UUID foreign = UUID.randomUUID();
        when(signatures.resolveForStamping(foreign, USER)).thenReturn(null);

        ShipmentBulkItemResult result = service.generate(shipmentId, request(
                new ShipmentBulkItemRequest(invoice.getId(), null, false, foreign, null, null))).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertClientSafe(result.reason(), foreign.toString());
        assertThat(result.reason()).isEqualTo("SIGNATURE_NOT_OWNED");
        verifyNoInteractions(executor);
    }

    @Test
    void anOwnedSignatureIsPassedToTheExecutor() {
        UUID owned = UUID.randomUUID();
        when(signatures.resolveForStamping(owned, USER)).thenReturn(mock(Signature.class));

        service.generate(shipmentId, request(
                new ShipmentBulkItemRequest(invoice.getId(), null, true, owned, null, null)));

        ArgumentCaptor<CreateCommand> command = ArgumentCaptor.forClass(CreateCommand.class);
        verify(executor).decideCreate(command.capture());
        assertThat(command.getValue().signatureId()).isEqualTo(owned);
        assertThat(command.getValue().wantsPdf()).isTrue();
        assertThat(command.getValue().userId()).isEqualTo(USER);
    }

    @Test
    void selectionsTheCallerMayNotReadAreRejectedAndLeakNothing() {
        List<SelectionRequest> selections = List.of(selection());
        org.mockito.Mockito.doThrow(new AccessDeniedException("Missing authority CUSTOMER_READ for table customers"))
                .when(selectionRules).requireSelectionsUsableForGeneration(selections);

        ShipmentBulkItemResult result = service.generate(shipmentId, request(
                new ShipmentBulkItemRequest(invoice.getId(), null, false, null, null, selections))).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertClientSafe(result.reason(), "CUSTOMER_READ");
        assertThat(result.reason()).isEqualTo("SELECTION_NOT_AUTHORIZED");
        verifyNoInteractions(executor);
    }

    @Test
    void selectedRowsThatAreMissingAreRejectedWithTheirOwnReason() {
        List<SelectionRequest> selections = List.of(selection());
        org.mockito.Mockito.doThrow(new MissingSelectedRowsException("Selected rows are missing for table customers"))
                .when(selectionRules).requireSelectionsUsableForGeneration(selections);

        ShipmentBulkItemResult result = service.generate(shipmentId, request(
                new ShipmentBulkItemRequest(invoice.getId(), null, false, null, null, selections))).items().get(0);

        assertRejected(result, "SELECTION_ROWS_MISSING");
        assertClientSafe(result.reason(), "customers");
        verifyNoInteractions(executor);
    }

    @Test
    void otherInvalidSelectionsAreRejectedAsSelectionInvalid() {
        List<SelectionRequest> selections = List.of(selection());
        org.mockito.Mockito.doThrow(new InvalidFilterException("Selected rows not found: customers"))
                .when(selectionRules).requireSelectionsUsableForGeneration(selections);

        ShipmentBulkItemResult result = service.generate(shipmentId, request(
                new ShipmentBulkItemRequest(invoice.getId(), null, false, null, null, selections))).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertClientSafe(result.reason(), "customers");
        assertThat(result.reason()).isEqualTo("SELECTION_INVALID");
        verifyNoInteractions(executor);
    }

    @Test
    void aTypeThatDoesNotExistIsRejectedAsNotFoundWithNoCodeOrDocument() {
        UUID unknown = UUID.randomUUID();

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(unknown))).items().get(0);

        assertRejected(result, "TYPE_NOT_FOUND");
        assertThat(result.documentTypeId()).isEqualTo(unknown);
        assertThat(result.documentTypeCode()).isNull();
        assertThat(result.documentId()).isNull();
        verifyNoInteractions(executor);
    }

    @Test
    void aFailedDocumentWhoseDataTheRequesterCannotReadIsRejectedOnTheRetryPath() {
        GeneratedDocument failed = doc(invoice, DocumentStatus.FAILED, 1);
        existing(invoice, failed);
        org.mockito.Mockito.doThrow(new AccessDeniedException("Missing authority CUSTOMER_READ"))
                .when(dataAccess).requireDocumentDataReadable(failed.getId());

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertRejected(result, "DATA_NOT_READABLE");
        assertClientSafe(result.reason(), "CUSTOMER_READ");
        verifyNoInteractions(executor);
    }

    @Test
    void validSelectionsAreCheckedOnceBeforeTheExecutorAndPassedThrough() {
        List<SelectionRequest> selections = List.of(selection());

        service.generate(shipmentId, request(
                new ShipmentBulkItemRequest(invoice.getId(), null, false, null, null, selections)));

        verify(selectionRules, times(1)).requireSelectionsUsableForGeneration(selections);
        ArgumentCaptor<CreateCommand> command = ArgumentCaptor.forClass(CreateCommand.class);
        verify(executor).decideCreate(command.capture());
        assertThat(command.getValue().selections()).isEqualTo(selections);
    }

    @Test
    void anItemWithNoSelectionsSkipsTheSelectionCheck() {
        service.generate(shipmentId, request(item(invoice.getId())));

        verify(selectionRules, never()).requireSelectionsUsableForGeneration(any());
    }

    @Test
    void aRejectedItemDoesNotStopTheValidOnesAndConsumesNothing() {
        readinessById.put(invoice.getId(), new Readiness(false, DocumentTypeReadiness.REASON_NO_TEMPLATE, List.of()));

        ShipmentBulkGenerationResponse response = service.generate(shipmentId,
                request(item(invoice.getId()), item(packing.getId())));

        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome)
                .containsExactly(BulkItemOutcome.REJECTED, BulkItemOutcome.QUEUED);
        ArgumentCaptor<CreateCommand> command = ArgumentCaptor.forClass(CreateCommand.class);
        verify(executor, times(1)).decideCreate(command.capture());
        assertThat(command.getValue().documentTypeId()).isEqualTo(packing.getId());
    }

    @Test
    void aRejectedItemCarriesNoDocumentFacts() {
        readinessById.put(invoice.getId(), new Readiness(false, DocumentTypeReadiness.REASON_NO_TEMPLATE, List.of()));

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertThat(result.retryable()).isFalse();
        assertThat(result.documentId()).isNull();
        assertThat(result.documentNumber()).isNull();
        assertThat(result.documentStatus()).isNull();
        assertThat(result.attempt()).isNull();
        assertThat(result.origin()).isNull();
        assertThat(result.documentTypeCode()).isEqualTo("INV");
    }

    // ---- format selection (reuses create's default-template rule; never picks arbitrarily) ----

    @Test
    void aSuppliedPublishedFormatIsUsedUpperCased() {
        readinessById.put(invoice.getId(), ready("EXCEL", "WORD"));

        service.generate(shipmentId, request(
                new ShipmentBulkItemRequest(invoice.getId(), "word", false, null, null, null)));

        assertThat(executedFormat()).isEqualTo("WORD");
    }

    @Test
    void aSuppliedFormatThatIsNotPublishedIsRejectedWithNoTemplate() {
        readinessById.put(invoice.getId(), ready("EXCEL"));

        ShipmentBulkItemResult result = service.generate(shipmentId, request(
                new ShipmentBulkItemRequest(invoice.getId(), "WORD", false, null, null, null))).items().get(0);

        assertRejected(result, "NO_TEMPLATE");
    }

    @Test
    void withoutAFormatTheOnlyPublishedFormatIsUsed() {
        readinessById.put(invoice.getId(), ready("WORD"));

        service.generate(shipmentId, request(item(invoice.getId())));

        assertThat(executedFormat()).isEqualTo("WORD");
    }

    @Test
    void withoutAFormatTheTypesActiveDefaultTemplateFormatWinsWhenItIsPublished() {
        Template defaultTemplate = new Template();
        defaultTemplate.setFormat("WORD");
        invoice.setDefaultTemplate(defaultTemplate);
        readinessById.put(invoice.getId(), ready("EXCEL", "WORD"));

        service.generate(shipmentId, request(item(invoice.getId())));

        assertThat(executedFormat()).isEqualTo("WORD");
    }

    @Test
    void withoutAFormatSeveralPublishedFormatsAndNoUsableDefaultIsRejectedWithFormatRequired() {
        readinessById.put(invoice.getId(), ready("EXCEL", "WORD"));

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertRejected(result, "FORMAT_REQUIRED");
    }

    @Test
    void aDefaultTemplateWhoseFormatIsNotPublishedIsNotUsedAndDoesNotResolveTheAmbiguity() {
        Template defaultTemplate = new Template();
        defaultTemplate.setFormat("PDF");
        invoice.setDefaultTemplate(defaultTemplate);
        readinessById.put(invoice.getId(), ready("EXCEL", "WORD"));

        assertRejected(service.generate(shipmentId, request(item(invoice.getId()))).items().get(0),
                "FORMAT_REQUIRED");
    }

    // ---- runtime values: shipment custom values overlaid by the item's ----

    @Test
    void theItemsRuntimeValuesOverlayTheShipmentsCustomValuesAndTheItemWins() {
        shipment.setCustomValues(new HashMap<>(Map.of("a", "shipment-a", "b", "shipment-b")));
        Map<String, String> itemValues = new HashMap<>();
        itemValues.put("b", "item-b");
        itemValues.put("c", "item-c");
        itemValues.put("a", null);

        service.generate(shipmentId, request(
                new ShipmentBulkItemRequest(invoice.getId(), null, false, null, itemValues, null)));

        assertThat(executedCommand().runtimeValues())
                .containsExactlyInAnyOrderEntriesOf(Map.of("a", "shipment-a", "b", "item-b", "c", "item-c"));
    }

    @Test
    void anExplicitEmptyItemValueOverridesTheShipmentValue() {
        shipment.setCustomValues(new HashMap<>(Map.of("a", "shipment-a")));

        service.generate(shipmentId, request(new ShipmentBulkItemRequest(invoice.getId(), null, false, null,
                Map.of("a", ""), null)));

        assertThat(executedCommand().runtimeValues()).containsEntry("a", "");
    }

    @Test
    void anItemWithoutRuntimeValuesGetsTheShipmentsCustomValuesAsAnIndependentCopy() {
        Map<String, String> custom = new HashMap<>(Map.of("a", "shipment-a"));
        shipment.setCustomValues(custom);

        service.generate(shipmentId, request(item(invoice.getId())));

        Map<String, String> applied = executedCommand().runtimeValues();
        assertThat(applied).isEqualTo(Map.of("a", "shipment-a")).isNotSameAs(custom);
        applied.put("x", "y");
        assertThat(custom).doesNotContainKey("x");
    }

    @Test
    void theShipmentsCustomValuesAreReadOncePerRequest() {
        service.generate(shipmentId, request(item(invoice.getId()), item(packing.getId())));

        verify(shipments, times(1)).findPlainById(shipmentId);
    }

    // ---- request-level audit ----

    @Test
    void oneRequestLevelAuditEntryListsTheTypeCodesPerOutcomeAndNoContents() {
        readinessById.put(packing.getId(), new Readiness(false, DocumentTypeReadiness.REASON_NO_TEMPLATE, List.of()));

        service.generate(shipmentId, request(item(invoice.getId()), item(packing.getId())));

        ArgumentCaptor<Object> summary = ArgumentCaptor.forClass(Object.class);
        verify(auditLog, times(1)).logAction(eq("Shipment"), eq(shipmentId.toString()),
                eq("BULK_DOCUMENT_GENERATION"), org.mockito.ArgumentMatchers.isNull(), summary.capture());
        assertThat(summary.getValue().toString()).contains("QUEUED=[INV]", "REJECTED=[PL]").doesNotContain("N-");
    }

    @Test
    void anErrorInOneItemStillWritesTheRequestAuditAndPropagates() {
        org.mockito.Mockito.doAnswer(call -> {
            CreateCommand c = call.getArgument(0);
            if (c.documentTypeId().equals(packing.getId())) {
                throw new AssertionError("boom");
            }
            return BulkTestSupport.created(document(c.documentTypeId(), DocumentStatus.PROCESSING, "INV-1", true),
                    true);
        }).when(executor).decideCreate(any());

        assertThatThrownBy(() -> service.generate(shipmentId, request(item(invoice.getId()), item(packing.getId()))))
                .isInstanceOf(AssertionError.class);

        Map<?, ?> audited = auditedSummary();
        assertThat(audited.get("items")).isEqualTo(1);
        assertThat(audited.get("interrupted")).isEqualTo(true);
        assertThat(((Map<?, ?>) audited.get("outcomes")).get("QUEUED")).isEqualTo(List.of("INV"));
    }

    @Test
    void aCompletedRequestIsNotMarkedInterrupted() {
        service.generate(shipmentId, request(item(invoice.getId())));

        assertThat(auditedSummary().containsKey("interrupted")).isFalse();
    }

    @Test
    void anUnknownTypeIsAuditedByItsId() {
        UUID unknown = UUID.randomUUID();

        service.generate(shipmentId, request(item(unknown)));

        Map<?, ?> outcomes = (Map<?, ?>) auditedSummary().get("outcomes");
        assertThat(outcomes.get("REJECTED")).isEqualTo(List.of(unknown.toString()));
        assertThat(outcomes.toString()).doesNotContain("null");
    }

    @Test
    void aShipmentDeactivatedBeforeTheTablesAreResolvedIsNotFound() {
        Shipment inactive = new Shipment();
        inactive.setId(shipmentId);
        inactive.setActive(false);
        when(shipments.findPlainById(shipmentId)).thenReturn(Optional.of(shipment)).thenReturn(Optional.of(inactive));
        when(dataResolver.resolveShipmentTables(shipmentId)).thenThrow(new DocumentGenerationException("x"));

        assertThatThrownBy(() -> service.generate(shipmentId, request(item(invoice.getId()))))
                .isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(executor);
    }

    @Test
    void aShipmentDeletedBeforeTheTablesAreResolvedIsNotFound() {
        when(shipments.findPlainById(shipmentId)).thenReturn(Optional.of(shipment)).thenReturn(Optional.empty());
        when(dataResolver.resolveShipmentTables(shipmentId)).thenThrow(new DocumentGenerationException("x"));

        assertThatThrownBy(() -> service.generate(shipmentId, request(item(invoice.getId()))))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void aTableResolutionFailureOfAnActiveShipmentPropagatesAsItIs() {
        when(dataResolver.resolveShipmentTables(shipmentId)).thenThrow(new DocumentGenerationException("x"));

        assertThatThrownBy(() -> service.generate(shipmentId, request(item(invoice.getId()))))
                .isInstanceOf(DocumentGenerationException.class);

        verifyNoInteractions(executor);
    }

    @Test
    void aFailureReportingACommittedItemReadsItBackInsteadOfFailingIt() {
        UUID createdId = UUID.randomUUID();
        GeneratedDocument created = mock(GeneratedDocument.class);
        when(created.getId()).thenReturn(createdId);
        when(created.getDocumentNumber()).thenThrow(new IllegalStateException("lazy"));
        when(executor.decideCreate(any())).thenReturn(BulkTestSupport.created(created, true));
        GeneratedDocument live = document(invoice.getId(), DocumentStatus.PROCESSING, "INV-LIVE", true);
        // the duplicate read before the item finds nothing; the re-read after the failed mapping finds the document
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, invoice.getId(),
                DocumentStatus.CANCELLED)).thenReturn(List.of()).thenReturn(List.of(live));

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertThat(tx.committed).isEqualTo(1);
        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(result.documentId()).isEqualTo(live.getId());
    }

    @Test
    void aFailureReportingACommittedItemWithNoLiveDocumentIsUncertainAndRetryable() {
        GeneratedDocument created = mock(GeneratedDocument.class);
        when(created.getId()).thenReturn(UUID.randomUUID());
        when(created.getDocumentNumber()).thenThrow(new IllegalStateException("lazy"));
        when(executor.decideCreate(any())).thenReturn(BulkTestSupport.created(created, true));

        ShipmentBulkItemResult result = service.generate(shipmentId, request(item(invoice.getId()))).items().get(0);

        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(result.reason()).isEqualTo("COMMIT_OUTCOME_UNCERTAIN");
        assertThat(result.retryable()).isTrue();
    }

    private Map<?, ?> auditedSummary() {
        ArgumentCaptor<Object> summary = ArgumentCaptor.forClass(Object.class);
        verify(auditLog, times(1)).logAction(eq("Shipment"), eq(shipmentId.toString()),
                eq("BULK_DOCUMENT_GENERATION"), any(), summary.capture());
        return (Map<?, ?>) summary.getValue();
    }

    // ---- logs: ids, exception class and outcome counts only ----

    private static final String SECRET_TEXT = "SECRET-EXCEPTION-TEXT-91c4";
    private static final String SECRET_VALUE = "SECRET-RUNTIME-VALUE-5e2b";
    private static final String SECRET_NUMBER = "PL-SECRET-NUMBER-0001";

    @Test
    void theLogsCarryOnlyIdsTheExceptionClassAndOutcomeCounts() {
        UUID signature = UUID.randomUUID();
        GeneratedDocument created = document(packing.getId(), DocumentStatus.PROCESSING, SECRET_NUMBER, true);
        when(executor.decideCreate(any())).thenAnswer(call -> {
            CreateCommand c = call.getArgument(0);
            if (c != null && c.documentTypeId().equals(invoice.getId())) {
                throw new IllegalStateException("db failure " + SECRET_TEXT);
            }
            return BulkTestSupport.created(created, true);
        });
        when(signatures.resolveForStamping(signature, USER)).thenReturn(mock(Signature.class));
        Map<String, String> values = Map.of("vessel", SECRET_VALUE);

        List<ILoggingEvent> events = captureServiceLog(() -> service.generate(shipmentId, request(
                new ShipmentBulkItemRequest(invoice.getId(), null, false, signature, values, null),
                new ShipmentBulkItemRequest(packing.getId(), null, false, signature, values, null))));

        assertThat(events).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                "Bulk item for document type " + invoice.getId()
                        + " did not queue (IllegalStateException, UNEXPECTED_ERROR)",
                "Bulk generation for shipment " + shipmentId + ": FAILED_TO_QUEUE=1,QUEUED=1");
        assertNoSecretsAndNoStackTraces(events, signature.toString());
    }

    @Test
    void aFailingAuditEntryLogsOnlyTheShipmentIdAndTheCounts() {
        org.mockito.Mockito.doThrow(new IllegalStateException("audit store down " + SECRET_TEXT)).when(auditLog)
                .logAction(any(String.class), any(String.class), any(String.class), any(), any());

        List<ILoggingEvent> events = captureServiceLog(
                () -> service.generate(shipmentId, request(item(invoice.getId()))));

        assertThat(events).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                "Bulk generation audit entry failed for shipment " + shipmentId,
                "Bulk generation for shipment " + shipmentId + ": QUEUED=1");
        assertNoSecretsAndNoStackTraces(events);
    }

    // ---- helpers ----

    /** Runs the action with every level of the service's own logger captured, then restores the logger. */
    private static List<ILoggingEvent> captureServiceLog(Runnable action) {
        Logger log = (Logger) LoggerFactory.getLogger(ShipmentBulkGenerationService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        Level previous = log.getLevel();
        log.setLevel(Level.DEBUG);
        log.addAppender(appender);
        try {
            action.run();
        } finally {
            log.detachAppender(appender);
            log.setLevel(previous);
        }
        return List.copyOf(appender.list);
    }

    /** Neither message, arguments nor a stack trace may carry the sensitive values (a trace would hold the text). */
    private static void assertNoSecretsAndNoStackTraces(List<ILoggingEvent> events, String... otherForbidden) {
        List<String> forbidden = new java.util.ArrayList<>(List.of(SECRET_TEXT, SECRET_VALUE, SECRET_NUMBER, USER));
        forbidden.addAll(List.of(otherForbidden));
        assertThat(events).isNotEmpty().allSatisfy(event -> {
            assertThat(event.getThrowableProxy()).as("no stack trace").isNull();
            forbidden.forEach(value -> assertThat(event.getFormattedMessage()).doesNotContain(value));
        });
    }

    private static void assertRejected(ShipmentBulkItemResult result, String reason) {
        assertThat(result.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.reason()).isEqualTo(reason);
    }

    /** A fixed code: present, and carrying neither exception text nor an identifier or authority name. */
    private static void assertClientSafe(String reason, String forbidden) {
        assertThat(reason).isNotBlank().doesNotContain(forbidden).matches("[A-Z_]+");
    }

    private CreateCommand executedCommand() {
        ArgumentCaptor<CreateCommand> command = ArgumentCaptor.forClass(CreateCommand.class);
        verify(executor).decideCreate(command.capture());
        return command.getValue();
    }

    private String executedFormat() {
        return executedCommand().format();
    }

    private void existing(DocumentType type, GeneratedDocument... found) {
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, type.getId(),
                DocumentStatus.CANCELLED)).thenReturn(List.of(found));
    }

    /** {@code ageDays} orders "most recent": a smaller number is newer. */
    private GeneratedDocument doc(DocumentType type, DocumentStatus status, int ageDays) {
        GeneratedDocument d = document(type.getId(), status, "N-" + UUID.randomUUID(), false);
        d.setCreatedAt(Instant.parse("2026-06-30T00:00:00Z").minusSeconds(ageDays * 86_400L));
        return d;
    }

    private GeneratedDocument document(UUID typeId, DocumentStatus status, String number, boolean bulk) {
        GeneratedDocument d = new GeneratedDocument();
        d.setId(UUID.randomUUID());
        d.setDocumentType(invoice.getId().equals(typeId) ? invoice : packing);
        d.setDocumentNumber(number);
        d.setStatus(status);
        d.setBulkGenerated(bulk);
        d.setGenerationAttempts(1);
        d.setCreatedAt(Instant.parse("2026-07-01T10:00:00Z"));
        d.setCreatedBy(USER);
        return d;
    }

    private static DocumentType type(String code) {
        DocumentType t = new DocumentType();
        t.setId(UUID.randomUUID());
        t.setCode(code);
        t.setName(code + " name");
        return t;
    }

    private static Readiness ready(String... formats) {
        return new Readiness(true, null, List.of(formats));
    }

    private static ShipmentBulkItemRequest item(UUID typeId) {
        return new ShipmentBulkItemRequest(typeId, null, null, null, null, null);
    }

    private static ShipmentBulkGenerationRequest request(ShipmentBulkItemRequest... items) {
        return new ShipmentBulkGenerationRequest(List.of(items));
    }

    private static SelectionRequest selection() {
        return new SelectionRequest("customers", List.of(UUID.randomUUID()), List.of("name"));
    }
}
