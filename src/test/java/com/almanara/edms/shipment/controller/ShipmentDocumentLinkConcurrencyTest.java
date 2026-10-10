package com.almanara.edms.shipment.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.almanara.edms.document.generated.GeneratedDocumentController;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.ShipmentDocumentLink;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.dto.ShipmentRequest;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.service.ShipmentService;

/**
 * BR-006 follow-up: a concurrent change (optimistic lock) in a shipment-document link path is a 409
 * ({@link IllegalStateException} in this API), only on those paths; unrelated endpoints keep their behavior. A FAILED
 * document is refused with a pointer to the normal workflow, never moved automatically.
 */
class ShipmentDocumentLinkConcurrencyTest {

    private static final ObjectOptimisticLockingFailureException LOCK = new ObjectOptimisticLockingFailureException(
            GeneratedDocument.class, UUID.randomUUID());

    private final ShipmentService shipments = mock(ShipmentService.class);
    private final ShipmentController shipmentController = new ShipmentController(shipments);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final GeneratedDocumentController documentController = new GeneratedDocumentController(documents,
            mock(FileStorageService.class), mock(DocumentDataAccess.class));
    private final UUID id = UUID.randomUUID();

    @Test
    void attachAndDetachReportAConcurrentChangeAs409() {
        doThrow(LOCK).when(shipments).addDocument(id, id);
        doThrow(LOCK).when(shipments).removeDocument(id, id);

        assertThatThrownBy(() -> shipmentController.addDocument(id, id)).isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThatThrownBy(() -> shipmentController.removeDocument(id, id)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shipmentCreateAndUpdateWithDocumentIdsReportAConcurrentChangeAs409() {
        when(shipments.create(any())).thenThrow(LOCK);
        when(shipments.update(any(), any())).thenThrow(LOCK);

        assertThatThrownBy(() -> shipmentController.create(shipmentRequest(List.of(id))))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> shipmentController.update(id, shipmentRequest(List.of())))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shipmentCreateAndUpdateWithoutDocumentIdsAreNotRemapped() {
        when(shipments.create(any())).thenThrow(LOCK);
        when(shipments.update(any(), any())).thenThrow(LOCK);

        assertThatThrownBy(() -> shipmentController.create(shipmentRequest(null)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThatThrownBy(() -> shipmentController.update(id, shipmentRequest(null)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void documentCreateAndUpdateWithAShipmentReportAConcurrentChangeAs409ButNotWithout() {
        when(documents.create(any())).thenThrow(LOCK);
        when(documents.update(any(), any())).thenThrow(LOCK);
        when(documents.findById(id)).thenReturn(mock(GeneratedDocumentResponse.class)); // current link: none

        assertThatThrownBy(() -> documentController.create(documentRequest(UUID.randomUUID())))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> documentController.update(id, documentRequest(UUID.randomUUID())))
                .isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> documentController.create(documentRequest(null)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThatThrownBy(() -> documentController.update(id, documentRequest(null)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void otherFailuresAreNotRemapped() {
        IllegalArgumentException other = new IllegalArgumentException("x");

        assertThatThrownBy(() -> ShipmentDocumentLink.conflictOnConcurrentChange(() -> {
            throw other;
        })).isSameAs(other);
        assertThat(ShipmentDocumentLink.conflictOnConcurrentChange(() -> "ok")).isEqualTo("ok");
    }

    @Test
    void aFailedDocumentMustReturnToDraftFirst() {
        GeneratedDocument failed = new GeneratedDocument();
        failed.setDocumentNumber("DOC-F");
        failed.setStatus(GeneratedDocument.DocumentStatus.FAILED);
        failed.setSynced(true);
        Shipment shipment = new Shipment();
        shipment.setId(id);

        assertThatThrownBy(() -> ShipmentDocumentLink.attach(failed, shipment))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("return it to DRAFT");

        assertThat(failed.getShipment()).isNull();
        assertThat(failed.getStatus()).isEqualTo(GeneratedDocument.DocumentStatus.FAILED); // not auto-transitioned
    }

    private static ShipmentRequest shipmentRequest(List<UUID> documentIds) {
        return new ShipmentRequest(null, UUID.randomUUID(), null, null, null, null, null, null, null, null, null,
                "MV Lock", null, null, null, null, null, null, null, null, null, documentIds);
    }

    private static GeneratedDocumentRequest documentRequest(UUID shipmentId) {
        return new GeneratedDocumentRequest(null, UUID.randomUUID(), null, null, null, null, null, "PDF", null,
                shipmentId);
    }
}
