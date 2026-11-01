package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.almanara.edms.document.engine.dto.DocumentFormat;
import com.almanara.edms.document.engine.dto.RenderedDocument;
import com.almanara.edms.document.engine.exception.GenerationSupersededException;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.GeneratedDocumentStorageKeys;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.LocalFileStorageService;

/**
 * BR-029: every generation attempt uploads under its own unique key, so an attempt can never overwrite the file of
 * another, and a failed persist discards only the object that attempt uploaded. Uses the real (local-disk) storage
 * service, so the keys are the ones the storage layer really produces.
 */
class DocumentEngineUniqueKeyTest {

    private static final String OLD_KEY = "generated/excel/inv/INV-1_5c1f6a52-1111-4111-8111-111111111111.xlsx";

    @TempDir
    Path root;

    private final DocumentGenerationTransactionService tx = mock(DocumentGenerationTransactionService.class);
    private final ExcelTemplateRenderer excelRenderer = mock(ExcelTemplateRenderer.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final UUID docId = UUID.randomUUID();
    private final RenderedDocument rendered = mock(RenderedDocument.class, RETURNS_DEEP_STUBS);
    private final List<FileUploadResponse> persisted = new ArrayList<>();
    private final AtomicInteger renders = new AtomicInteger();
    private LocalFileStorageService storage;
    /** Runs once, right before the next upload reaches the storage (the test seam for a precise interleaving). */
    private Runnable beforeNextUpload;
    private DocumentEngineService engine;
    private GeneratedDocument doc;

    @BeforeEach
    void setUp() throws Exception {
        storage = new HookedStorage(root.toString());
        engine = new DocumentEngineService(mock(DocumentConversionService.class), mock(SignatureStamper.class),
                mock(SignatureService.class), tx, excelRenderer, storage, documents,
                mock(DocumentSelectionRepository.class), mock(WordFileTemplateRenderer.class),
                mock(DataFetcherService.class), mock(DocumentDataResolver.class));

        TemplateVersion template = new TemplateVersion();
        template.setSourceType(TemplateVersion.SourceType.UPLOADED_EXCEL);
        template.setStorageKey("templates/excel/11111111-1111-1111-1111-111111111111/t_22222222-2222-2222-2222-222222222222.xlsx");
        doc = new GeneratedDocument();
        doc.setTemplateVersion(template);
        doc.setStorageKey(OLD_KEY);
        doc.setGenerationAttempts(1);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);

        when(rendered.context().documentTypeName()).thenReturn("Invoice");
        when(rendered.context().documentNumber()).thenReturn("N1");
        when(tx.loadAndRender(any(), any(DocumentFormat.class))).thenReturn(rendered);
        // every render yields different bytes, so an overwrite would be visible
        when(excelRenderer.render(anyString(), any()))
                .thenAnswer(inv -> xlsx(renders.incrementAndGet())); // uploads are sniffed: a real ZIP (xlsx) header
        when(tx.persistGeneratedFile(any(), anyInt(), any(), anyString())).thenAnswer(inv -> {
            persisted.add(inv.getArgument(2));
            return mock(GeneratedDocumentResponse.class);
        });
    }

    @Test
    void twoAttemptsUploadUnderDifferentKeysAndKeepTheirOwnBytes() throws IOException {
        engine.generateDocument(docId, "EXCEL", null, "alice", 1);
        doc.setGenerationAttempts(2);
        engine.generateDocument(docId, "EXCEL", null, "alice", 2);

        String first = persisted.get(0).storageKey();
        String second = persisted.get(1).storageKey();
        assertThat(first).isNotEqualTo(second);
        assertThat(persisted.get(0).fileName()).isEqualTo("N1.xlsx"); // spec 015 FR-F06
        assertThat(persisted.get(1).fileName()).isEqualTo("N1.xlsx");
        assertThat(Files.readAllBytes(root.resolve(second))).isEqualTo(xlsx(2));
    }

    /** The old shared key: attempt A passes the check, newer attempt B uploads and persists, then A uploads over B. */
    @Test
    void anAttemptThatLosesTheRaceNeverOverwritesOrDeletesTheNewerAttemptsFile() throws IOException {
        AtomicInteger persists = new AtomicInteger();
        // B completed: the document is COMPLETED and points at B's file
        when(tx.currentDocument(docId)).thenAnswer(inv -> new DocumentGenerationTransactionService.CurrentDocument(
                false, persisted.get(0).storageKey()));
        when(tx.persistGeneratedFile(any(), anyInt(), any(), anyString())).thenAnswer(inv -> {
            if (persists.incrementAndGet() == 1) { // A's persist: B runs and completes first
                doc.setGenerationAttempts(2);
                engine.generateDocument(docId, "EXCEL", null, "alice", 2);
                throw new GenerationSupersededException("moved on to attempt 2");
            }
            persisted.add(inv.getArgument(2));
            return mock(GeneratedDocumentResponse.class);
        });
        persisted.clear(); // re-stubbing invoked the previous answer once with null matcher arguments

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice", 1))
                .isInstanceOf(GenerationSupersededException.class);

        String bKey = persisted.get(0).storageKey();
        assertThat(Files.readAllBytes(root.resolve(bKey))).isEqualTo(xlsx(2)); // B's bytes, not A's
        try (var files = Files.walk(root.resolve("generated/excel"))) {
            assertThat(files.filter(Files::isRegularFile)).hasSize(1); // A's own upload was discarded
        }
    }

