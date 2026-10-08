package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.shipment.entity.Container;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;

@ExtendWith(MockitoExtension.class)
class DocumentDataResolverTest {

    @Mock DocumentSelectionRepository selectionRepository;
    @Mock ShipmentRepository shipmentRepository;
    @Mock DataFetcherService dataFetcherService;
    @Mock com.almanara.edms.company.CompanyRepository companyRepository;
    @InjectMocks DocumentDataResolver resolver;

    private final UUID docId = UUID.randomUUID();
    private GeneratedDocument doc;
    private Shipment shipment;

    @BeforeEach
    void setUp() {
        doc = new GeneratedDocument();
        doc.setId(docId);
        shipment = new Shipment();
        shipment.setId(UUID.randomUUID());
        Container container = new Container();
        container.setId(UUID.randomUUID());
        shipment.getContainers().add(container);
        lenient().when(shipmentRepository.findById(shipment.getId())).thenReturn(Optional.of(shipment));
        lenient().doReturn(Object.class).when(dataFetcherService).resolveEntityClass(any());
        lenient().when(dataFetcherService.getBasicFields(any())).thenReturn(List.of("id"));
        lenient().when(dataFetcherService.fetchData(any(), any(), any()))
                .thenAnswer(inv -> List.of(Map.of("id", "row")));
    }

    @Test
    void documentWithoutShipmentResolvesOnlyItsSelections() {
        List<TableData> picked = List.of(new TableData("customers", List.of(Map.of("name", "ACME"))));
        when(selectionRepository.findByGeneratedDocumentId(docId)).thenReturn(List.of());
        when(dataFetcherService.fetchTables(List.of())).thenReturn(picked);

        assertThat(resolver.resolve(doc)).isEqualTo(picked);
    }

    @Test
    void shipmentTablesAreAddedAndSelectionsTakePrecedence() {
        doc.setShipment(shipment);
        DocumentSelection selection = new DocumentSelection();
        selection.setTableName("Shipments");
        when(selectionRepository.findByGeneratedDocumentId(docId)).thenReturn(List.of(selection));
        TableData picked = new TableData("Shipments", List.of(Map.of("vessel", "PICKED")));
        when(dataFetcherService.fetchTables(List.of(selection))).thenReturn(List.of(picked));

        List<TableData> tables = resolver.resolve(doc);

        assertThat(tables).contains(picked);
        // the explicit selection wins; only the shipment's containers come from the FK
        assertThat(tables).extracting(TableData::tableName).containsExactly("Shipments", "containers");
    }
}
