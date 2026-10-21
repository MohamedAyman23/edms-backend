package com.almanara.edms.shipment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.selection.ShipmentGenerationAccess;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.document.type.DocumentTypeReadiness.Readiness;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.dto.ShipmentDefaultDetail;
import com.almanara.edms.document.type.dto.ShipmentDefaultSummary;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.shipment.dto.EffectiveSelection;
import com.almanara.edms.shipment.dto.ShipmentDocumentSelectionResponse;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.entity.ShipmentDocumentSelection;
import com.almanara.edms.shipment.repository.ShipmentDocumentSelectionRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService.Caller;

/**
 * Spec 011 SEL (T009): the saved per-shipment document-type selection. {@code GET} shows the saved rows ({@code
 * SAVED}) or the current defaults ({@code DEFAULTS}) without persisting anything; {@code PUT} stores a copy by set
 * difference under the shipment row lock; {@code DELETE} returns to the defaults; reason codes are only for a caller
 * who also holds {@code DOCUMENT_TYPE_READ}; a bulk request only ever reads the selection.
 */
class ShipmentDocumentSelectionServiceTest {

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final ShipmentDocumentSelectionRepository selections = mock(ShipmentDocumentSelectionRepository.class);
    private final DocumentTypeRepository types = mock(DocumentTypeRepository.class);
    private final DocumentTypeReadiness readiness = mock(DocumentTypeReadiness.class);
    private final ShipmentGenerationAccess generationAccess = mock(ShipmentGenerationAccess.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final ShipmentDocumentSelectionService service = new ShipmentDocumentSelectionService(shipments,
            selections, types, readiness, generationAccess, audit);

    private static final Caller FULL = new Caller(true, true);
    private static final Caller READER = new Caller(false, true);
    private static final Caller NO_GENERATE = new Caller(true, false);

    private final UUID shipmentId = UUID.randomUUID();
    private Shipment shipment;
    private DocumentType invoice;
    private DocumentType packing;
    private DocumentType origin;

    @BeforeEach
    void activeShipmentAndTypes() {
        shipment = new Shipment();
        shipment.setId(shipmentId);
        invoice = type("INV", "Invoice", true);
        packing = type("PL", "Packing list", true);
        origin = type("COO", "Certificate of origin", true);
        when(shipments.findById(shipmentId)).thenReturn(Optional.of(shipment));
        when(shipments.findByIdForUpdate(shipmentId)).thenReturn(Optional.of(shipment));
        when(selections.findByShipmentId(shipmentId)).thenReturn(List.of());
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of());
        when(generationAccess.missingReadAuthorities(shipmentId)).thenReturn(List.of());
        when(readiness.assess(anyCollection())).thenAnswer(call -> {
            Map<UUID, Readiness> result = new HashMap<>();
            for (Object o : (java.util.Collection<?>) call.getArgument(0)) {
                DocumentType t = (DocumentType) o;
                result.put(t.getId(), t.isActive()
                        ? new Readiness(true, null, List.of("PDF"))
                        : new Readiness(false, DocumentTypeReadiness.REASON_TYPE_INACTIVE, List.of("PDF")));
            }
            return result;
        });
    }

    // ---- GET ----

    @Test
    void withoutSavedRowsTheCurrentDefaultsAreShownAndNothingIsPersisted() {
        invoice.setShipmentDefault(true);
        packing.setShipmentDefault(true);
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of(invoice, packing));

        ShipmentDocumentSelectionResponse response = service.get(shipmentId, FULL);

