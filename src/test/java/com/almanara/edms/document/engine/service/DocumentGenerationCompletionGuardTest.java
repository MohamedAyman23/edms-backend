package com.almanara.edms.document.engine.service;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.almanara.edms.document.engine.dto.DocumentFormat;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.dto.RenderedDocument;
import com.almanara.edms.document.engine.exception.GenerationSupersededException;
import com.almanara.edms.document.engine.messaging.DocumentGenerationConsumer;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.generated.GeneratedDocumentMapper;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.finance.document.service.FinancialDocumentService;

/**
 * DOC-G1: a generation completes only a document that is still an active PROCESSING one. A document cancelled,
 * deleted or otherwise moved on while it rendered keeps its state and file, gets no financial record, and the message
 * ends quietly (no FAILED, no retry).
 */
class DocumentGenerationCompletionGuardTest {

    private static final String OLD_KEY = "generated/excel/Invoice_N1.xlsx";
    private static final String NEW_KEY = "generated/pdf/Invoice_N1.pdf";

    private final UUID docId = UUID.randomUUID();

    // ------------------------------------------------------------ persisting the generated file

    private final GeneratedDocumentRepository repository = mock(GeneratedDocumentRepository.class);
    private final FinancialDocumentService finance = mock(FinancialDocumentService.class);
    private final DocumentGenerationTransactionService tx = new DocumentGenerationTransactionService(repository,
            mock(DocumentSelectionRepository.class), mock(DataFetcherService.class),
            mock(GeneratedDocumentMapper.class), finance, mock(DocumentDataResolver.class));
    private final FileUploadResponse upload = new FileUploadResponse("Invoice_N1.pdf", NEW_KEY, null, "x", 7L, "ok");

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = "PROCESSING", mode = EnumSource.Mode.EXCLUDE)
    void aDocumentNoLongerProcessingIsLeftUntouchedWithoutAFinancialRecord(DocumentStatus status) {
        GeneratedDocument doc = storedDocument(status, true);

        assertThatThrownBy(() -> tx.persistGeneratedFile(docId, 0, upload, "application/pdf"))
                .isInstanceOf(GenerationSupersededException.class).hasMessageContaining(status.name());

        assertUntouched(doc, status);
    }

    @Test
    void aDeletedDocumentIsLeftUntouchedWithoutAFinancialRecord() {
        GeneratedDocument doc = storedDocument(DocumentStatus.PROCESSING, false);

        assertThatThrownBy(() -> tx.persistGeneratedFile(docId, 0, upload, "application/pdf"))
                .isInstanceOf(GenerationSupersededException.class).hasMessageContaining("deleted");

        assertUntouched(doc, DocumentStatus.PROCESSING);
    }

    @Test
    void aProcessingDocumentIsCompletedAndRecordedAsBefore() {
        GeneratedDocument doc = storedDocument(DocumentStatus.PROCESSING, true);
        doc.setGenerationStatus(com.almanara.edms.document.generated.entity.GenerationStatus.QUEUED);
        doc.setGenerationError("an earlier attempt failed");
        when(repository.saveAndFlush(doc)).thenReturn(doc);

        tx.persistGeneratedFile(docId, 0, upload, "application/pdf");

        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.COMPLETED);
        assertThat(doc.getStorageKey()).isEqualTo(NEW_KEY);
        assertThat(doc.getFileSize()).isEqualTo(7L);
        assertThat(doc.getDocumentVersion()).isEqualTo("V1.1");
        // DE-10: the generation status follows the document
        assertThat(doc.getGenerationStatus())
                .isEqualTo(com.almanara.edms.document.generated.entity.GenerationStatus.COMPLETED);
        assertThat(doc.getGenerationError()).isNull();
        verify(repository).saveAndFlush(doc);
        verify(finance).recordFromGeneratedDocument(docId);
    }

    // DE-07: a file rendered for an earlier attempt never completes the newer one
    @Test
    void aFileOfAnEarlierAttemptIsLeftUntouchedWithoutAFinancialRecord() {
        GeneratedDocument doc = storedDocument(DocumentStatus.PROCESSING, true);
        doc.setGenerationAttempts(2);

        assertThatThrownBy(() -> tx.persistGeneratedFile(docId, 1, upload, "application/pdf"))
                .isInstanceOf(GenerationSupersededException.class).hasMessageContaining("attempt 2, not 1");

        assertUntouched(doc, DocumentStatus.PROCESSING);
    }

    private GeneratedDocument storedDocument(DocumentStatus status, boolean active) {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setStatus(status);
        doc.setActive(active);
        doc.setStorageKey(OLD_KEY);
        doc.setFileName("Invoice_N1.xlsx");
        doc.setFileSize(3L);
        when(repository.findById(docId)).thenReturn(Optional.of(doc));
        return doc;
    }

    private void assertUntouched(GeneratedDocument doc, DocumentStatus status) {
        assertThat(doc.getStatus()).isEqualTo(status);
        assertThat(doc.getStorageKey()).isEqualTo(OLD_KEY);
        assertThat(doc.getFileName()).isEqualTo("Invoice_N1.xlsx");
        assertThat(doc.getFileSize()).isEqualTo(3L);
        assertThat(doc.getDocumentVersion()).isEqualTo("V1.0");
        verify(repository, never()).save(any());
        verify(repository, never()).saveAndFlush(any());
        verify(finance, never()).recordFromGeneratedDocument(any());
    }

    // ------------------------------------------------------------ the engine discards the uploaded object

    private final DocumentGenerationTransactionService engineTx = mock(DocumentGenerationTransactionService.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final ExcelTemplateRenderer excelRenderer = mock(ExcelTemplateRenderer.class);
    private final DocumentEngineService engine = new DocumentEngineService(mock(DocumentConversionService.class),
            mock(SignatureStamper.class), mock(SignatureService.class), engineTx, excelRenderer, storage, documents,
            mock(DocumentSelectionRepository.class), mock(WordFileTemplateRenderer.class),
            mock(DataFetcherService.class), mock(DocumentDataResolver.class));

    private static final String UPLOADED_KEY = "generated/excel/Invoice_N2_5c1f6a52-3333-4333-8333-333333333333.xlsx";

    @Test
    void aSupersededGenerationDeletesOnlyTheObjectItUploaded() {
        givenEngineGeneration(OLD_KEY, UPLOADED_KEY, superseded());
        givenCurrentDocument(false, OLD_KEY);

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice"))
                .isInstanceOf(GenerationSupersededException.class);

        verify(storage).deleteFile(UPLOADED_KEY);
        verify(storage, never()).deleteFile(OLD_KEY);
    }

    @Test
    void aSupersededGenerationNeverDeletesTheDocumentsOwnFile() {
        givenEngineGeneration(OLD_KEY, UPLOADED_KEY, superseded());
        givenCurrentDocument(false, UPLOADED_KEY); // the document points at exactly the key this attempt uploaded

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice"))
                .isInstanceOf(GenerationSupersededException.class);

        verify(storage, never()).deleteFile(anyString());
    }

    // ------------------------------------------------------------ the persist loses to a concurrent change

    @Test
    void aCancelThatWinsTheWriteDiscardsTheUploadAndEndsAsSuperseded() {
        givenEngineGeneration(OLD_KEY, UPLOADED_KEY, conflict());
        givenCurrentDocument(false, OLD_KEY); // cancelled meanwhile, still pointing at its old file

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice"))
                .isInstanceOf(GenerationSupersededException.class);

        verify(storage).deleteFile(UPLOADED_KEY);
        verify(storage, never()).deleteFile(OLD_KEY);
    }

    @Test
    void aPersistThatCommittedDespiteTheConflictKeepsItsFile() {
        givenEngineGeneration(OLD_KEY, UPLOADED_KEY, conflict());
        givenCurrentDocument(false, UPLOADED_KEY); // the document references exactly this upload

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice"))
                .isInstanceOf(GenerationSupersededException.class);

        verify(storage, never()).deleteFile(anyString());
    }

    @Test
    void aConflictLeavingTheDocumentGeneratingIsRetriedAsBeforeAndDiscardsTheUpload() {
        ObjectOptimisticLockingFailureException conflict = conflict();
        givenEngineGeneration(OLD_KEY, UPLOADED_KEY, conflict);
        givenCurrentDocument(true, OLD_KEY);

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice")).isSameAs(conflict);

        // the retry uploads under a new key, so this one would be orphaned; the document's own file stays
        verify(storage).deleteFile(UPLOADED_KEY);
        verify(storage, never()).deleteFile(OLD_KEY);
    }

    @Test
    void aConflictWhoseDocumentCannotBeReReadIsRetriedAsBeforeAndKeepsTheUpload() {
        ObjectOptimisticLockingFailureException conflict = conflict();
        givenEngineGeneration(OLD_KEY, UPLOADED_KEY, conflict);
        when(engineTx.currentDocument(docId)).thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice")).isSameAs(conflict);

        verify(storage, never()).deleteFile(anyString());
    }

    @Test
    void aFailedCleanupDoesNotTurnTheCancellationIntoARetry() {
        givenEngineGeneration(OLD_KEY, UPLOADED_KEY, conflict());
        givenCurrentDocument(false, OLD_KEY);
        org.mockito.Mockito.doThrow(new RuntimeException("R2 delete failed")).when(storage).deleteFile(UPLOADED_KEY);

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice"))
                .isInstanceOf(GenerationSupersededException.class);
    }

    @Test
    void aSuccessfulGenerationNeverReadsTheDocumentAgain() {
        givenEngineGeneration(OLD_KEY, UPLOADED_KEY, null);

        engine.generateDocument(docId, "EXCEL", null, "alice");

        verify(engineTx, never()).currentDocument(any());
        verify(storage).deleteFile(OLD_KEY); // the replaced file, as before
        verify(storage, never()).deleteFile(UPLOADED_KEY);
    }

    // ------------------------------------------------------------ DE-07: an earlier attempt uploads nothing

    @Test
    void anAttemptTheDocumentMovedOnFromWhileRenderingUploadsNothing() {
        GeneratedDocument doc = givenEngineGeneration(OLD_KEY, UPLOADED_KEY, null);
        doc.setGenerationAttempts(1);
        when(excelRenderer.render(anyString(), any())).thenAnswer(inv -> {
            doc.setGenerationAttempts(2); // requeued while attempt 1 rendered
            return new byte[] { 1 };
        });

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice", 1))
                .isInstanceOf(GenerationSupersededException.class)
                .hasMessageContaining("moved on to generation attempt 2");

        // nothing uploaded, nothing stored, nothing deleted
        verify(storage, never()).uploadFile(any(byte[].class), anyString(), anyString(), anyString());
        verify(engineTx, never()).persistGeneratedFile(any(), anyInt(), any(), anyString());
        verify(storage, never()).deleteFile(anyString());
    }

    @Test
    void theCurrentAttemptIsUploadedAndPersistedForThatAttempt() {
        GeneratedDocument doc = givenEngineGeneration(OLD_KEY, UPLOADED_KEY, null);
        doc.setGenerationAttempts(2);

        engine.generateDocument(docId, "EXCEL", null, "alice", 2);

        verify(storage).uploadFile(any(byte[].class), anyString(), anyString(), anyString());
        verify(engineTx).persistGeneratedFile(eq(docId), eq(2), any(), anyString());
    }

    @Test
    void withoutAnAttemptTheDocumentsCurrentOneIsGenerated() {
        GeneratedDocument doc = givenEngineGeneration(OLD_KEY, UPLOADED_KEY, null);
        doc.setGenerationAttempts(5);

        engine.generateDocument(docId, "EXCEL", null, "alice");

        verify(engineTx).persistGeneratedFile(eq(docId), eq(5), any(), anyString());
    }

    private static GenerationSupersededException superseded() {
        return new GenerationSupersededException("Document is no longer generating (CANCELLED)");
    }

    private static ObjectOptimisticLockingFailureException conflict() {
        return new ObjectOptimisticLockingFailureException(GeneratedDocument.class, UUID.randomUUID());
    }

    private void givenCurrentDocument(boolean generating, String storageKey) {
        when(engineTx.currentDocument(docId))
                .thenReturn(new DocumentGenerationTransactionService.CurrentDocument(generating, storageKey));
    }

    /** {@code persistFailure} null: the persist succeeds. */
    private GeneratedDocument givenEngineGeneration(String documentKey, String uploadedKey,
            RuntimeException persistFailure) {
        TemplateVersion template = new TemplateVersion();
        template.setSourceType(TemplateVersion.SourceType.UPLOADED_EXCEL);
        template.setStorageKey("templates/excel/11111111-1111-1111-1111-111111111111/t_22222222-2222-2222-2222-222222222222.xlsx");
        GeneratedDocument doc = new GeneratedDocument();
        doc.setTemplateVersion(template);
        doc.setStorageKey(documentKey);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);

        RenderedDocument rendered = mock(RenderedDocument.class, RETURNS_DEEP_STUBS);
        when(rendered.context().documentTypeName()).thenReturn("Invoice");
        when(rendered.context().documentNumber()).thenReturn("N1");
        when(engineTx.loadAndRender(any(), any(DocumentFormat.class))).thenReturn(rendered);
        when(excelRenderer.render(anyString(), any())).thenReturn(new byte[] { 1 });
        when(storage.uploadFile(any(byte[].class), anyString(), anyString(), anyString())).thenReturn(
                new FileUploadResponse("f.xlsx", uploadedKey, null, "x", 1L, "ok"));
        if (persistFailure == null) {
            when(engineTx.persistGeneratedFile(any(), anyInt(), any(), anyString()))
                    .thenReturn(mock(com.almanara.edms.document.generated.dto.GeneratedDocumentResponse.class));
        } else {
            when(engineTx.persistGeneratedFile(any(), anyInt(), any(), anyString())).thenThrow(persistFailure);
        }
        return doc;
    }

    // ------------------------------------------------------------ the worker ends the message quietly

    @Test
    void theWorkerAcknowledgesASupersededGenerationWithoutFailingTheDocument() {
        DocumentEngineService workerEngine = mock(DocumentEngineService.class);
        GeneratedDocumentService workerDocuments = mock(GeneratedDocumentService.class);
        GeneratedDocument doc = new GeneratedDocument();
        doc.setStatus(DocumentStatus.PROCESSING);
        when(workerDocuments.getEntityOrThrow(docId)).thenReturn(doc);
        org.mockito.Mockito.doThrow(new GenerationSupersededException("no longer generating"))
                .when(workerEngine).generateDocument(docId, "EXCEL", null, "user", 0);
        DocumentGenerationConsumer consumer = new DocumentGenerationConsumer(workerEngine, workerDocuments);

        consumer.process(new DocumentGenerationMessage(UUID.randomUUID(), UUID.randomUUID(), docId, "EXCEL", "user",
                false, null, 0)); // returns normally: acknowledged, no retry, no DLQ

        verify(workerDocuments, never()).updateStatus(any(), any(), any());
        verify(workerDocuments, never()).markGenerationFailed(any(), anyInt(), any());
    }
}
