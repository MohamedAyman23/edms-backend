package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.company.CompanyRepository;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.shipment.entity.Container;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;

/**
 * Spec 011 (T012): the tables a shipment contributes, asked for by shipment id. Same names as the document-based
 * method, a missing or inactive shipment is a 404, and the shipment is read without the documents graph.
 */
class DocumentDataResolverShipmentTableNamesByIdTest {

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final DocumentDataResolver resolver = new DocumentDataResolver(mock(DocumentSelectionRepository.class),
            shipments, mock(DataFetcherService.class), companies);

    private final UUID shipmentId = UUID.randomUUID();

    @Test
    void onlyTablesWithRowsAreNamedInTheResolversOrder() {
        Shipment shipment = shipment(true);
        Container container = mock(Container.class);
        when(container.getId()).thenReturn(UUID.randomUUID());
        when(shipment.getContainers()).thenReturn(List.of(container));
        Customer customer = mock(Customer.class);
        when(customer.getId()).thenReturn(UUID.randomUUID());
        when(shipment.getCustomer()).thenReturn(customer);
        when(companies.findByActiveTrue()).thenReturn(Optional.empty());
        when(shipments.findPlainById(shipmentId)).thenReturn(Optional.of(shipment));

        assertThat(resolver.shipmentTableNames(shipmentId)).containsExactly("shipments", "containers", "customers");
    }

    @Test
    void aMissingShipmentIsNotFound() {
        when(shipments.findPlainById(shipmentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.shipmentTableNames(shipmentId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void anInactiveShipmentIsNotFound() {
        Shipment inactive = shipment(false);
        when(shipments.findPlainById(shipmentId)).thenReturn(Optional.of(inactive));

        assertThatThrownBy(() -> resolver.shipmentTableNames(shipmentId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void theShipmentIsReadWithoutTheDocumentsGraph() {
        Shipment shipment = shipment(true);
        when(shipment.getContainers()).thenReturn(List.of());
        when(companies.findByActiveTrue()).thenReturn(Optional.empty());
        when(shipments.findPlainById(shipmentId)).thenReturn(Optional.of(shipment));

        resolver.shipmentTableNames(shipmentId);

        verify(shipments).findPlainById(shipmentId);
        verify(shipments, never()).findById(any());
        verify(shipment, never()).getDocuments();
    }

    private Shipment shipment(boolean active) {
        Shipment shipment = mock(Shipment.class);
        when(shipment.getId()).thenReturn(shipmentId);
        when(shipment.isActive()).thenReturn(active);
        return shipment;
    }
}
