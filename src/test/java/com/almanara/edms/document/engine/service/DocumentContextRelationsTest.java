package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.DocumentFormat;
import com.almanara.edms.document.engine.dto.RenderedDocument;
import com.almanara.edms.document.generated.GeneratedDocumentMapper;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.finance.document.service.FinancialDocumentService;
import com.almanara.edms.order.entity.Order;

/** M1a: how the document context is built: relation selections load their children, flat ones stay the plain fetch. */
class DocumentContextRelationsTest {

    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final DocumentSelectionRepository selections = mock(DocumentSelectionRepository.class);
    private final DataFetcherService fetcher = mock(DataFetcherService.class);
    private final DocumentGenerationTransactionService tx = new DocumentGenerationTransactionService(documents,
            selections, fetcher, mock(GeneratedDocumentMapper.class), mock(FinancialDocumentService.class),
            new DocumentDataResolver(selections, mock(com.almanara.edms.shipment.repository.ShipmentRepository.class), fetcher, mock(com.almanara.edms.company.CompanyRepository.class)));
    private final UUID docId = UUID.randomUUID();

    private void givenSelection(List<String> fieldNames) {
        DocumentType type = mock(DocumentType.class);
        when(type.getCode()).thenReturn("INV");
        when(type.getName()).thenReturn("Invoice");
        GeneratedDocument doc = new GeneratedDocument();
        doc.setId(docId);
        doc.setStatus(GeneratedDocument.DocumentStatus.DRAFT);
        doc.setDocumentNumber("N1");
        doc.setDocumentType(type);
        when(documents.findById(docId)).thenReturn(Optional.of(doc));

        DocumentSelection selection = new DocumentSelection();
        selection.setTableName("orders");
        selection.setRowIds(List.of(UUID.randomUUID()));
        selection.setFieldNames(fieldNames);
        when(selections.findByGeneratedDocumentIdAndActiveTrue(docId)).thenReturn(List.of(selection));
        when(fetcher.resolveEntityClass("orders")).thenAnswer(inv -> Order.class);
    }

    @Test
    void aSelectionWithRelationFieldsIsLoadedWithItsChildRows() {
        List<String> fields = List.of("orderNumber", "items.productName");
        givenSelection(fields);
        Map<String, Object> parent = new LinkedHashMap<>();
        parent.put("orderNumber", "O1");
        parent.put("@items", new ChildRows(List.of(Map.of("productName", "A"))));
        when(fetcher.fetchWithRelations(any(), any(), any(), any())).thenReturn(List.of(parent));

        RenderedDocument rendered = tx.loadAndRender(docId, DocumentFormat.EXCEL);

        var rows = rendered.context().tables().get(0).rows();
        assertThat(rows).containsExactly(parent);
        assertThat(ChildRows.of(rows.get(0), "items").rows()).hasSize(1);
        verify(fetcher).fetchWithRelations(org.mockito.ArgumentMatchers.eq("orders"),
                org.mockito.ArgumentMatchers.eq(Order.class), any(), org.mockito.ArgumentMatchers.eq(fields));
        verify(fetcher, never()).fetchData(any(), any(), any());
    }

    @Test
    void aFlatSelectionIsExactlyThePlainFetchAsBefore() {
        givenSelection(List.of("orderNumber", "status"));
        when(fetcher.fetchData(any(), any(), any())).thenReturn(List.of(Map.of("orderNumber", "O1", "status", "NEW")));

        RenderedDocument rendered = tx.loadAndRender(docId, DocumentFormat.EXCEL);

        assertThat(rendered.context().tables().get(0).rows()).containsExactly(
                Map.of("orderNumber", "O1", "status", "NEW"));
        verify(fetcher, never()).fetchWithRelations(any(), any(), any(), any());
    }

    /** NEW-1: a soft-deleted selection no longer feeds the document: only the current selections are loaded. */
    @Test
    void aSoftDeletedSelectionIsNotLoaded() {
        givenSelection(List.of("orderNumber"));
        DocumentSelection deleted = new DocumentSelection();
        deleted.setTableName("employees");
        deleted.setRowIds(List.of(UUID.randomUUID()));
        deleted.setFieldNames(List.of("firstName"));
        deleted.setActive(false);
        DocumentSelection current = selections.findByGeneratedDocumentIdAndActiveTrue(docId).get(0);
        when(selections.findByGeneratedDocumentId(docId)).thenReturn(List.of(current, deleted));
        when(fetcher.resolveEntityClass("employees")).thenAnswer(inv -> Object.class);
        when(fetcher.fetchData(any(), any(), any())).thenReturn(List.of(Map.of("orderNumber", "O1")));

        RenderedDocument rendered = tx.loadAndRender(docId, DocumentFormat.EXCEL);

        assertThat(rendered.context().tables()).extracting(t -> t.tableName()).containsExactly("orders");
        verify(fetcher, never()).fetchData(org.mockito.ArgumentMatchers.eq(Object.class), any(), any());
    }
}
