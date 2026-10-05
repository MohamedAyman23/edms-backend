package com.almanara.edms.document.template.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

/**
 * {@code document.*} is not a data table: the renderers resolve number, typeCode, typeName and version from the
 * generated document itself, so mapping must accept exactly those fields instead of looking "document" up as a table.
 */
class TemplateMappingDocumentFieldTest {

    private final FileStorageService storage = mock(FileStorageService.class);
    private final TemplateVersionRepository versionRepository = mock(TemplateVersionRepository.class);
    private final TemplateRepository templateRepository = mock(TemplateRepository.class);
    private final DocumentTypeRepository documentTypeRepository = mock(DocumentTypeRepository.class);
    private final DataFetcherService dataFetcher = mock(DataFetcherService.class); // "document" is not registered
    private final ExcelTemplateAnalyzer excelAnalyzer = mock(ExcelTemplateAnalyzer.class);
    private final UUID documentTypeId = UUID.randomUUID();
    private TemplateMappingService service;
    private String tempKey;

    @BeforeEach
    void setUp() throws Exception {
        service = new TemplateMappingService(mock(SignatureService.class), mock(SignatureAnchorDetector.class),
                excelAnalyzer, mock(WordTemplateAnalyzer.class), dataFetcher, storage, templateRepository,
                versionRepository, mock(TemplateVersionMapper.class), documentTypeRepository,
                new ExcelWorkbookService(), new ExcelTemplateMetadataService());
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("alice", null, List.of()));
        tempKey = "templates/_tmp-analysis/" + segmentOf("alice") + "/" + UUID.randomUUID() + ".xlsx";

        byte[] bytes;
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.createSheet("Sheet1").createRow(0).createCell(0).setCellValue("Invoice No.");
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

    @ParameterizedTest
    @ValueSource(strings = { "number", "typeCode", "typeName", "version" })
    void aSupportedDocumentFieldIsWrittenAsItsPlaceholder(String field) throws Exception {
        service.createFromMapping(request("document." + field));

        ArgumentCaptor<byte[]> stored = ArgumentCaptor.forClass(byte[].class);
        verify(storage).uploadFile(stored.capture(), anyString(), anyString(),
                eq("templates/excel/" + documentTypeId));
        try (Workbook template = new XSSFWorkbook(new ByteArrayInputStream(stored.getValue()))) {
            assertThat(template.getSheet("Sheet1").getRow(0).getCell(1).getStringCellValue())
                    .isEqualTo("{{document." + field + "}}");
        }
        verify(versionRepository).save(any());
    }

    @Test
    void anUnknownDocumentFieldIsNotWritten() {
        assertThatThrownBy(() -> service.createFromMapping(request("document.nope")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unknown document field: nope");
        verify(versionRepository, never()).save(any());
    }

    private TemplateMappingRequest request(String tableField) {
        return new TemplateMappingRequest(tempKey, "EXCEL", "Invoice", documentTypeId, "EXCEL",
                Map.of("no", tableField), Map.of("no", "Sheet1!B1"), null, null, null, null, null);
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
