package com.almanara.edms.document.template.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.document.engine.dto.AnalyzedTemplate;
import com.almanara.edms.document.engine.parser.ExcelTemplateAnalyzer;
import com.almanara.edms.document.engine.parser.WordTemplateAnalyzer;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.document.engine.service.SignatureAnchorDetector;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.dto.AnalyzeResponse;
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

/**
 * C1: createFromMapping must only touch this user's own {@code templates/_tmp-analysis/<user>/<uuid><ext>} file.
 * Any other fileId is rejected before a single storage call, and only the validated key is ever deleted.
 */
class TemplateMappingTempFileTest {

    private static final String UUID_RE = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    private final FileStorageService storage = mock(FileStorageService.class);
    private final DocumentTypeRepository documentTypeRepository = mock(DocumentTypeRepository.class);
    private final TemplateRepository templateRepository = mock(TemplateRepository.class);
    private final TemplateVersionRepository versionRepository = mock(TemplateVersionRepository.class);
    private final ExcelTemplateAnalyzer excelAnalyzer = mock(ExcelTemplateAnalyzer.class);
    private final UUID documentTypeId = UUID.randomUUID();
    private TemplateMappingService service;
    private byte[] workbookBytes;

    @BeforeEach
    void setUp() throws Exception {
        service = new TemplateMappingService(mock(SignatureService.class), mock(SignatureAnchorDetector.class),
                excelAnalyzer, mock(WordTemplateAnalyzer.class), mock(DataFetcherService.class), storage,
                templateRepository, versionRepository, mock(TemplateVersionMapper.class), documentTypeRepository,
                new ExcelWorkbookService(), mock(ExcelTemplateMetadataService.class));
        loginAs("alice");

        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.createSheet("Sheet1").createRow(0).createCell(0).setCellValue("Invoice");
            workbook.write(out);
            workbookBytes = out.toByteArray();
        }
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------ rejected before any storage call

    @ParameterizedTest
    @ValueSource(strings = {
            "generated/excel/Commercial_Invoice_INV-1.xlsx", // another document's generated file
            "signatures/3f2b1c0e.png", // someone's signature image
            "templates/originals/some-type/abc_original.xlsx", // an existing template original
            "templates/_tmp-analysis/0123456789abcdef0123456789abcdef/not-a-uuid.xlsx",
            "templates/_tmp-analysis/", "", "   ", "../templates/_tmp-analysis/x.xlsx" })
    void arbitraryOrMalformedKeysAreRejectedWithZeroStorageCalls(String fileId) {
        assertThatThrownBy(() -> service.createFromMapping(request(fileId)))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(storage);
    }

    @Test
    void nullFileIdIsRejectedWithZeroStorageCalls() {
        assertThatThrownBy(() -> service.createFromMapping(request(null))).isInstanceOf(RuntimeException.class);

        verifyNoInteractions(storage);
    }

    @Test
    void traversalWrongExtensionAndExtraSegmentsAreRejected() {
        String own = "templates/_tmp-analysis/" + segmentOf("alice") + "/";
        String id = UUID.randomUUID().toString();
        for (String fileId : List.of(
                own + "../" + segmentOf("bob") + "/" + id + ".xlsx", // traversal into another user's folder
                own + "../../../generated/excel/x.xlsx",
                own + id + ".pdf", own + id + ".xls", own + id + ".XLSX", own + id, own + id + ".xlsx.exe",
                own + "sub/" + id + ".xlsx", // extra segment
                own + id + ".xlsx/../" + id + ".xlsx", own + id.toUpperCase() + ".xlsx")) {
            assertThatThrownBy(() -> service.createFromMapping(request(fileId)))
                    .as(fileId).isInstanceOf(IllegalArgumentException.class);
        }

        verifyNoInteractions(storage);
    }

    @Test
    void anotherUsersTempKeyIsRejected() {
        String bobsKey = "templates/_tmp-analysis/" + segmentOf("bob") + "/" + UUID.randomUUID() + ".xlsx";

        assertThatThrownBy(() -> service.createFromMapping(request(bobsKey)))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(storage);
    }

