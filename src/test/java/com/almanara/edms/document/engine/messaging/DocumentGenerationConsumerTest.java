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

class DocumentGenerationConsumerTest {

    private final DocumentEngineService engine = mock(DocumentEngineService.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentGenerationConsumer consumer = new DocumentGenerationConsumer(engine, documents);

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

    // DE-15: there is no existing-file shortcut: whatever file the document points at, it is generated normally
    @Test
    void aNonGeneratedKeyIsGeneratedNormally() {
        GeneratedDocument doc = givenProcessingDocument();
        doc.setStorageKey("templates/originals/secret.xlsx");
        doc.setFileSize(10L);

        consumer.process(message("EXCEL", false, null));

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
    void aStaleGeneratedFileNeverCompletesTheDocumentWithoutGenerating() {
        GeneratedDocument doc = givenProcessingDocument();
        doc.setStorageKey("generated/pdf/Invoice_INV-1.pdf"); // a generated file exists in storage
        doc.setFileSize(10L);

        consumer.process(message("PDF", false, null));

        // the normal path runs (G1 guard, finance record, status) instead of a direct COMPLETED
        verify(engine).generateDocument(docId, "PDF", null, "user");
        verify(documents, never()).updateStatus(any(), any(), any());
    }

    // H1: a foreign signature is a permanent failure — FAILED, no retry (PermanentFailureException), no generation
    @Test
    void foreignSignatureFailsPermanentlyWithoutGenerating() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new IllegalArgumentException("Signature not found or not owned"))
                .when(engine).validateSignatureAccess(docId, signatureId, "user");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message("EXCEL", false, signatureId)))
                .isInstanceOf(com.almanara.edms.document.engine.exception.PermanentFailureException.class);

        verify(documents).markGenerationFailed(docId, "Signature not found or not owned");
        verify(documents, never()).updateStatus(any(), any(), any());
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

        verify(documents).markGenerationFailed(docId,
                "Selected rows are missing or inactive for table employees: 1");
        verify(documents, never()).updateStatus(any(), any(), any());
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

        verify(documents).markGenerationFailed(docId, "Selected rows are missing or inactive for Employee: 1");
        verify(documents, never()).updateStatus(any(), any(), any());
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

        verify(documents).markGenerationFailed(docId, "Formula at S!B1 is nested deeper than 64 levels.");
        verify(documents, never()).updateStatus(any(), any(), any());
    }

    // DE-03: a template reading data the selection does not include reads the same selection on every retry
    @Test
    void aTemplateReadingUnselectedDataFailsPermanently() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new com.almanara.edms.document.engine.exception.MissingTemplateDataException(
                "Template token {{orders.notes}} at S!A1 reads field 'notes' of orders, which the document's"
                        + " selection does not include; add it to the selection."))
                .when(engine).generateDocument(docId, "EXCEL", null, "user");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message("EXCEL", false, null)))
                .isInstanceOf(com.almanara.edms.document.engine.exception.PermanentFailureException.class)
                .hasMessageContaining("reads field 'notes' of orders");

        verify(documents).markGenerationFailed(docId, "Template token {{orders.notes}} at S!A1 reads field 'notes' of"
                + " orders, which the document's selection does not include; add it to the selection.");
        verify(documents, never()).updateStatus(any(), any(), any());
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
        verify(documents, never()).markGenerationFailed(any(), any());
    }

    // DE-13: a requested format the template cannot produce fails permanently before anything is generated
    @Test
    void aFormatMismatchFailsPermanentlyWithItsReasonWithoutGenerating() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new IllegalArgumentException(
                "WORD was requested but template version T1 is not an uploaded Word template."))
                .when(engine).validateBeforeGeneration(docId, "WORD");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message("WORD", false, null)))
                .isInstanceOf(com.almanara.edms.document.engine.exception.PermanentFailureException.class);

        verify(documents).markGenerationFailed(docId,
                "WORD was requested but template version T1 is not an uploaded Word template.");
        verify(engine, never()).generateDocument(any(), anyString(), any(), any());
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
