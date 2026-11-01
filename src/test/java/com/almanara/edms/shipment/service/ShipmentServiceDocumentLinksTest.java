package com.almanara.edms.shipment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.consignee.ConsigneeRepository;
import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.freightforwarder.FreightForwarderRepository;
import com.almanara.edms.incoterm.IncotermRepository;
import com.almanara.edms.notifyparty.NotifyPartyRepository;
import com.almanara.edms.port.PortRepository;
import com.almanara.edms.shipment.dto.ShipmentRequest;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.mapper.ContainerMapper;
import com.almanara.edms.shipment.mapper.ShipmentMapper;
import com.almanara.edms.shipment.mapper.ShipmentMapperImpl;
import com.almanara.edms.containertype.ContainerTypeRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shippingline.ShippingLineRepository;
import com.almanara.edms.shippingterm.ShippingTermRepository;

/**
 * BR-006 / spec 009 FR-013 at service level: attach, detach, create and replace-all go through
 * {@code generated_documents.shipment_id} under the shipment row lock, with 404/409 rules and nothing else written.
 */
class ShipmentServiceDocumentLinksTest {

    private final ShipmentRepository repository = mock(ShipmentRepository.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private ShipmentService service;
    private UUID shipmentId;
    private Shipment shipment;

    @BeforeEach
    void setUp() {
        ShipmentMapper mapper = spy(new ShipmentMapperImpl(mock(ContainerMapper.class)));
        doReturn(null).when(mapper).toResponse(any());
        service = new ShipmentService(repository, mapper, mock(CustomerRepository.class),
                mock(ConsigneeRepository.class), mock(NotifyPartyRepository.class), mock(PortRepository.class),
                mock(IncotermRepository.class), mock(ShippingTermRepository.class),
                mock(ShippingLineRepository.class), mock(FreightForwarderRepository.class), documents,
                mock(ContainerService.class), mock(ContainerMapper.class), mock(SequenceNumberService.class),
                mock(ContainerTypeRepository.class), mock(GovernmentFileService.class));
        shipmentId = UUID.randomUUID();
        shipment = shipment(shipmentId);
        when(repository.findByIdForUpdate(shipmentId)).thenReturn(Optional.of(shipment));
        when(repository.findById(shipmentId)).thenReturn(Optional.of(shipment));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    // ------------------------------------------------------------ attach / detach

    @Test
    void attachLocksTheShipmentAndSetsTheDocumentsShipmentOnly() {
        GeneratedDocument doc = draft(null);
        when(documents.findById(doc.getId())).thenReturn(Optional.of(doc));

        service.addDocument(shipmentId, doc.getId());

        assertThat(doc.getShipment()).isSameAs(shipment);
        verify(repository).findByIdForUpdate(shipmentId);
        verify(documents).save(doc);
        assertThat(shipment.getDocuments()).isEmpty(); // the legacy collection is never written
    }

    @Test
    void attachingTheSameShipmentIsANoOpInAnyState() {
        GeneratedDocument doc = draft(shipment);
        doc.setStatus(GeneratedDocument.DocumentStatus.COMPLETED);
        doc.setSynced(false);
        when(documents.findById(doc.getId())).thenReturn(Optional.of(doc));

        service.addDocument(shipmentId, doc.getId());

        assertThat(doc.getShipment()).isSameAs(shipment);
    }

    @Test
    void attachingADocumentLinkedToAnotherShipmentIsAConflictAndNeverMoves() {
        Shipment other = shipment(UUID.randomUUID());
        GeneratedDocument doc = draft(other);
        when(documents.findById(doc.getId())).thenReturn(Optional.of(doc));

        assertThatThrownBy(() -> service.addDocument(shipmentId, doc.getId()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(doc.getShipment()).isSameAs(other);
        verify(documents, never()).save(any());
    }

    @Test
    void linkChangesNeedASyncedDraft() {
        GeneratedDocument unsynced = draft(null);
        unsynced.setSynced(false);
        GeneratedDocument approved = draft(null);
        approved.setStatus(GeneratedDocument.DocumentStatus.APPROVED);
        GeneratedDocument failed = draft(null);
        failed.setStatus(GeneratedDocument.DocumentStatus.FAILED);
        for (GeneratedDocument doc : List.of(unsynced, approved, failed)) {
            when(documents.findById(doc.getId())).thenReturn(Optional.of(doc));

            assertThatThrownBy(() -> service.addDocument(shipmentId, doc.getId()))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(doc.getShipment()).isNull();
        }

        GeneratedDocument linkedUnsynced = draft(shipment);
        linkedUnsynced.setSynced(false);
        when(documents.findById(linkedUnsynced.getId())).thenReturn(Optional.of(linkedUnsynced));
        assertThatThrownBy(() -> service.removeDocument(shipmentId, linkedUnsynced.getId()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(linkedUnsynced.getShipment()).isSameAs(shipment);
    }

    @Test
    void detachClearsTheLinkAndANonLinkedDocumentIs404() {
        GeneratedDocument linked = draft(shipment);
        GeneratedDocument elsewhere = draft(shipment(UUID.randomUUID()));
        GeneratedDocument unlinked = draft(null);
        for (GeneratedDocument doc : List.of(linked, elsewhere, unlinked)) {
            when(documents.findById(doc.getId())).thenReturn(Optional.of(doc));
        }

        service.removeDocument(shipmentId, linked.getId());
        assertThat(linked.getShipment()).isNull();

        assertThatThrownBy(() -> service.removeDocument(shipmentId, elsewhere.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.removeDocument(shipmentId, unlinked.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(elsewhere.getShipment()).isNotNull();
    }

    @Test
    void unknownOrInactiveDocumentsAre404() {
        GeneratedDocument inactive = draft(null);
        inactive.setActive(false);
        when(documents.findById(inactive.getId())).thenReturn(Optional.of(inactive));

        assertThatThrownBy(() -> service.addDocument(shipmentId, UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.addDocument(shipmentId, inactive.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.removeDocument(shipmentId, inactive.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ------------------------------------------------------------ replace-all (PUT) and create (POST)

    @Test
    void replaceAllAttachesListedDetachesOmittedAndKeepsTheRestUnderTheLock() {
        GeneratedDocument kept = draft(shipment);
        GeneratedDocument dropped = draft(shipment);
        GeneratedDocument added = draft(null);
        givenDocuments(kept, dropped, added);
        when(documents.findByShipmentIdAndActiveTrue(shipmentId)).thenReturn(List.of(kept, dropped));

        service.update(shipmentId, request(List.of(kept.getId(), added.getId())));

        assertThat(kept.getShipment()).isSameAs(shipment);
        assertThat(added.getShipment()).isSameAs(shipment);
        assertThat(dropped.getShipment()).isNull();
        verify(repository).findByIdForUpdate(shipmentId);
    }

    @Test
    void anEmptyListDetachesEveryActiveLinkedDocumentAndAnOmittedListChangesNothing() {
        GeneratedDocument linked = draft(shipment);
        givenDocuments(linked);
        when(documents.findByShipmentIdAndActiveTrue(shipmentId)).thenReturn(List.of(linked));

        service.update(shipmentId, request(null));
        assertThat(linked.getShipment()).isSameAs(shipment);
        verify(documents, never()).findByShipmentIdAndActiveTrue(any());
        verify(repository, never()).findByIdForUpdate(any());

        service.update(shipmentId, request(List.of()));
        assertThat(linked.getShipment()).isNull();
    }

    @Test
    void aReplaceAllWithAnInvalidAttachIsRejected() {
        GeneratedDocument taken = draft(shipment(UUID.randomUUID()));
        givenDocuments(taken);
        when(documents.findByShipmentIdAndActiveTrue(shipmentId)).thenReturn(List.of());

        assertThatThrownBy(() -> service.update(shipmentId, request(List.of(taken.getId()))))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.update(shipmentId, request(List.of(UUID.randomUUID()))))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void duplicateIdsInTheListAreHarmless() {
        GeneratedDocument doc = draft(null);
        givenDocuments(doc);
        when(documents.findByShipmentIdAndActiveTrue(shipmentId)).thenReturn(List.of());

        service.update(shipmentId, request(List.of(doc.getId(), doc.getId())));

        assertThat(doc.getShipment()).isSameAs(shipment);
    }

    @Test
    void createLinksTheListedDocumentsAndRejectsOnesLinkedElsewhere() {
        GeneratedDocument free = draft(null);
        GeneratedDocument taken = draft(shipment(UUID.randomUUID()));
        givenDocuments(free, taken);

        service.create(request(List.of(free.getId())));
        assertThat(free.getShipment()).isNotNull();

        assertThatThrownBy(() -> service.create(request(List.of(taken.getId()))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shipmentsWithoutDocumentsStayValid() {
        assertThat(shipment.getDocuments()).isEmpty();
        service.update(shipmentId, request(null));
        service.create(request(null));
    }

    // ------------------------------------------------------------ helpers

    private void givenDocuments(GeneratedDocument... docs) {
        for (GeneratedDocument doc : docs) {
            when(documents.findById(doc.getId())).thenReturn(Optional.of(doc));
        }
    }

    private static Shipment shipment(UUID id) {
        Shipment s = new Shipment();
        s.setId(id);
        s.setActive(true);
        s.setShipmentNumber("SHP-" + id.toString().substring(0, 6));
        return s;
    }

    private static GeneratedDocument draft(Shipment linkedTo) {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setId(UUID.randomUUID());
        doc.setActive(true);
        doc.setDocumentNumber("DOC-" + doc.getId().toString().substring(0, 6));
        doc.setStatus(GeneratedDocument.DocumentStatus.DRAFT);
        doc.setSynced(true);
        doc.setShipment(linkedTo);
        return doc;
    }

    private static ShipmentRequest request(List<UUID> documentIds) {
        return new ShipmentRequest(null, UUID.randomUUID(), null, null, null, null, null, null, null, null, null,
                "MV Link", null, null, null, null, null, null, null, null, null, documentIds);
    }
}
