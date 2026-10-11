package com.almanara.edms.document.engine.service;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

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

/** The previous object of a requeued document is deleted only after its replacement is stored and persisted. */
class DocumentEngineReplacedFileTest {

    private static final String NEW_KEY = "generated/excel/Invoice_N1_5c1f6a52-2222-4222-8222-222222222222.xlsx";
    private static final String OLD_KEY = "generated/excel/inv/INV-1_5c1f6a52-1111-4111-8111-111111111111.xlsx";

    private final DocumentGenerationTransactionService tx = mock(DocumentGenerationTransactionService.class);
    private final ExcelTemplateRenderer excelRenderer = mock(ExcelTemplateRenderer.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentEngineService engine = new DocumentEngineService(mock(DocumentConversionService.class),
            mock(SignatureStamper.class), mock(SignatureService.class), tx, excelRenderer, storage, documents,
            mock(DocumentSelectionRepository.class), mock(WordFileTemplateRenderer.class),
            mock(DataFetcherService.class), mock(DocumentDataResolver.class));

    private final UUID docId = UUID.randomUUID();
    private GeneratedDocument doc;

    @BeforeEach
    void setUp() throws Exception {
        TemplateVersion template = new TemplateVersion();
        template.setSourceType(TemplateVersion.SourceType.UPLOADED_EXCEL);
        template.setStorageKey("templates/excel/11111111-1111-1111-1111-111111111111/t_22222222-2222-2222-2222-222222222222.xlsx");
        doc = new GeneratedDocument();
        doc.setTemplateVersion(template);
        doc.setStorageKey(OLD_KEY);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);

        RenderedDocument rendered = mock(RenderedDocument.class, RETURNS_DEEP_STUBS);
        when(rendered.context().documentTypeName()).thenReturn("Invoice");
        when(rendered.context().documentNumber()).thenReturn("N1");
        when(tx.loadAndRender(any(), any(DocumentFormat.class))).thenReturn(rendered);
        when(excelRenderer.render(anyString(), any())).thenReturn(new byte[] { 1 });
        when(storage.uploadFile(any(byte[].class), anyString(), anyString(), anyString())).thenReturn(
                new FileUploadResponse("Invoice_N1.xlsx", NEW_KEY, null, "x", 1L, "ok"));
        when(tx.persistGeneratedFile(any(), anyInt(), any(), anyString())).thenReturn(mock(GeneratedDocumentResponse.class));
    }

    // ------------------------------------------------------------ deleted after success

    @Test
    void thePreviousObjectIsDeletedOnlyAfterTheNewOneIsUploadedAndPersisted() {
        engine.generateDocument(docId, "EXCEL", null, "alice");

        InOrder order = inOrder(storage, tx);
        order.verify(storage).uploadFile(any(byte[].class), anyString(), anyString(), anyString());
        order.verify(tx).persistGeneratedFile(any(), anyInt(), any(), anyString());
        order.verify(storage).deleteFile(OLD_KEY);
        verify(storage, times(1)).deleteFile(anyString());
    }

    // ------------------------------------------------------------ never deleted

    @Test
    void anUnchangedKeyIsNeverDeleted() {
        doc.setStorageKey(NEW_KEY); // a document already pointing at the new key keeps it

        engine.generateDocument(docId, "EXCEL", null, "alice");

        verify(storage, never()).deleteFile(anyString());
    }

    @Test
    void aFirstGenerationAndNonGeneratedKeysAreNeverDeleted() {
        for (String key : new String[] { "documents/pending/N1.xlsx", null, "templates/originals/x/a.xlsx",
                "signatures/a.png", "generated/excel/../../secret.xlsx" }) {
            doc.setStorageKey(key);

            engine.generateDocument(docId, "EXCEL", null, "alice");
        }

        verify(storage, never()).deleteFile(anyString());
    }

    @Test
    void aFailedUploadKeepsThePreviousObject() {
        doThrow(new IllegalStateException("R2 unavailable")).when(storage).uploadFile(any(byte[].class), anyString(),
                anyString(), anyString());

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice"))
                .isInstanceOf(IllegalStateException.class);

        verify(storage, never()).deleteFile(anyString());
        verify(tx, never()).persistGeneratedFile(any(), anyInt(), any(), anyString());
    }

    @Test
    void aFailedPersistKeepsThePreviousObjectAndDiscardsOnlyTheNewUpload() {
        when(tx.persistGeneratedFile(any(), anyInt(), any(), anyString())).thenThrow(new IllegalStateException("db down"));
        when(tx.currentDocument(docId))
                .thenReturn(new DocumentGenerationTransactionService.CurrentDocument(true, OLD_KEY));

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice"))
                .isInstanceOf(IllegalStateException.class);

        verify(storage).deleteFile(NEW_KEY);
        verify(storage, never()).deleteFile(OLD_KEY);
    }

    @Test
    void aRenderFailureKeepsThePreviousObject() throws Exception {
        when(excelRenderer.render(anyString(), any())).thenThrow(new IllegalArgumentException("bad template"));

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice"))
                .isInstanceOf(IllegalArgumentException.class);

        verify(storage, never()).uploadFile(any(byte[].class), anyString(), anyString(), anyString());
        verify(storage, never()).deleteFile(anyString());
    }

    // ------------------------------------------------------------ best effort

    @Test
    void aFailureToDeleteTheOldObjectDoesNotFailAnAlreadyPersistedGeneration() {
        doThrow(new RuntimeException("R2 delete failed")).when(storage).deleteFile(OLD_KEY);

        GeneratedDocumentResponse response = engine.generateDocument(docId, "EXCEL", null, "alice");

        assertThat(response).isNotNull();
        verify(storage).deleteFile(OLD_KEY);
    }
}
