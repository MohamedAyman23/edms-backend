package com.almanara.edms.document.template.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import com.almanara.edms.common.web.CapturedLogs;
import com.almanara.edms.document.engine.dto.AnalyzedTemplate;
import com.almanara.edms.document.engine.parser.ExcelTemplateAnalyzer;
import com.almanara.edms.document.engine.parser.WordTemplateAnalyzer;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.document.engine.service.SignatureAnchorDetector;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.dto.TemplateMappingRequest;
import com.almanara.edms.document.template.dto.TemplateValidationResult;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.mapper.TemplateVersionMapper;
import com.almanara.edms.document.template.repository.TemplateRepository;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.file.service.RecordingTransactionManager;
import com.almanara.edms.file.service.StorageTransactionCleanup;

/**
 * F1 + F6 for createFromMapping: the two uploaded objects follow the database outcome, the temp file is removed only
 * after the commit, and no key, file name or storage message reaches the logs or the client message.
 */
class TemplateMappingStorageSafetyTest {

    private static final String SECRET_NAME = "secret-name";
    private static final String SECRET_MESSAGE = "cannot delete secret-KEY-123 secret-name.xlsx";

    private final FileStorageService storage = mock(FileStorageService.class);
    private final DocumentTypeRepository documentTypeRepository = mock(DocumentTypeRepository.class);
    private final TemplateRepository templateRepository = mock(TemplateRepository.class);
    private final TemplateVersionRepository versionRepository = mock(TemplateVersionRepository.class);
    private final ExcelTemplateAnalyzer excelAnalyzer = mock(ExcelTemplateAnalyzer.class);
    private final UUID documentTypeId = UUID.randomUUID();
    private TemplateMappingService service;
    private byte[] workbookBytes;
    private String tempKey;

