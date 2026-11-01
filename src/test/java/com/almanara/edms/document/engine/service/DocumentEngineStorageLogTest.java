package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.almanara.edms.common.web.CapturedLogs;
import com.almanara.edms.document.engine.dto.DocumentFormat;
import com.almanara.edms.document.engine.dto.RenderedDocument;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.exception.StorageObjectNotFoundException;
import com.almanara.edms.file.service.FileStorageService;

/** F6: the generation logs name neither a storage key nor a message that may carry one. */
class DocumentEngineStorageLogTest {

    private static final String SECRET = "secret-KEY-123";
    private static final String NEW_KEY = "generated/excel/" + SECRET + "/Invoice_N1.xlsx";

    private final DocumentGenerationTransactionService tx = mock(DocumentGenerationTransactionService.class);
    private final ExcelTemplateRenderer excelRenderer = mock(ExcelTemplateRenderer.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final SignatureService signatureService = mock(SignatureService.class);
    private final DocumentEngineService engine = new DocumentEngineService(mock(DocumentConversionService.class),
            mock(SignatureStamper.class), signatureService, tx, excelRenderer, storage, documents,
            mock(DocumentSelectionRepository.class), mock(WordFileTemplateRenderer.class),
            mock(DataFetcherService.class), mock(DocumentDataResolver.class));

    private final UUID docId = UUID.randomUUID();

    @BeforeEach
    void setUp() throws Exception {
        TemplateVersion template = new TemplateVersion();
        template.setSourceType(TemplateVersion.SourceType.UPLOADED_EXCEL);
        template.setStorageKey("templates/excel/11111111-1111-1111-1111-111111111111/t_22222222-2222-2222-2222-222222222222.xlsx");
        GeneratedDocument doc = new GeneratedDocument();
        doc.setTemplateVersion(template);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);

        RenderedDocument rendered = mock(RenderedDocument.class, RETURNS_DEEP_STUBS);
        when(rendered.context().documentTypeName()).thenReturn("Invoice");
        when(rendered.context().documentNumber()).thenReturn("N1");
        when(tx.loadAndRender(any(), any(DocumentFormat.class))).thenReturn(rendered);
        when(excelRenderer.render(anyString(), any())).thenReturn(new byte[] { 1 });
        when(storage.uploadFile(any(byte[].class), anyString(), anyString(), anyString())).thenReturn(
                new FileUploadResponse("Invoice_N1.xlsx", NEW_KEY, null, "x", 1L, "ok"));
        when(tx.persistGeneratedFile(any(), anyInt(), any(), anyString()))
                .thenReturn(mock(GeneratedDocumentResponse.class));
    }

    @Test
    void aSuccessfulGenerationDoesNotLogTheStoredKey() {
        try (CapturedLogs logs = new CapturedLogs(DocumentEngineService.class)) {
            engine.generateDocument(docId, "EXCEL", null, "alice");

            assertThat(logs.text()).contains("Document generated successfully").doesNotContain(SECRET);
        }
    }

    @Test
    void aSignatureImageThatCannotBeDownloadedIsLoggedWithoutItsKey() {
        UUID signatureId = UUID.randomUUID();
        Signature signature = new Signature();
        signature.setId(signatureId);
        signature.setStorageKey("signatures/" + SECRET + ".png");
        when(signatureService.resolveForStamping(signatureId, "alice")).thenReturn(signature);
        when(storage.downloadFile(signature.getStorageKey())).thenReturn(null);

        try (CapturedLogs logs = new CapturedLogs(DocumentEngineService.class)) {
            engine.generateDocument(docId, "EXCEL", signatureId, "alice");

            assertThat(logs.text()).contains(signatureId.toString()).doesNotContain(SECRET);
        }
    }

    @Test
    void aFailedReReadAfterARejectedPersistLogsTheClassOnly() {
        when(tx.persistGeneratedFile(any(), anyInt(), any(), anyString()))
                .thenThrow(new IllegalStateException("db down"));
        when(tx.currentDocument(docId)).thenThrow(new RuntimeException("cannot read " + SECRET));

        try (CapturedLogs logs = new CapturedLogs(DocumentEngineService.class)) {
            try {
                engine.generateDocument(docId, "EXCEL", null, "alice");
            } catch (IllegalStateException expected) {
                // the persist failure is rethrown after the discard attempt
            }

            assertThat(logs.text()).contains("RuntimeException").doesNotContain(SECRET);
        }
    }

    @Test
    void anAsyncFailureNamingAStorageKeyIsLoggedByClassChainOnly() {
        when(documents.getEntityOrThrow(docId))
                .thenThrow(new StorageObjectNotFoundException("generated/" + SECRET + "/doc.pdf", null));

        try (CapturedLogs logs = new CapturedLogs(DocumentEngineService.class)) {
            engine.generateDocumentAsync(docId, "EXCEL");

            assertThat(logs.errorEvents()).hasSize(1);
            assertThat(logs.errorEvents().get(0).getThrowableProxy()).isNull();
            assertThat(logs.text()).contains("StorageObjectNotFoundException").doesNotContain(SECRET);
        }
    }

    @Test
    void anAsyncFailureWithoutStorageDetailKeepsItsStackTrace() {
        when(documents.getEntityOrThrow(docId)).thenThrow(new IllegalStateException("render exploded"));

        try (CapturedLogs logs = new CapturedLogs(DocumentEngineService.class)) {
            engine.generateDocumentAsync(docId, "EXCEL");

            assertThat(logs.text()).contains("render exploded").contains("DocumentEngineStorageLogTest");
        }
    }
}
