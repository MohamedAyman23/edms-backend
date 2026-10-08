package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.document.generated.GeneratedDocumentMapper;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.finance.document.service.FinancialDocumentService;
import com.almanara.edms.hr.employee.entity.Employee;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaQuery;

/** H2: fetched row values (and ids/field names) must not reach INFO logs; table name and row count may. */
class DocumentDataLoggingTest {

    private static final String SECRET = "SECRET-SALARY-98765";

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger fetcherLog = (Logger) LoggerFactory.getLogger(DataFetcherService.class);
    private final Logger txLog = (Logger) LoggerFactory.getLogger(DocumentGenerationTransactionService.class);
    private Level fetcherLevel;
    private Level txLevel;

    @BeforeEach
    void attach() {
        appender.start();
        fetcherLevel = fetcherLog.getLevel();
        txLevel = txLog.getLevel();
        fetcherLog.setLevel(Level.INFO);
        txLog.setLevel(Level.INFO);
        fetcherLog.addAppender(appender);
        txLog.addAppender(appender);
    }

    @AfterEach
    void detach() {
        fetcherLog.detachAppender(appender);
        txLog.detachAppender(appender);
        fetcherLog.setLevel(fetcherLevel);
        txLog.setLevel(txLevel);
    }

    private List<String> infoMessages() {
        return appender.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.INFO))
                .map(ILoggingEvent::getFormattedMessage).toList();
    }

    @SuppressWarnings("unchecked")
    @Test
    void fetchDataLogsRowCountButNoValuesIdsOrFieldNamesAtInfo() {
        UUID rowIdRef = UUID.randomUUID();
        EntityManager em = mock(EntityManager.class, RETURNS_DEEP_STUBS);
        when(em.createQuery(any(CriteriaQuery.class)).getResultList())
                .thenReturn(List.<Object[]>of(new Object[] { rowIdRef, SECRET }));
        DataFetcherService fetcher = new DataFetcherService();
        ReflectionTestUtils.setField(fetcher, "entityManager", em);
        UUID rowId = rowIdRef;

        List<Map<String, Object>> rows = fetcher.fetchData(Employee.class, List.of(rowId), List.of("baseSalary"));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("baseSalary", SECRET); // the data itself is still returned
        List<String> info = infoMessages();
        assertThat(info).anyMatch(m -> m.contains("Employee") && m.contains("1 rows"));
        assertThat(String.join("\n", info)).doesNotContain(SECRET).doesNotContain("baseSalary")
                .doesNotContain(rowId.toString());
    }

    @Test
    void loadAndRenderLogsTableNameAndRowCountButNoValues() {
        GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
        DocumentSelectionRepository selections = mock(DocumentSelectionRepository.class);
        DataFetcherService fetcher = mock(DataFetcherService.class);
        DocumentGenerationTransactionService tx = new DocumentGenerationTransactionService(documents, selections,
                fetcher, mock(GeneratedDocumentMapper.class), mock(FinancialDocumentService.class),
                new DocumentDataResolver(selections, mock(com.almanara.edms.shipment.repository.ShipmentRepository.class), fetcher, mock(com.almanara.edms.company.CompanyRepository.class)));

        UUID docId = UUID.randomUUID();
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
        selection.setTableName("employees");
        selection.setRowIds(List.of(UUID.randomUUID()));
        selection.setFieldNames(List.of("baseSalary"));
        when(selections.findByGeneratedDocumentIdAndActiveTrue(docId)).thenReturn(List.of(selection));
        when(fetcher.resolveEntityClass("employees")).thenAnswer(inv -> Employee.class);
        when(fetcher.fetchData(any(), any(), any())).thenReturn(List.of(Map.of("baseSalary", SECRET)));

        tx.loadAndRender(docId, com.almanara.edms.document.engine.dto.DocumentFormat.EXCEL);

        List<String> info = infoMessages();
        assertThat(info).anyMatch(m -> m.contains("employees") && m.contains("1 rows"));
        assertThat(String.join("\n", info)).doesNotContain(SECRET).doesNotContain("baseSalary");
    }
}