    @BeforeEach
    void setUp() throws Exception {
        service = new TemplateMappingService(mock(SignatureService.class), mock(SignatureAnchorDetector.class),
                excelAnalyzer, mock(WordTemplateAnalyzer.class), mock(DataFetcherService.class), storage,
                templateRepository, versionRepository, mock(TemplateVersionMapper.class), documentTypeRepository,
                new ExcelWorkbookService(), mock(ExcelTemplateMetadataService.class));
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("alice", null, List.of()));
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.createSheet("Sheet1").createRow(0).createCell(0).setCellValue("Invoice");
            workbook.write(out);
            workbookBytes = out.toByteArray();
        }
        tempKey = "templates/_tmp-analysis/" + segmentOf("alice") + "/" + UUID.randomUUID() + ".xlsx";
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ------------------------------------------------------------ F1: transaction attribute

    @Test
    void createFromMappingHoldsNoTransactionDuringItsStorageCalls() throws Exception {
        Method method = TemplateMappingService.class.getMethod("createFromMapping", TemplateMappingRequest.class);

        // The uploads run outside any transaction; only the short row-saving step runs in one (see the tests below).
        assertThat(method.getAnnotation(Transactional.class)).isNull();
    }

    // ------------------------------------------------------------ F1: rollback and commit

    @Test
    void aRollbackAfterTheSecondUploadDeletesBothUploadedObjectsAndNotTheTempFile() throws Exception {
        stubSuccessfulMapping();
        doAnswer(inv -> {
            throw new IOException("validation read failed");
        }).when(excelAnalyzer).analyze(any());
        TransactionSynchronizationManager.initSynchronization();

        assertThatThrownBy(() -> service.createFromMapping(request())).isInstanceOf(IOException.class);
        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

        ArgumentCaptor<String> deleted = ArgumentCaptor.forClass(String.class);
        verify(storage, times(2)).deleteFile(deleted.capture());
        assertThat(deleted.getAllValues()).anyMatch(key -> key.startsWith("templates/originals/" + documentTypeId))
                .anyMatch(key -> key.startsWith("templates/excel/" + documentTypeId))
                .doesNotContain(tempKey);
        verify(storage, never()).deleteFile(tempKey);
    }

    @Test
    void aCommitDeletesOnlyTheTempFileAndOnlyAfterTheCommit() throws Exception {
        stubSuccessfulMapping();
        TransactionSynchronizationManager.initSynchronization();

        service.createFromMapping(request());
        verify(storage, never()).deleteFile(anyString());

        TransactionSynchronizationUtils.triggerAfterCommit();
        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_COMMITTED);

        verify(storage).deleteFile(tempKey);
        verify(storage, times(1)).deleteFile(anyString());
    }

    // ------------------------------------------------------------ uploads outside the transaction

    private List<String> recordStorageAndTransactionEvents() {
        List<String> events = new ArrayList<>();
        service.setTransactionManager(new RecordingTransactionManager(events));
        when(storage.uploadFile(any(byte[].class), anyString(), anyString(), anyString())).thenAnswer(inv -> {
            events.add("upload");
            String folder = inv.getArgument(3);
            return new FileUploadResponse(inv.getArgument(1), folder + "/" + inv.getArgument(1), null,
                    inv.getArgument(2), 1L, "ok");
        });
        doAnswer(inv -> {
            events.add("delete");
            return null;
        }).when(storage).deleteFile(anyString());
        return events;
    }

    @Test
    void bothFilesAreUploadedBeforeTheShortTransactionBegins() throws Exception {
        stubSuccessfulMapping();
        List<String> events = recordStorageAndTransactionEvents();

        service.createFromMapping(request());

        // the last "delete" is the temp file, removed only after the commit
        assertThat(events).containsExactly("upload", "upload", "begin", "commit", "delete");
    }

    @Test
    void aFailedSaveDeletesBothUploadedObjectsAfterTheRollback() throws Exception {
        stubSuccessfulMapping();
        List<String> events = recordStorageAndTransactionEvents();
        when(versionRepository.save(any())).thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> service.createFromMapping(request())).isInstanceOf(IllegalStateException.class);

        assertThat(events).containsExactly("upload", "upload", "begin", "rollback", "delete", "delete");
        verify(storage, never()).deleteFile(tempKey);
    }

    // ------------------------------------------------------------ F6: messages and logs

    @Test
    void aMissingTempFileIsReportedWithoutItsKey() {
        when(storage.downloadFile(tempKey)).thenReturn(null);

        assertThatThrownBy(() -> service.createFromMapping(request()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("File not found or expired.");
    }

    @Test
    void aFailingTempDeleteLogsNeitherTheKeyNorTheStoreMessage() throws Exception {
        stubSuccessfulMapping();
        doThrow(new RuntimeException(SECRET_MESSAGE)).when(storage).deleteFile(eq(tempKey));

        try (CapturedLogs logs = new CapturedLogs(TemplateMappingService.class, StorageTransactionCleanup.class)) {
            service.createFromMapping(request()); // no synchronization: the cleanup runs at once

            assertThat(logs.text()).contains("Failed to delete temp analysis file").contains("RuntimeException")
                    .doesNotContain(tempKey).doesNotContain("secret-KEY-123").doesNotContain(SECRET_NAME + ".xlsx");
        }
        verify(storage).deleteFile(tempKey);
    }

    // ------------------------------------------------------------ helpers

    private TemplateMappingRequest request() {
        return new TemplateMappingRequest(tempKey, "EXCEL", SECRET_NAME, documentTypeId, "EXCEL", null, null, null,
                null, null, null, null);
    }

    private void stubSuccessfulMapping() {
        when(storage.downloadFile(tempKey)).thenReturn(new FileDownloadResponse(workbookBytes, "t.xlsx",
                "application/octet-stream", workbookBytes.length));
        when(storage.uploadFile(any(byte[].class), anyString(), anyString(), anyString())).thenAnswer(inv -> {
            String folder = inv.getArgument(3);
            return new FileUploadResponse(inv.getArgument(1), folder + "/" + inv.getArgument(1), null,
                    inv.getArgument(2), 1L, "ok");
        });
        AnalyzedTemplate analyzed = mock(AnalyzedTemplate.class);
        when(analyzed.validation()).thenReturn(mock(TemplateValidationResult.class));
        when(excelAnalyzer.analyze(any())).thenReturn(analyzed);
        when(documentTypeRepository.findById(eq(documentTypeId))).thenReturn(Optional.of(new DocumentType()));
        when(templateRepository.findByDocumentTypeIdAndFormat(any(), any())).thenReturn(Optional.empty());
        when(templateRepository.save(any())).thenAnswer(inv -> {
            Template saved = inv.getArgument(0);
            saved.setId(UUID.randomUUID());
            return saved;
        });
        when(versionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private static String segmentOf(String username) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(username.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
