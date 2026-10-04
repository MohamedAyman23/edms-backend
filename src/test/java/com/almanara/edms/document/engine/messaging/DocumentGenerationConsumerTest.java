package com.almanara.edms.document.engine.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.file.service.FileStorageService;

class DocumentGenerationConsumerTest {

    private final DocumentEngineService engine = mock(DocumentEngineService.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final DocumentGenerationConsumer consumer =
            new DocumentGenerationConsumer(engine, documents, storage);

    private final UUID docId = UUID.randomUUID();
    private final UUID signatureId = UUID.randomUUID();

    // D01 + D02: wantsPdf turns the request into a PDF export; the signature override is forwarded
    @Test
    void appliesPdfFlagAndSignatureOverride() {
        givenProcessingDocument();

        consumer.process(message("EXCEL", true, signatureId));

        verify(engine).validateBeforeGeneration(docId, "PDF");
        verify(engine).generateDocument(docId, "PDF", signatureId, "user");
    }

    @Test
    void keepsTemplateFormatWhenPdfNotRequested() {
        givenProcessingDocument();

        consumer.process(message("WORD", false, null));

        verify(engine).generateDocument(docId, "WORD", null, "user");
    }

    // C2: the existing-file shortcut only trusts server-generated keys with recorded file metadata
    @Test
    void doesNotShortcutForNonGeneratedKey() {
        GeneratedDocument doc = givenProcessingDocument();
        doc.setStorageKey("templates/originals/secret.xlsx");
        doc.setFileSize(10L);

        consumer.process(message("EXCEL", false, null));

        verify(storage, never()).fileExists(anyString());
        verify(documents, never()).updateStatus(any(), any(), any());
        verify(engine).generateDocument(docId, "EXCEL", null, "user");
    }

    @Test
    void doesNotShortcutWithoutFileSize() {
        GeneratedDocument doc = givenProcessingDocument();
        doc.setStorageKey("generated/pdf/Invoice_INV-1.pdf");

        consumer.process(message("EXCEL", false, null));

        verify(documents, never()).updateStatus(any(), any(), any());
        verify(engine).generateDocument(docId, "EXCEL", null, "user");
    }

    @Test
    void keepsShortcutForExistingGeneratedFile() {
        GeneratedDocument doc = givenProcessingDocument();
        doc.setStorageKey("generated/pdf/Invoice_INV-1.pdf");
        doc.setFileSize(10L);
        when(storage.fileExists("generated/pdf/Invoice_INV-1.pdf")).thenReturn(true);

        consumer.process(message("PDF", false, null));

        verify(documents).updateStatus(docId, GeneratedDocument.DocumentStatus.COMPLETED, "system");
        verify(engine, never()).generateDocument(any(), anyString(), any(), any());
    }

    // H1: a foreign signature is a permanent failure — FAILED, no retry (PermanentFailureException), no generation
    @Test
    void foreignSignatureFailsPermanentlyWithoutGenerating() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new IllegalArgumentException("Signature not found or not owned"))
                .when(engine).validateSignatureAccess(docId, signatureId, "user");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message("EXCEL", false, signatureId)))
                .isInstanceOf(com.almanara.edms.document.engine.exception.PermanentFailureException.class);

        verify(documents).updateStatus(docId, GeneratedDocument.DocumentStatus.FAILED, "system");
        verify(engine, never()).generateDocument(any(), anyString(), any(), any());
    }

    // H4: missing/inactive selected rows are a permanent failure — FAILED, no retry, no generation
    @Test
    void missingSelectedRowsFailPermanentlyInsteadOfRetrying() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new IllegalArgumentException("Selected rows are missing or inactive for table employees: 1"))
                .when(engine).validateBeforeGeneration(docId, "EXCEL");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message("EXCEL", false, null)))
                .isInstanceOf(com.almanara.edms.document.engine.exception.PermanentFailureException.class);

        verify(documents).updateStatus(docId, GeneratedDocument.DocumentStatus.FAILED, "system");
        verify(engine, never()).generateDocument(any(), anyString(), any(), any());
    }

    // H4 race: a row deleted after validation (seen by fetchData) is permanent — FAILED, no generic retry loop
    @Test
    void rowsMissingAtFetchTimeFailPermanently() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new com.almanara.edms.document.engine.exception.MissingSelectedRowsException(
                "Selected rows are missing or inactive for Employee: 1"))
                .when(engine).generateDocument(docId, "EXCEL", null, "user");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message("EXCEL", false, null)))
                .isInstanceOf(com.almanara.edms.document.engine.exception.PermanentFailureException.class);

        verify(documents).updateStatus(docId, GeneratedDocument.DocumentStatus.FAILED, "system");
    }

    // E8a: a template over a resource limit (unsafe ZIP, over-long/deep formula, too large to render) never succeeds
    @Test
    void aTemplateOverAResourceLimitFailsPermanently() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new com.almanara.edms.document.engine.exception.TemplateResourceLimitException(
                "Formula at S!B1 is nested deeper than 64 levels."))
                .when(engine).generateDocument(docId, "EXCEL", null, "user");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message("EXCEL", false, null)))
                .isInstanceOf(com.almanara.edms.document.engine.exception.PermanentFailureException.class)
                .hasMessageContaining("nested deeper");

        verify(documents).updateStatus(docId, GeneratedDocument.DocumentStatus.FAILED, "system");
    }

    // Transient / unrelated failures keep their retry behaviour: they propagate and nothing is marked FAILED
    @Test
    void otherGenerationFailuresStillPropagateAndAreNotMarkedFailed() {
        givenProcessingDocument();
        RuntimeException runtime = new RuntimeException("storage unavailable");
        IllegalArgumentException generic = new IllegalArgumentException("template mismatch");
        org.mockito.Mockito.doThrow(runtime).doThrow(generic).when(engine).generateDocument(docId, "EXCEL", null, "user");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message("EXCEL", false, null)))
                .isSameAs(runtime);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message("EXCEL", false, null)))
                .isSameAs(generic);

        verify(documents, never()).updateStatus(any(), any(), any());
    }

    private GeneratedDocument givenProcessingDocument() {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setStatus(GeneratedDocument.DocumentStatus.PROCESSING);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);
        return doc;
    }

    private DocumentGenerationMessage message(String format, boolean wantsPdf, UUID signature) {
        return new DocumentGenerationMessage(UUID.randomUUID(), UUID.randomUUID(), docId, format,
                "user", wantsPdf, signature);
    }
}
