package com.almanara.edms.finance.document.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.finance.document.dto.FinancialDocumentResponse;
import com.almanara.edms.finance.document.entity.FinancialDocument;
import com.almanara.edms.finance.document.mapper.FinancialDocumentMapper;
import com.almanara.edms.finance.document.repository.FinancialDocumentRepository;
import com.almanara.edms.finance.settings.service.FinanceSettingsService;
import com.almanara.edms.finance.summary.service.FinanceSummaryService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;

/** B6: recording a NEW financial document schedules one summary recalculation after commit. */
class FinancialDocumentSummaryRefreshTest {

    private final FinancialDocumentRepository repository = mock(FinancialDocumentRepository.class);
    private final FinancialDocumentMapper mapper = mock(FinancialDocumentMapper.class);
    private final GeneratedDocumentRepository generatedDocumentRepository = mock(GeneratedDocumentRepository.class);
    private final DocumentSelectionRepository selectionRepository = mock(DocumentSelectionRepository.class);
    private final FinanceSettingsService settings = mock(FinanceSettingsService.class);
    private final FinanceSummaryService summaryService = mock(FinanceSummaryService.class);
    private final UUID documentId = UUID.randomUUID();
    private FinancialDocumentService service;

    @BeforeEach
    void setUp() {
        TransactionSynchronizationManager.initSynchronization();
        service = new FinancialDocumentService(repository, mapper, generatedDocumentRepository, selectionRepository,
                settings, summaryService);

        EntityManager entityManager = mock(EntityManager.class);
        Query query = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getSingleResult())
                .thenReturn(new Object[] { new BigDecimal("100.00"), "USD", UUID.randomUUID(), "Acme", "ORD-1" });
        ReflectionTestUtils.setField(service, "entityManager", entityManager);

        when(settings.getBaseCurrency()).thenReturn("USD");
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(mapper.toResponse(any())).thenReturn(mock(FinancialDocumentResponse.class));
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void newRecordRegistersExactlyOneAfterCommitRecalculation() {
        givenDocumentOfType("COMMERCIAL_INVOICE");

        assertThat(service.recordFromGeneratedDocument(documentId)).isPresent();

        verify(repository).save(any(FinancialDocument.class));
        verify(summaryService, never()).recalculate(); // nothing before the commit
        List<TransactionSynchronization> registered = TransactionSynchronizationManager.getSynchronizations();
        assertThat(registered).hasSize(1);

        registered.forEach(TransactionSynchronization::afterCommit);

        verify(summaryService).recalculate();
    }

    @Test
    void idempotentRecordRegistersNothing() {
        FinancialDocument existing = new FinancialDocument();
        when(repository.findByDocumentId(documentId)).thenReturn(Optional.of(existing));

        assertThat(service.recordFromGeneratedDocument(documentId)).isPresent();

        assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
        verify(repository, never()).save(any());
        verify(summaryService, never()).recalculate();
    }

    @Test
    void nonFinancialDocumentRegistersNothing() {
        givenDocumentOfType("PACKING_LIST");

        assertThat(service.recordFromGeneratedDocument(documentId)).isEmpty();

        assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
        verify(summaryService, never()).recalculate();
    }

    /** v1: payroll is not a financial document, so a payslip is generated without any financial record. */
    @Test
    void payslipCreatesNoFinancialRecord() {
        givenDocumentOfType("PAYSLIP");

        assertThat(service.recordFromGeneratedDocument(documentId)).isEmpty();

        verify(repository, never()).save(any());
        verify(summaryService, never()).recalculate();
        assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
    }

    @Test
    void aFailingRecalculationNeverPropagatesOutOfTheCallback() {
        givenDocumentOfType("COMMERCIAL_INVOICE");
        when(summaryService.recalculate()).thenThrow(new IllegalStateException("boom"));

        service.recordFromGeneratedDocument(documentId);

        assertThatCode(() -> TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit)).doesNotThrowAnyException();
    }

    @Test
    void withoutAnActiveTransactionTheRecalculationRunsImmediately() {
        TransactionSynchronizationManager.clearSynchronization();
        givenDocumentOfType("COMMERCIAL_INVOICE");

        service.recordFromGeneratedDocument(documentId);

        verify(summaryService).recalculate();
    }

    private void givenDocumentOfType(String typeCode) {
        DocumentType type = new DocumentType();
        type.setCode(typeCode);
        GeneratedDocument document = new GeneratedDocument();
        document.setDocumentType(type);
        when(generatedDocumentRepository.findById(documentId)).thenReturn(Optional.of(document));

        DocumentSelection selection = new DocumentSelection();
        selection.setTableName("orders");
        selection.setRowIds(List.of(UUID.randomUUID()));
        when(selectionRepository.findByGeneratedDocumentIdAndActiveTrue(documentId)).thenReturn(List.of(selection));
    }
}
