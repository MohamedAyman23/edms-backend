package com.almanara.edms.document.engine.service;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import com.almanara.edms.document.engine.dto.DocumentFormat;
import com.almanara.edms.document.engine.dto.RenderedDocument;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;

/** E6: native Excel output is always .xlsx, and LibreOffice is always told "xlsx", whatever the template's extension. */
class DocumentEngineExcelOutputTest {

    private static final String XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final DocumentGenerationTransactionService tx = mock(DocumentGenerationTransactionService.class);
    private final ExcelTemplateRenderer excelRenderer = mock(ExcelTemplateRenderer.class);
    private final DocumentConversionService conversion = mock(DocumentConversionService.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentEngineService engine = new DocumentEngineService(conversion, mock(SignatureStamper.class),
            mock(SignatureService.class), tx, excelRenderer, storage, documents,
            mock(DocumentSelectionRepository.class), mock(WordFileTemplateRenderer.class),
            mock(DataFetcherService.class), mock(DocumentDataResolver.class));

    private final UUID docId = UUID.randomUUID();
    private final TemplateVersion template = new TemplateVersion();

    @BeforeEach
    void setUp() throws Exception {
        template.setSourceType(TemplateVersion.SourceType.UPLOADED_EXCEL);
        GeneratedDocument doc = new GeneratedDocument();
        doc.setTemplateVersion(template);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);

        RenderedDocument rendered = mock(RenderedDocument.class, RETURNS_DEEP_STUBS);
        when(rendered.context().documentTypeName()).thenReturn("Invoice");
        when(rendered.context().documentNumber()).thenReturn("N1");
        when(tx.loadAndRender(any(), any(DocumentFormat.class))).thenReturn(rendered);
        when(excelRenderer.render(anyString(), any())).thenReturn(new byte[] { 1 });
        when(conversion.toPdf(any(), anyString())).thenReturn(new byte[] { 2 });
        when(storage.uploadFileWithKey(any(), anyString(), anyString())).thenReturn(
                new FileUploadResponse("x", "generated/excel/Invoice_N1.xlsx", null, "x", 1L, "ok"));
        when(tx.persistGeneratedFile(any(), anyInt(), any(), anyString())).thenReturn(mock(GeneratedDocumentResponse.class));
    }

    private void templateKey(String ext) {
        template.setStorageKey("templates/excel/11111111-1111-1111-1111-111111111111/t_22222222-2222-2222-2222-222222222222."
                + ext);
    }

    @ParameterizedTest
    @ValueSource(strings = { "xlsx", "xlsm", "xltx", "xltm" })
    void nativeExcelOutputIsAlwaysXlsx(String ext) {
        templateKey(ext);

        engine.generateDocument(docId, "EXCEL", null, "alice");

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(storage).uploadFileWithKey(any(), key.capture(), eq(XLSX_MIME));
        assertThat(key.getValue()).isEqualTo("generated/excel/Invoice_N1.xlsx");
        verify(tx).persistGeneratedFile(any(), anyInt(), any(), eq(XLSX_MIME));
    }

    @ParameterizedTest
    @ValueSource(strings = { "xlsx", "xlsm", "xltx", "xltm" })
    void pdfConversionIsAlwaysToldXlsx(String ext) {
        templateKey(ext);

        engine.generateDocument(docId, "PDF", null, "alice");

        verify(conversion).toPdf(any(), eq("xlsx"));
    }
}
