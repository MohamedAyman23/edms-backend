package com.almanara.edms.document.template.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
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

import com.almanara.edms.document.engine.dto.AnalyzedTemplate;
import com.almanara.edms.document.engine.parser.ExcelTemplateAnalyzer;
import com.almanara.edms.document.engine.parser.WordTemplateAnalyzer;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.document.engine.service.SignatureAnchorDetector;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.dto.TemplateMappingRequest;
import com.almanara.edms.document.template.dto.TemplateValidationResult;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.mapper.TemplateVersionMapper;
import com.almanara.edms.document.template.repository.TemplateRepository;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;

/** H1: a template may only pin a signature owned by the authenticated template author. */
class TemplateMappingSignaturePinTest {

    private final FileStorageService storage = mock(FileStorageService.class);
    private final SignatureService signatures = mock(SignatureService.class);
    private final TemplateVersionRepository versionRepository = mock(TemplateVersionRepository.class);
    private final TemplateRepository templateRepository = mock(TemplateRepository.class);
    private final DocumentTypeRepository documentTypeRepository = mock(DocumentTypeRepository.class);
    private final ExcelTemplateAnalyzer excelAnalyzer = mock(ExcelTemplateAnalyzer.class);
    private final UUID documentTypeId = UUID.randomUUID();
    private final UUID signatureId = UUID.randomUUID();
    private TemplateMappingService service;
    private String tempKey;

    @BeforeEach
    void setUp() throws Exception {
        service = new TemplateMappingService(signatures, mock(SignatureAnchorDetector.class), excelAnalyzer,
                mock(WordTemplateAnalyzer.class), mock(DataFetcherService.class), storage, templateRepository,
                versionRepository, mock(TemplateVersionMapper.class), documentTypeRepository,
                new ExcelWorkbookService(), mock(ExcelTemplateMetadataService.class));
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("alice", null, List.of()));
        tempKey = "templates/_tmp-analysis/" + segmentOf("alice") + "/" + UUID.randomUUID() + ".xlsx";

        byte[] bytes;
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.createSheet("Sheet1").createRow(0).createCell(0).setCellValue("Invoice");
            workbook.write(out);
            bytes = out.toByteArray();
        }
        when(storage.downloadFile(tempKey))
                .thenReturn(new FileDownloadResponse(bytes, "t.xlsx", "application/octet-stream", bytes.length));
        when(storage.uploadFile(any(byte[].class), anyString(), anyString(), anyString())).thenAnswer(inv -> {
            String folder = inv.getArgument(3);
            return new FileUploadResponse(inv.getArgument(1), folder + "/" + inv.getArgument(1), null,
                    inv.getArgument(2), 1L, "ok");
        });
        AnalyzedTemplate analyzed = mock(AnalyzedTemplate.class);
        when(analyzed.validation()).thenReturn(mock(TemplateValidationResult.class));
        when(excelAnalyzer.analyze(any())).thenReturn(analyzed);
        when(documentTypeRepository.findById(documentTypeId)).thenReturn(Optional.of(new DocumentType()));
        when(templateRepository.findByDocumentTypeIdAndFormat(any(), any())).thenReturn(Optional.empty());
        when(templateRepository.save(any())).thenAnswer(inv -> {
            Template saved = inv.getArgument(0);
            saved.setId(UUID.randomUUID());
            return saved;
        });
        when(versionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void ownSignatureCanBePinned() throws Exception {
        Signature own = new Signature();
        own.setId(signatureId);
        when(signatures.resolveForStamping(signatureId, "alice")).thenReturn(own);

        service.createFromMapping(request());

        ArgumentCaptor<TemplateVersion> saved = ArgumentCaptor.forClass(TemplateVersion.class);
        verify(versionRepository).save(saved.capture());
        assertThat(saved.getValue().getSignature()).isSameAs(own);
    }

    @Test
    void foreignOrInactiveSignatureIsRejectedAndNothingIsSaved() throws Exception {
        when(signatures.resolveForStamping(signatureId, "alice")).thenReturn(null);

        assertThatThrownBy(() -> service.createFromMapping(request()))
                .isInstanceOf(IllegalArgumentException.class);

        verify(versionRepository, never()).save(any());
        verify(templateRepository, never()).save(any());
        verify(storage, never()).uploadFile(any(byte[].class), anyString(), anyString(), anyString());
        verify(storage, never()).deleteFile(anyString());
        verify(signatures, never()).resolveForStamping(signatureId);
    }

    private TemplateMappingRequest request() {
        return new TemplateMappingRequest(tempKey, "EXCEL", "Template", documentTypeId, "EXCEL", null, null, null,
                null, null, signatureId, null);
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
