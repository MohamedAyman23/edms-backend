package com.almanara.edms.document.engine.messaging;

import static org.mockito.ArgumentMatchers.anyInt;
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
        verify(engine).generateDocument(docId, "PDF", signatureId, "user", 0);
    }

    @Test
    void keepsTemplateFormatWhenPdfNotRequested() {
        givenProcessingDocument();

        consumer.process(message("WORD", false, null));

        verify(engine).generateDocument(docId, "WORD", null, "user", 0);
    }

    // DE-15: there is no existing-file shortcut: whatever file the document points at, it is generated normally
    @Test
    void aNonGeneratedKeyIsGeneratedNormally() {
        GeneratedDocument doc = givenProcessingDocument();
        doc.setStorageKey("templates/originals/secret.xlsx");
        doc.setFileSize(10L);

        consumer.process(message("EXCEL", false, null));

        verify(documents, never()).updateStatus(any(), any(), any());
        verify(engine).generateDocument(docId, "EXCEL", null, "user", 0);
    }

    @Test
    void doesNotShortcutWithoutFileSize() {
        GeneratedDocument doc = givenProcessingDocument();
        doc.setStorageKey("generated/pdf/Invoice_INV-1.pdf");

        consumer.process(message("EXCEL", false, null));

        verify(documents, never()).updateStatus(any(), any(), any());
        verify(engine).generateDocument(docId, "EXCEL", null, "user", 0);
    }

    @Test
    void aStaleGeneratedFileNeverCompletesTheDocumentWithoutGenerating() {
        GeneratedDocument doc = givenProcessingDocument();
        doc.setStorageKey("generated/pdf/Invoice_INV-1.pdf"); // a generated file exists in storage
        doc.setFileSize(10L);

        consumer.process(message("PDF", false, null));

        // the normal path runs (G1 guard, finance record, status) instead of a direct COMPLETED
        verify(engine).generateDocument(docId, "PDF", null, "user", 0);
        verify(documents, never()).updateStatus(any(), any(), any());
    }

    // H1: a foreign signature is a permanent failure — FAILED, acknowledged without retry, no generation
    @Test
    void foreignSignatureFailsPermanentlyWithoutGenerating() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new IllegalArgumentException("Signature not found or not owned"))
                .when(engine).validateSignatureAccess(docId, signatureId, "user");

        consumer.process(message("EXCEL", false, signatureId)); // returns normally: FAILED and acknowledged, no retry

        verify(documents).markGenerationFailed(docId, 0, "IllegalArgumentException: Signature not found or not owned");
        verify(documents, never()).updateStatus(any(), any(), any());
        verify(engine, never()).generateDocument(any(), anyString(), any(), any(), anyInt());
    }

    // H4: missing/inactive selected rows are a permanent failure — FAILED, no retry, no generation
    @Test
    void missingSelectedRowsFailPermanentlyInsteadOfRetrying() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new IllegalArgumentException("Selected rows are missing or inactive for table employees: 1"))
                .when(engine).validateBeforeGeneration(docId, "EXCEL");

        consumer.process(message("EXCEL", false, null)); // returns normally: FAILED and acknowledged, no retry

        verify(documents).markGenerationFailed(docId, 0,
                "IllegalArgumentException: Selected rows are missing or inactive for table employees: 1");
        verify(documents, never()).updateStatus(any(), any(), any());
        verify(engine, never()).generateDocument(any(), anyString(), any(), any(), anyInt());
    }

    // H4 race: a row deleted after validation (seen by fetchData) is permanent — FAILED, no generic retry loop
    @Test
    void rowsMissingAtFetchTimeFailPermanently() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new com.almanara.edms.document.engine.exception.MissingSelectedRowsException(
                "Selected rows are missing or inactive for Employee: 1"))
                .when(engine).generateDocument(docId, "EXCEL", null, "user", 0);

        consumer.process(message("EXCEL", false, null)); // returns normally: FAILED and acknowledged, no retry

        verify(documents).markGenerationFailed(docId, 0,
                "MissingSelectedRowsException: Selected rows are missing or inactive for Employee: 1");
        verify(documents, never()).updateStatus(any(), any(), any());
    }

    // E2E-F12: a template object missing from storage cannot appear by retrying — FAILED at once, no retry loop
    @Test
    void aMissingStoredObjectFailsPermanently() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new com.almanara.edms.file.exception.StorageObjectNotFoundException(
                "templates/x.xlsx", null)).when(engine).generateDocument(docId, "EXCEL", null, "user", 0);

        consumer.process(message("EXCEL", false, null)); // returns normally: FAILED and acknowledged, no retry

        // the storage key stays out of the stored reason
        verify(documents).markGenerationFailed(docId, 0,
                "StorageObjectNotFoundException: A required stored file was not found");
    }

    // E2E-F12 boundary: any other storage failure may be transient and is still thrown for the listener's retry
    @Test
    void anOtherStorageFailureIsStillRetried() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new RuntimeException("File download failed: timeout"))
                .when(engine).generateDocument(docId, "EXCEL", null, "user", 0);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message("EXCEL", false, null)))
                .hasMessage("File download failed: timeout");
        verify(documents, never()).markGenerationFailed(any(), anyInt(), anyString());
    }

    // E8a: a template over a resource limit (unsafe ZIP, over-long/deep formula, too large to render) never succeeds
    @Test
    void aTemplateOverAResourceLimitFailsPermanently() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new com.almanara.edms.document.engine.exception.TemplateResourceLimitException(
                "Formula at S!B1 is nested deeper than 64 levels."))
                .when(engine).generateDocument(docId, "EXCEL", null, "user", 0);

        consumer.process(message("EXCEL", false, null)); // returns normally: FAILED and acknowledged, no retry

        verify(documents).markGenerationFailed(docId, 0,
                "TemplateResourceLimitException: Formula at S!B1 is nested deeper than 64 levels.");
        verify(documents, never()).updateStatus(any(), any(), any());
    }

    // DE-03: a template reading data the selection does not include reads the same selection on every retry
    @Test
    void aTemplateReadingUnselectedDataFailsPermanently() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new com.almanara.edms.document.engine.exception.MissingTemplateDataException(
                "Template token {{orders.notes}} at S!A1 reads field 'notes' of orders, which the document's"
                        + " selection does not include; add it to the selection."))
                .when(engine).generateDocument(docId, "EXCEL", null, "user", 0);

        consumer.process(message("EXCEL", false, null)); // returns normally: FAILED and acknowledged, no retry

        verify(documents).markGenerationFailed(docId, 0, "MissingTemplateDataException: Template token {{orders.notes}}"
                + " at S!A1 reads field 'notes' of orders, which the document's selection does not include; add it to the selection.");
        verify(documents, never()).updateStatus(any(), any(), any());
    }

    // Transient / unrelated failures keep their retry behaviour: they propagate and nothing is marked FAILED
    @Test
    void otherGenerationFailuresStillPropagateAndAreNotMarkedFailed() {
        givenProcessingDocument();
        RuntimeException runtime = new RuntimeException("storage unavailable");
        IllegalArgumentException generic = new IllegalArgumentException("template mismatch");
        org.mockito.Mockito.doThrow(runtime).doThrow(generic).when(engine).generateDocument(docId, "EXCEL", null, "user", 0);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message("EXCEL", false, null)))
                .isSameAs(runtime);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> consumer.process(message("EXCEL", false, null)))
                .isSameAs(generic);

        verify(documents, never()).updateStatus(any(), any(), any());
        verify(documents, never()).markGenerationFailed(any(), anyInt(), any());
    }

    // DE-13: a requested format the template cannot produce fails permanently before anything is generated
    @Test
    void aFormatMismatchFailsPermanentlyWithItsReasonWithoutGenerating() {
        givenProcessingDocument();
        org.mockito.Mockito.doThrow(new IllegalArgumentException(
                "WORD was requested but template version T1 is not an uploaded Word template."))
                .when(engine).validateBeforeGeneration(docId, "WORD");

        consumer.process(message("WORD", false, null)); // returns normally: FAILED and acknowledged, no retry

        verify(documents).markGenerationFailed(docId, 0,
                "IllegalArgumentException: WORD was requested but template version T1 is not an uploaded Word template.");
        verify(engine, never()).generateDocument(any(), anyString(), any(), any(), anyInt());
    }

    // DE-07: a delivery of an earlier attempt (a late retry, a duplicate publish) leaves the current attempt alone
    @Test
    void aStaleAttemptIsIgnoredWithoutValidatingGeneratingOrFailing() {
        givenProcessingDocument().setGenerationAttempts(2);

        consumer.process(new DocumentGenerationMessage(UUID.randomUUID(), UUID.randomUUID(), docId, "EXCEL", "user",
                false, null, 1));

        verify(engine, never()).validateBeforeGeneration(any(), anyString());
        verify(engine, never()).validateSignatureAccess(any(), any(), any());
        verify(engine, never()).generateDocument(any(), anyString(), any(), any(), anyInt());
        verify(documents, never()).markGenerationFailed(any(), anyInt(), any());
        verify(documents, never()).updateStatus(any(), any(), any());
    }

    @Test
    void theCurrentAttemptIsGeneratedForThatAttempt() {
        givenProcessingDocument().setGenerationAttempts(2);

        consumer.process(new DocumentGenerationMessage(UUID.randomUUID(), UUID.randomUUID(), docId, "EXCEL", "user",
                false, null, 2));

        verify(engine).validateBeforeGeneration(docId, "EXCEL");
        verify(engine).generateDocument(docId, "EXCEL", null, "user", 2);
    }

    @Test
    void aPermanentFailureFailsOnlyTheAttemptOfItsMessage() {
        givenProcessingDocument().setGenerationAttempts(3);
        org.mockito.Mockito.doThrow(new com.almanara.edms.document.engine.exception.MissingSelectedRowsException(
                "gone")).when(engine).generateDocument(docId, "EXCEL", null, "user", 3);

        // returns normally: FAILED and acknowledged, no retry
        consumer.process(new DocumentGenerationMessage(
                UUID.randomUUID(), UUID.randomUUID(), docId, "EXCEL", "user", false, null, 3));

        verify(documents).markGenerationFailed(docId, 3, "MissingSelectedRowsException: gone");
    }

    private GeneratedDocument givenProcessingDocument() {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setStatus(GeneratedDocument.DocumentStatus.PROCESSING);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);
        return doc;
    }

    private DocumentGenerationMessage message(String format, boolean wantsPdf, UUID signature) {
        return new DocumentGenerationMessage(UUID.randomUUID(), UUID.randomUUID(), docId, format,
                "user", wantsPdf, signature, 0);
    }
}
