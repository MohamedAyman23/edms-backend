package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.hr.employee.entity.Employee;

/** H4: generation-time validation rejects selections whose rows are missing or inactive. */
class DocumentEngineSelectionValidationTest {

    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentSelectionRepository selections = mock(DocumentSelectionRepository.class);
    private final DataFetcherService fetcher = mock(DataFetcherService.class);
    private final DocumentEngineService engine = new DocumentEngineService(mock(DocumentConversionService.class),
            mock(SignatureStamper.class), mock(SignatureService.class),
            mock(DocumentGenerationTransactionService.class), mock(ExcelTemplateRenderer.class),
            mock(FileStorageService.class), documents, selections, mock(WordFileTemplateRenderer.class), fetcher,
            new DocumentDataResolver(selections, mock(com.almanara.edms.shipment.repository.ShipmentRepository.class), fetcher, mock(com.almanara.edms.company.CompanyRepository.class)));

    private final UUID docId = UUID.randomUUID();
    private final UUID rowId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        TemplateVersion template = new TemplateVersion();
        template.setSourceType(TemplateVersion.SourceType.UPLOADED_EXCEL);
        template.setStorageKey("templates/excel/11111111-1111-1111-1111-111111111111/t_22222222-2222-2222-2222-222222222222.xlsx");
        GeneratedDocument doc = new GeneratedDocument();
        doc.setId(docId);
        doc.setStatus(GeneratedDocument.DocumentStatus.PROCESSING);
        doc.setTemplateVersion(template);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);
        when(selections.existsByGeneratedDocumentId(docId)).thenReturn(true);

        DocumentSelection selection = new DocumentSelection();
        selection.setTableName("employees");
        selection.setRowIds(List.of(rowId, rowId));
        selection.setFieldNames(List.of("firstName"));
        when(selections.findByGeneratedDocumentIdAndActiveTrue(docId)).thenReturn(List.of(selection));
        when(fetcher.resolveEntityClass("employees")).thenAnswer(inv -> Employee.class);
    }

    // H5: an already-stored template key outside the server-generated shape fails before any R2 access
    @Test
    void invalidStoredTemplateKeyIsRejectedByValidation() {
        for (String key : new String[] { "generated/pdf/Invoice_N1.pdf", "templates/excel/../../secret.xlsx", "x" }) {
            documents.getEntityOrThrow(docId).getTemplateVersion().setStorageKey(key);

            assertThatThrownBy(() -> engine.validateBeforeGeneration(docId, "EXCEL"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    // E1: a persisted selection over the row limit fails validation (permanent) before any fetch or render work
    @Test
    void anOversizedPersistedSelectionIsRejectedBeforeAnyRowLookup() {
        org.mockito.Mockito.doThrow(new IllegalArgumentException("Too many rows selected for employees: 6000"))
                .when(fetcher).requireWithinRowLimit(org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.eq("employees"));

        assertThatThrownBy(() -> engine.validateBeforeGeneration(docId, "EXCEL"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Too many rows");

        org.mockito.Mockito.verify(fetcher, org.mockito.Mockito.never()).countMissingRows(any(), any());
    }

    @Test
    void missingOrInactiveRowsAreRejectedAsIllegalArgument() {
        when(fetcher.countMissingRows(Employee.class, List.of(rowId, rowId))).thenReturn(1);

        assertThatThrownBy(() -> engine.validateBeforeGeneration(docId, "EXCEL"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Selected rows are missing or inactive for table employees: 1");
    }

    @Test
    void activeRowsPassValidationIncludingDuplicates() {
        when(fetcher.countMissingRows(any(), any())).thenReturn(0);

        assertThatCode(() -> engine.validateBeforeGeneration(docId, "EXCEL")).doesNotThrowAnyException();
    }

    /** NEW-1: a soft-deleted selection is no longer part of the document, so its rows are not checked. */
    @Test
    void aSoftDeletedSelectionIsNotValidated() {
        UUID goneRow = UUID.randomUUID();
        DocumentSelection deleted = new DocumentSelection();
        deleted.setTableName("employees");
        deleted.setRowIds(List.of(goneRow));
        deleted.setFieldNames(List.of("firstName"));
        deleted.setActive(false);
        DocumentSelection active = selections.findByGeneratedDocumentIdAndActiveTrue(docId).get(0);
        when(selections.findByGeneratedDocumentId(docId)).thenReturn(List.of(active, deleted));
        when(fetcher.countMissingRows(Employee.class, List.of(rowId, rowId))).thenReturn(0);
        when(fetcher.countMissingRows(Employee.class, List.of(goneRow))).thenReturn(1); // its row is gone too

        assertThatCode(() -> engine.validateBeforeGeneration(docId, "EXCEL")).doesNotThrowAnyException();
    }

    // ------------------------------------------------------------ DE-13: format against the uploaded template type

    private void givenTemplate(TemplateVersion.SourceType sourceType) {
        documents.getEntityOrThrow(docId).getTemplateVersion().setSourceType(sourceType);
        when(fetcher.countMissingRows(any(), any())).thenReturn(0);
    }

    @Test
    void excelRequestedFromAnUploadedWordTemplateIsRejectedBeforeAnyDataIsRead() {
        givenTemplate(TemplateVersion.SourceType.UPLOADED_WORD);

        assertThatThrownBy(() -> engine.validateBeforeGeneration(docId, "EXCEL"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("EXCEL was requested");
        org.mockito.Mockito.verifyNoInteractions(selections, fetcher);
    }

    @Test
    void wordRequestedFromAnUploadedExcelTemplateIsRejectedBeforeAnyDataIsRead() {
        givenTemplate(TemplateVersion.SourceType.UPLOADED_EXCEL);

        assertThatThrownBy(() -> engine.validateBeforeGeneration(docId, "WORD"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("WORD was requested");
        org.mockito.Mockito.verifyNoInteractions(selections, fetcher);
    }

    @Test
    void pdfAndTheMatchingNativeFormatAreAcceptedForBothTemplateTypes() {
        givenTemplate(TemplateVersion.SourceType.UPLOADED_EXCEL);
        assertThatCode(() -> engine.validateBeforeGeneration(docId, "PDF")).doesNotThrowAnyException();
        assertThatCode(() -> engine.validateBeforeGeneration(docId, "EXCEL")).doesNotThrowAnyException();

        givenTemplate(TemplateVersion.SourceType.UPLOADED_WORD);
        assertThatCode(() -> engine.validateBeforeGeneration(docId, "PDF")).doesNotThrowAnyException();
        assertThatCode(() -> engine.validateBeforeGeneration(docId, "WORD")).doesNotThrowAnyException();
    }

    // BR-004 / spec 009 FR-011: an unsynced document renders from its snapshot, so its (deleted) source rows do not matter
    @Test
    void anUnsyncedDocumentWithASnapshotIsValidWhoseSelectedRowsNoLongerExist() {
        GeneratedDocument doc = documents.getEntityOrThrow(docId);
        doc.setSynced(false);
        doc.setDataSnapshot(List.of(new com.almanara.edms.document.engine.dto.TableData("employees",
                List.of(java.util.Map.of("firstName", "Frozen")))));
        org.mockito.Mockito.when(fetcher.countMissingRows(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenReturn(2);

        org.assertj.core.api.Assertions.assertThatCode(() -> engine.validateBeforeGeneration(docId, "EXCEL"))
                .doesNotThrowAnyException();

        org.mockito.Mockito.verify(fetcher, org.mockito.Mockito.never()).countMissingRows(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void anUnsyncedDocumentWithoutASnapshotIsStillRejected() {
        GeneratedDocument doc = documents.getEntityOrThrow(docId);
        doc.setSynced(false);
        doc.setDataSnapshot(null);

        assertThatThrownBy(() -> engine.validateBeforeGeneration(docId, "EXCEL"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aSyncedDocumentStillNeedsItsSelectedRows() {
        org.mockito.Mockito.when(fetcher.countMissingRows(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenReturn(1);

        assertThatThrownBy(() -> engine.validateBeforeGeneration(docId, "EXCEL"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("missing or inactive");
    }
}