    /**
     * The harmful old ordering: attempt A passes its attempt guard and is about to upload; newer attempt B uploads and
     * persists first; then A uploads. Under the old shared key A's stale bytes replaced B's persisted file.
     */
    @Test
    void anAttemptUploadingAfterTheNewerAttemptPersistedLeavesTheNewerFileIntact() throws IOException {
        AtomicInteger persists = new AtomicInteger();
        when(tx.currentDocument(docId)).thenAnswer(inv -> new DocumentGenerationTransactionService.CurrentDocument(
                false, persisted.get(0).storageKey())); // B completed the document
        when(tx.persistGeneratedFile(any(), anyInt(), any(), anyString())).thenAnswer(inv -> {
            if (persists.incrementAndGet() == 1) { // B persists first (it ran inside A's upload)
                persisted.add(inv.getArgument(2));
                return mock(GeneratedDocumentResponse.class);
            }
            throw new GenerationSupersededException("moved on to attempt 2"); // then A's persist is rejected
        });
        persisted.clear(); // re-stubbing invoked the previous answer once with null matcher arguments
        beforeNextUpload = () -> { // A has passed the guard; B now runs to completion, then A's upload proceeds
            doc.setGenerationAttempts(2);
            engine.generateDocument(docId, "EXCEL", null, "alice", 2);
        };

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice", 1))
                .isInstanceOf(GenerationSupersededException.class);

        assertThat(persisted).hasSize(1);
        // B rendered second (bytes {2}); A's stale bytes {1} must not have replaced them
        assertThat(Files.readAllBytes(root.resolve(persisted.get(0).storageKey()))).isEqualTo(xlsx(2));
        try (var files = Files.walk(root.resolve("generated/excel"))) {
            assertThat(files.filter(Files::isRegularFile)).hasSize(1); // A's own upload was discarded
        }
    }

    @Test
    void aSupersededAttemptDeletesItsOwnUploadWhileTheNewerAttemptIsStillProcessing() throws IOException {
        Path newer = Files.createDirectories(root.resolve("generated/excel")).resolve("Invoice_N1_newer.xlsx");
        Files.write(newer, new byte[] { 9 });
        when(tx.persistGeneratedFile(any(), anyInt(), any(), anyString()))
                .thenThrow(new GenerationSupersededException("moved on"));
        when(tx.currentDocument(docId)).thenReturn(
                new DocumentGenerationTransactionService.CurrentDocument(true, "generated/excel/Invoice_N1_newer.xlsx"));

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice", 1))
                .isInstanceOf(GenerationSupersededException.class);

        assertThat(newer).exists();
        try (var files = Files.walk(root.resolve("generated/excel"))) {
            assertThat(files.filter(Files::isRegularFile)).containsExactly(newer);
        }
    }

    @Test
    void aFailedPersistThatIsNotASupersedeDeletesTheUpload() throws IOException {
        when(tx.persistGeneratedFile(any(), anyInt(), any(), anyString())).thenThrow(new IllegalStateException("db down"));
        when(tx.currentDocument(docId))
                .thenReturn(new DocumentGenerationTransactionService.CurrentDocument(true, OLD_KEY));

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice", 1))
                .isInstanceOf(IllegalStateException.class);

        try (var files = Files.walk(root)) {
            assertThat(files.filter(Files::isRegularFile)).isEmpty();
        }
    }

    @Test
    void anUploadTheDocumentReferencesIsKept() throws IOException {
        AtomicReference<String> uploaded = new AtomicReference<>();
        when(tx.persistGeneratedFile(any(), anyInt(), any(), anyString())).thenAnswer(inv -> {
            uploaded.set(inv.<FileUploadResponse>getArgument(2).storageKey());
            throw new IllegalStateException("the commit succeeded but the connection dropped");
        });
        // the commit did succeed: the document points at exactly the uploaded key
        when(tx.currentDocument(docId)).thenAnswer(inv -> new DocumentGenerationTransactionService.CurrentDocument(
                false, uploaded.get()));

        assertThatThrownBy(() -> engine.generateDocument(docId, "EXCEL", null, "alice", 1))
                .isInstanceOf(IllegalStateException.class);

        try (var files = Files.walk(root.resolve("generated/excel"))) {
            assertThat(files.filter(Files::isRegularFile)).hasSize(1);
        }
    }

    @Test
    void theKeyIsAServerGeneratedKeyThatFitsTheColumn() {
        when(rendered.context().documentNumber()).thenReturn("N".repeat(200));

        engine.generateDocument(docId, "EXCEL", null, "alice", 1);

        String key = persisted.get(0).storageKey();
        assertThat(GeneratedDocumentStorageKeys.isGenerated(key)).isTrue();
        assertThat(key).startsWith("generated/excel/NNNN").endsWith(".xlsx").hasSizeLessThanOrEqualTo(500);
    }

    /** Local storage that can run a hook right before an upload (either API), once. */
    private class HookedStorage extends LocalFileStorageService {
        HookedStorage(String root) {
            super(root);
        }

        @Override
        public FileUploadResponse uploadFile(byte[] content, String fileName, String contentType, String pathPrefix) {
            runHook();
            return super.uploadFile(content, fileName, contentType, pathPrefix);
        }

        @Override
        public FileUploadResponse uploadFileWithKey(byte[] content, String storageKey, String contentType) {
            runHook();
            return super.uploadFileWithKey(content, storageKey, contentType);
        }

        private void runHook() {
            Runnable hook = beforeNextUpload;
            beforeNextUpload = null; // once: B's own upload must not re-enter the hook
            if (hook != null) {
                hook.run();
            }
        }
    }

    /** The bytes of render n: a ZIP (xlsx) header, as UploadValidation sniffs content, then the attempt number. */
    private static byte[] xlsx(int n) {
        return new byte[] { 0x50, 0x4B, 0x03, 0x04, (byte) n };
    }
}