        assertThat(response.source()).isEqualTo("DEFAULTS");
        assertThat(response.documentTypes()).extracting(v -> v.code()).containsExactly("INV", "PL");
        verify(selections, never()).save(any());
        verify(selections, never()).saveAll(any());
        verify(selections, never()).delete(any(ShipmentDocumentSelection.class));
        verify(selections, never()).deleteAll(any());
        verify(shipments, never()).findByIdForUpdate(any());
    }

    @Test
    void savedRowsAreShownInCodeOrderAndLaterChangesToTheDefaultsDoNotAffectThem() {
        savedRows(packing, invoice);
        origin.setShipmentDefault(true);
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of(origin));

        ShipmentDocumentSelectionResponse response = service.get(shipmentId, FULL);

        assertThat(response.source()).isEqualTo("SAVED");
        assertThat(response.documentTypes()).extracting(v -> v.code()).containsExactly("INV", "PL");
        verify(types, never()).findByShipmentDefaultTrueOrderByCodeAsc();
    }

    @Test
    void aDeactivatedSavedTypeStaysSavedAndShowsNotReadyWithItsReason() {
        packing.setActive(false);
        savedRows(invoice, packing);

        ShipmentDocumentSelectionResponse response = service.get(shipmentId, FULL);

        assertThat(response.documentTypes()).hasSize(2);
        ShipmentDefaultDetail inactive = (ShipmentDefaultDetail) response.documentTypes().get(1);
        assertThat(inactive.code()).isEqualTo("PL");
        assertThat(inactive.ready()).isFalse();
        assertThat(inactive.reason()).isEqualTo("TYPE_INACTIVE");
        verify(selections, never()).deleteAll(any());
        verify(selections, never()).delete(any(ShipmentDocumentSelection.class));
    }

    @Test
    void theReasonCodeIsOnlyForACallerWhoAlsoHoldsDocumentTypeRead() {
        packing.setActive(false);
        savedRows(invoice, packing);

        List<?> withoutRead = service.get(shipmentId, READER).documentTypes();

        assertThat(withoutRead).allSatisfy(v -> assertThat(v).isInstanceOf(ShipmentDefaultSummary.class));
        assertThat(((ShipmentDefaultSummary) withoutRead.get(1)).ready()).isFalse();
        assertThat(service.get(shipmentId, FULL).documentTypes())
                .allSatisfy(v -> assertThat(v).isInstanceOf(ShipmentDefaultDetail.class));
    }

    @Test
    void generationIsAllowedOnlyWhenDocumentGenerateIsHeldAndNoTableReadIsMissing() {
        ShipmentDocumentSelectionResponse open = service.get(shipmentId, READER);

        assertThat(open.generationAllowed()).isTrue();
        assertThat(open.missingAuthorities()).isEmpty();
    }

    @Test
    void aMissingTableReadAuthorityBlocksGenerationAndIsNamed() {
        when(generationAccess.missingReadAuthorities(shipmentId)).thenReturn(List.of("CUSTOMER_READ", "PORT_READ"));

        ShipmentDocumentSelectionResponse blocked = service.get(shipmentId, READER);

        assertThat(blocked.generationAllowed()).isFalse();
        assertThat(blocked.missingAuthorities()).containsExactly("CUSTOMER_READ", "PORT_READ");
    }

    @Test
    void aMissingDocumentGenerateBlocksGenerationEvenWhenEveryTableReadIsHeld() {
        ShipmentDocumentSelectionResponse blocked = service.get(shipmentId, NO_GENERATE);

        assertThat(blocked.generationAllowed()).isFalse();
        assertThat(blocked.missingAuthorities()).containsExactly("DOCUMENT_GENERATE");
    }

    @Test
    void missingAuthoritiesCombineTableReadsAndDocumentGenerateSortedAndNamesOnly() {
        when(generationAccess.missingReadAuthorities(shipmentId)).thenReturn(List.of("CUSTOMER_READ", "PORT_READ"));

        ShipmentDocumentSelectionResponse blocked = service.get(shipmentId, new Caller(false, false));

        assertThat(blocked.generationAllowed()).isFalse();
        assertThat(blocked.missingAuthorities()).containsExactly("CUSTOMER_READ", "DOCUMENT_GENERATE", "PORT_READ");
    }

    @Test
    void putReportsTheSameGenerationVerdictAsGet() {
        when(types.findAllById(any())).thenReturn(List.of(invoice));
        when(generationAccess.missingReadAuthorities(shipmentId)).thenReturn(List.of("COMPANY_READ"));

        ShipmentDocumentSelectionResponse response = service.replace(shipmentId, List.of(invoice.getId()), NO_GENERATE);

        assertThat(response.generationAllowed()).isFalse();
        assertThat(response.missingAuthorities()).containsExactly("COMPANY_READ", "DOCUMENT_GENERATE");
    }

    @Test
    void getOfAMissingOrInactiveShipmentIsNotFound() {
        when(shipments.findById(shipmentId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(shipmentId, FULL)).isInstanceOf(ResourceNotFoundException.class);

        shipment.setActive(false);
        when(shipments.findById(shipmentId)).thenReturn(Optional.of(shipment));
        assertThatThrownBy(() -> service.get(shipmentId, FULL)).isInstanceOf(ResourceNotFoundException.class);
    }

    // ---- PUT ----

    @Test
    void putStoresACopyOfTheRequestedTypes() {
        when(types.findAllById(any())).thenReturn(List.of(invoice, packing));

        ShipmentDocumentSelectionResponse response = service.replace(shipmentId,
                List.of(invoice.getId(), packing.getId()), FULL);

        List<ShipmentDocumentSelection> saved = savedRowsCaptured();
        assertThat(saved).extracting(row -> row.getDocumentType().getId())
                .containsExactlyInAnyOrder(invoice.getId(), packing.getId());
        assertThat(saved).allSatisfy(row -> assertThat(row.getShipment()).isSameAs(shipment));
        assertThat(response.source()).isEqualTo("SAVED");
        assertThat(response.documentTypes()).extracting(v -> v.code()).containsExactly("INV", "PL");
    }

    @Test
    void putLocksTheShipmentRowBeforeAnyWrite() {
        ShipmentDocumentSelection existing = row(invoice);
        when(selections.findByShipmentId(shipmentId)).thenReturn(List.of(existing));
        when(types.findAllById(any())).thenReturn(List.of(packing));

        service.replace(shipmentId, List.of(packing.getId()), FULL);

        InOrder order = inOrder(shipments, selections);
        order.verify(shipments).findByIdForUpdate(shipmentId);
        order.verify(selections).deleteAll(any());
        verify(shipments, never()).findById(any());
    }

    @Test
    void putDeletesOnlyRemovedTypesAndInsertsOnlyNewOnes() {
        ShipmentDocumentSelection keptRow = row(packing);
        ShipmentDocumentSelection removedRow = row(invoice);
        when(selections.findByShipmentId(shipmentId)).thenReturn(List.of(removedRow, keptRow));
        when(types.findAllById(any())).thenReturn(List.of(packing, origin));

        service.replace(shipmentId, List.of(packing.getId(), origin.getId()), FULL);

        ArgumentCaptor<Iterable<ShipmentDocumentSelection>> deleted = ArgumentCaptor.captor();
        verify(selections).deleteAll(deleted.capture());
        assertThat(deleted.getValue()).containsExactly(removedRow);
        assertThat(savedRowsCaptured()).extracting(r -> r.getDocumentType().getId()).containsExactly(origin.getId());
    }

    @Test
    void anUnchangedPutWritesAndAuditsNothing() {
        when(selections.findByShipmentId(shipmentId)).thenReturn(List.of(row(invoice), row(packing)));
        when(types.findAllById(any())).thenReturn(List.of(packing, invoice));

        service.replace(shipmentId, List.of(packing.getId(), invoice.getId()), FULL);

        verify(selections, never()).saveAll(any());
        verify(selections, never()).save(any());
        verify(selections, never()).deleteAll(any());
        verify(selections, never()).delete(any(ShipmentDocumentSelection.class));
        verify(audit, never()).logAction(anyString(), anyString(), anyString(), any(), any());
    }

    @Test
    void putAuditsTheBeforeAndAfterIds() {
        when(selections.findByShipmentId(shipmentId)).thenReturn(List.of(row(packing), row(invoice)));
        when(types.findAllById(any())).thenReturn(List.of(origin, invoice));

        service.replace(shipmentId, List.of(origin.getId(), invoice.getId()), FULL);

        verify(audit).logAction("ShipmentDocumentSelection", shipmentId.toString(), "SELECTION_UPDATE",
                Map.of("documentTypeIds", List.of(invoice.getId(), packing.getId())),
                Map.of("documentTypeIds", List.of(origin.getId(), invoice.getId())));
    }

    @Test
    void putNeverTouchesTheDefaults() {
        when(types.findAllById(any())).thenReturn(List.of(invoice));

        service.replace(shipmentId, List.of(invoice.getId()), FULL);

        verify(types, never()).saveAll(any());
        verify(types, never()).save(any());
        assertThat(invoice.isShipmentDefault()).isFalse();
    }

    @Test
    void putRejectsAnEmptyOrMissingList() {
        assertPutRejected(List.of());
        assertThatThrownBy(() -> service.replace(shipmentId, null, FULL)).isInstanceOf(BadRequestException.class);
    }

    @Test
    void putRejectsMoreThanFiftyTypes() {
        assertPutRejected(IntStream.range(0, 51).mapToObj(i -> UUID.randomUUID()).toList());
    }

    @Test
    void putRejectsDuplicateIds() {
        assertPutRejected(List.of(invoice.getId(), invoice.getId()));
    }

    @Test
    void putRejectsAnUnknownType() {
        when(types.findAllById(any())).thenReturn(List.of(invoice));

        assertPutRejected(List.of(invoice.getId(), UUID.randomUUID()));
    }

    @Test
    void putRejectsAnInactiveType() {
        packing.setActive(false);
        when(types.findAllById(any())).thenReturn(List.of(invoice, packing));

        assertPutRejected(List.of(invoice.getId(), packing.getId()));
    }

    @Test
    void putOfAMissingOrInactiveShipmentIsNotFoundAndWritesNothing() {
        when(shipments.findByIdForUpdate(shipmentId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.replace(shipmentId, List.of(invoice.getId()), FULL))
                .isInstanceOf(ResourceNotFoundException.class);

        shipment.setActive(false);
        when(shipments.findByIdForUpdate(shipmentId)).thenReturn(Optional.of(shipment));
        assertThatThrownBy(() -> service.replace(shipmentId, List.of(invoice.getId()), FULL))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(selections, never()).saveAll(any());
        verify(selections, never()).deleteAll(any());
        verify(audit, never()).logAction(anyString(), anyString(), anyString(), any(), any());
    }

    private void assertPutRejected(List<UUID> ids) {
        assertThatThrownBy(() -> service.replace(shipmentId, ids, FULL)).isInstanceOf(BadRequestException.class);
        verify(selections, never()).saveAll(any());
        verify(selections, never()).deleteAll(any());
        verify(audit, never()).logAction(anyString(), anyString(), anyString(), any(), any());
    }

    // ---- DELETE ----

    @Test
    void deleteLocksTheShipmentThenRemovesEverySavedRowAndAudits() {
        ShipmentDocumentSelection first = row(packing);
        ShipmentDocumentSelection second = row(invoice);
        when(selections.findByShipmentId(shipmentId)).thenReturn(List.of(first, second));

        service.reset(shipmentId);

        InOrder order = inOrder(shipments, selections);
        order.verify(shipments).findByIdForUpdate(shipmentId);
        ArgumentCaptor<Iterable<ShipmentDocumentSelection>> deleted = ArgumentCaptor.captor();
        order.verify(selections).deleteAll(deleted.capture());
        assertThat(deleted.getValue()).containsExactlyInAnyOrder(first, second);
        verify(audit).logAction("ShipmentDocumentSelection", shipmentId.toString(), "SELECTION_RESET",
                Map.of("documentTypeIds", List.of(invoice.getId(), packing.getId())),
                Map.of("documentTypeIds", List.of()));
    }

    @Test
    void deleteWithNothingSavedWritesAndAuditsNothing() {
        service.reset(shipmentId);

        verify(shipments).findByIdForUpdate(shipmentId);
        verify(selections, never()).deleteAll(any());
        verify(audit, never()).logAction(anyString(), anyString(), anyString(), any(), any());
    }

    @Test
    void deleteOfAMissingShipmentIsNotFound() {
        when(shipments.findByIdForUpdate(shipmentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.reset(shipmentId)).isInstanceOf(ResourceNotFoundException.class);
        verify(selections, never()).deleteAll(any());
    }

    @Test
    void afterAResetTheShipmentFollowsTheDefaultsAgain() {
        invoice.setShipmentDefault(true);
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of(invoice));
        when(selections.findByShipmentId(shipmentId)).thenReturn(List.of(row(packing)));
        service.reset(shipmentId);

        when(selections.findByShipmentId(shipmentId)).thenReturn(List.of());

        assertThat(service.get(shipmentId, FULL).source()).isEqualTo("DEFAULTS");
    }

    // ---- use by a bulk request ----

    @Test
    void effectiveTypesReturnsTheSavedSelectionInCodeOrderAsIdsOnly() {
        savedRows(packing, invoice);
        invoice.setShipmentDefault(false);
        origin.setShipmentDefault(true);
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of(origin));

        EffectiveSelection effective = service.effectiveTypes(shipmentId);

        assertThat(effective.source()).isEqualTo("SAVED");
        assertThat(effective.documentTypeIds()).containsExactly(invoice.getId(), packing.getId());
        verify(types, never()).findByShipmentDefaultTrueOrderByCodeAsc();
    }

    @Test
    void effectiveTypesFallsBackToTheFlaggedDefaultsWhenNothingIsSaved() {
        invoice.setShipmentDefault(true);
        origin.setShipmentDefault(true);
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of(origin, invoice));

        EffectiveSelection effective = service.effectiveTypes(shipmentId);

        assertThat(effective.source()).isEqualTo("DEFAULTS");
        assertThat(effective.documentTypeIds()).containsExactly(origin.getId(), invoice.getId());
    }

    @Test
    void effectiveTypesIsEmptyWhenNeitherASelectionNorDefaultsExistAndLeavesTheRejectionToTheCaller() {
        EffectiveSelection effective = service.effectiveTypes(shipmentId);

        assertThat(effective.source()).isEqualTo("DEFAULTS");
        assertThat(effective.documentTypeIds()).isEmpty();
    }

    @Test
    void effectiveTypesKeepsInactiveTypesSoABulkRequestCanReportThemRejected() {
        packing.setActive(false);
        savedRows(packing);
        assertThat(service.effectiveTypes(shipmentId).documentTypeIds()).containsExactly(packing.getId());

        when(selections.findByShipmentId(shipmentId)).thenReturn(List.of());
        DocumentType staleDefault = type("OLD", "Deactivated default", false);
        staleDefault.setShipmentDefault(true);
        when(types.findByShipmentDefaultTrueOrderByCodeAsc()).thenReturn(List.of(staleDefault));
        assertThat(service.effectiveTypes(shipmentId).documentTypeIds()).containsExactly(staleDefault.getId());
    }

    @Test
    void effectiveTypesNeverLocksWritesAuditsAssessesReadinessOrRunsTheStrictCheck() {
        savedRows(packing, invoice);
        service.effectiveTypes(shipmentId);
        when(selections.findByShipmentId(shipmentId)).thenReturn(List.of());
        service.effectiveTypes(shipmentId);

        verify(selections, never()).save(any());
        verify(selections, never()).saveAll(any());
        verify(selections, never()).delete(any(ShipmentDocumentSelection.class));
        verify(selections, never()).deleteAll(any());
        verify(shipments, never()).findByIdForUpdate(any());
        verify(audit, never()).logAction(anyString(), anyString(), anyString(), any(), any());
        verify(readiness, never()).assess(anyCollection());
        verify(generationAccess, never()).missingReadAuthorities(any());
    }

    @Test
    void effectiveSelectionCarriesNoEntities() {
        assertThat(java.util.Arrays.stream(EffectiveSelection.class.getRecordComponents())
                .map(c -> c.getName() + ":" + c.getGenericType().getTypeName()))
                .containsExactly("source:java.lang.String",
                        "documentTypeIds:java.util.List<java.util.UUID>");
    }

    // ---- helpers ----

    private void savedRows(DocumentType... savedTypes) {
        List<ShipmentDocumentSelection> rows = new ArrayList<>();
        for (DocumentType t : savedTypes) {
            rows.add(row(t));
        }
        when(selections.findByShipmentId(shipmentId)).thenReturn(rows);
    }

    private ShipmentDocumentSelection row(DocumentType documentType) {
        ShipmentDocumentSelection row = new ShipmentDocumentSelection();
        row.setId(UUID.randomUUID());
        row.setShipment(shipment);
        row.setDocumentType(documentType);
        return row;
    }

    @SuppressWarnings("unchecked")
    private List<ShipmentDocumentSelection> savedRowsCaptured() {
        ArgumentCaptor<Iterable<ShipmentDocumentSelection>> saved = ArgumentCaptor.captor();
        verify(selections).saveAll(saved.capture());
        List<ShipmentDocumentSelection> rows = new ArrayList<>();
        saved.getValue().forEach(rows::add);
        return rows;
    }

    private static DocumentType type(String code, String name, boolean active) {
        DocumentType t = new DocumentType();
        t.setId(UUID.randomUUID());
        t.setCode(code);
        t.setName(name);
        t.setActive(active);
        return t;
    }
}
