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
import org.mockito.quality.Strictness;
import org.mockito.junit.jupiter.MockitoSettings;

import com.almanara.edms.company.CompanyRepository;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.shipment.entity.Container;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DocumentDataResolverTest {

    @Mock DocumentSelectionRepository selectionRepository;
    @Mock ShipmentRepository shipmentRepository;
    @Mock DataFetcherService dataFetcherService;
    @Mock CompanyRepository companyRepository;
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
        lenient().when(companyRepository.findByActiveTrue()).thenReturn(Optional.empty());
        lenient().doReturn(Object.class).when(dataFetcherService).resolveEntityClass(any());
        lenient().when(dataFetcherService.getBasicFields(any())).thenReturn(List.of("id"));
        lenient().when(dataFetcherService.fetchData(any(), any(), any()))
                .thenAnswer(inv -> List.of(Map.of("id", "row")));
    }

    private DocumentSelection selection(String table) {
        DocumentSelection selection = new DocumentSelection();
        selection.setTableName(table);
        selection.setRowIds(List.of(UUID.randomUUID()));
        selection.setFieldNames(List.of("name"));
        return selection;
    }

    @Test
    void documentWithoutShipmentResolvesOnlyItsSelections() {
        when(selectionRepository.findByGeneratedDocumentIdAndActiveTrue(docId)).thenReturn(List.of(selection("customers")));

        assertThat(resolver.resolve(doc)).extracting(TableData::tableName).containsExactly("customers");
    }

    @Test
    void shipmentTablesAreAddedAndSelectionsTakePrecedence() {
        doc.setShipment(shipment);
        when(selectionRepository.findByGeneratedDocumentIdAndActiveTrue(docId)).thenReturn(List.of(selection("Shipments")));

        List<TableData> tables = resolver.resolve(doc);

        // the explicit selection wins; only the shipment's containers come from the FK
        assertThat(tables).extracting(TableData::tableName).containsExactly("Shipments", "containers");
    }
}