    @Test
    void withoutAnAuthenticatedUserNothingIsAcceptedOrStored() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> service.createFromMapping(
                request("templates/_tmp-analysis/" + segmentOf("alice") + "/" + UUID.randomUUID() + ".xlsx")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.analyzeFile(excelFile("a.xlsx"), documentTypeId, "T", "EXCEL"))
                .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(storage);
    }

    // ------------------------------------------------------------ the valid flow

    @Test
    void ownKeySucceedsAndExactlyThatKeyIsDeletedAfterTheTemplateIsCreated() throws Exception {
        String tempKey = analyze("alice-upload.xlsx").fileId();
        clearInvocations(storage);
        stubSuccessfulMapping(tempKey);

        service.createFromMapping(request(tempKey));

        InOrder order = inOrder(storage);
        order.verify(storage).downloadFile(tempKey);
        order.verify(storage, org.mockito.Mockito.times(2)).uploadFile(any(byte[].class), anyString(), anyString(),
                anyString()); // original copy + modified template
        order.verify(storage).deleteFile(tempKey);
        verify(storage, org.mockito.Mockito.times(1)).deleteFile(anyString());
    }

    @Test
    void aFailedMappingDoesNotDeleteTheTempFile() throws Exception {
        String tempKey = analyze("alice-upload.xlsx").fileId();
        clearInvocations(storage);
        stubSuccessfulMapping(tempKey);
        when(documentTypeRepository.findById(documentTypeId)).thenReturn(Optional.empty()); // fails after the uploads

        assertThatThrownBy(() -> service.createFromMapping(request(tempKey))).isInstanceOf(RuntimeException.class);

        verify(storage, never()).deleteFile(anyString());
    }

    // ------------------------------------------------------------ generated keys

    @ParameterizedTest
    @ValueSource(strings = { "report.xlsx", "report.XLSM", "tpl.xltx", "tpl.xltm", "a.b/c", "../../evil.xlsm",
            "C:\\fake\\dir\\file.xltx", "x.exe", "noextension", ".xlsx.php", "name.xlsx/../../z", "evil\u0000.xlsx" })
    void oddClientFilenamesCannotEscapeTheGeneratedKeyPattern(String clientFileName) throws Exception {
        AnalyzeResponse response = analyze(clientFileName);

        String key = response.fileId();
        assertThat(key).matches("templates/_tmp-analysis/" + segmentOf("alice") + "/" + UUID_RE
                + "\\.(xlsx|xlsm|xltx|xltm)");
        ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(storage).uploadFileWithKey(any(byte[].class), stored.capture(), anyString());
        assertThat(stored.getValue()).isEqualTo(key);
    }

    @Test
    void wordUploadsAlwaysGetTheDocxExtension() throws Exception {
        AnalyzeResponse response = service.analyzeFile(
                new MockMultipartFile("file", "contract.docx.xlsx", "application/octet-stream", new byte[] { 1, 2 }),
                documentTypeId, "T", "WORD");

        assertThat(response.fileId())
                .matches("templates/_tmp-analysis/" + segmentOf("alice") + "/" + UUID_RE + "\\.docx");
    }

    @Test
    void theUserSegmentComesFromTheAuthenticatedUserNotFromTheRequest() throws Exception {
        String aliceKey = analyze("a.xlsx").fileId();
        loginAs("bob");
        String bobKey = analyze("a.xlsx").fileId();

        assertThat(aliceKey).contains("/" + segmentOf("alice") + "/");
        assertThat(bobKey).contains("/" + segmentOf("bob") + "/");
        assertThat(Pattern.compile("/" + segmentOf("alice") + "/").matcher(bobKey).find()).isFalse();
    }

    // ------------------------------------------------------------ helpers

    private AnalyzeResponse analyze(String clientFileName) throws Exception {
        return service.analyzeFile(excelFile(clientFileName), documentTypeId, "Template", "EXCEL");
    }

    private MockMultipartFile excelFile(String name) {
        return new MockMultipartFile("file", name,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbookBytes);
    }

    private TemplateMappingRequest request(String fileId) {
        return new TemplateMappingRequest(fileId, "EXCEL", "Template", documentTypeId, "EXCEL", null, null, null,
                null, null, null, null);
    }

    private void stubSuccessfulMapping(String tempKey) {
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

    private static void loginAs(String username) {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(username, null, List.of()));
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
