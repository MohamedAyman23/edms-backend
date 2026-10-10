package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.company.CompanyRepository;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;

/** BR-002: the names the authorization check requires are the tables the shipment link really contributes. */
class DocumentDataResolverShipmentTablesTest {

    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final DocumentDataResolver resolver = new DocumentDataResolver(mock(DocumentSelectionRepository.class),
            mock(ShipmentRepository.class), mock(DataFetcherService.class), companies);

    @Test
    void noShipmentMeansNoShipmentTables() {
        assertThat(resolver.shipmentTableNames(new GeneratedDocument())).isEmpty();
    }

    @Test
    void onlyTablesWithRowsAreNamed() {
        Shipment shipment = mock(Shipment.class);
        when(shipment.getId()).thenReturn(UUID.randomUUID());
        when(shipment.getContainers()).thenReturn(List.of());
        Customer customer = mock(Customer.class);
        when(customer.getId()).thenReturn(UUID.randomUUID());
        when(shipment.getCustomer()).thenReturn(customer);
        when(companies.findByActiveTrue()).thenReturn(Optional.empty());
        GeneratedDocument document = new GeneratedDocument();
        document.setShipment(shipment);

        assertThat(resolver.shipmentTableNames(document)).containsExactly("shipments", "customers");
    }
}
