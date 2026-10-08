package com.almanara.edms.document.template.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.document.engine.dto.AnalyzedTemplate;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.parser.ExcelTemplateAnalyzer;
import com.almanara.edms.document.engine.parser.WordTemplateAnalyzer;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.document.engine.service.SignatureAnchorDetector;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.dto.BlockMapping;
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
 * A repeating block the mapping cannot place (no sheet name, or a sheet the workbook does not have) used to be skipped
 * for its placeholders but still written to the _EDMS_META sheet. The template then validated and published, and every
 * generation failed with "Repeating block sheet not found: null". It must be refused when the template is created.
 */
class TemplateMappingBlockMetadataTest {

    private final FileStorageService storage = mock(FileStorageService.class);
    private final TemplateVersionRepository versionRepository = mock(TemplateVersionRepository.class);
    private final TemplateRepository templateRepository = mock(TemplateRepository.class);
    private final DocumentTypeRepository documentTypeRepository = mock(DocumentTypeRepository.class);
    private final DataFetcherService dataFetcher = mock(DataFetcherService.class);
    private final ExcelTemplateAnalyzer excelAnalyzer = mock(ExcelTemplateAnalyzer.class);
    private final ExcelTemplateMetadataService metadataService = new ExcelTemplateMetadataService();
    private final UUID documentTypeId = UUID.randomUUID();
    private TemplateMappingService service;
    private String tempKey;

    @BeforeEach
    void setUp() throws Exception {
        service = new TemplateMappingService(mock(SignatureService.class), mock(SignatureAnchorDetector.class),
                excelAnalyzer, mock(WordTemplateAnalyzer.class), dataFetcher, storage, templateRepository,
                versionRepository, mock(TemplateVersionMapper.class), documentTypeRepository,
                new ExcelWorkbookService(), metadataService);
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("alice", null, List.of()));
        tempKey = "templates/_tmp-analysis/" + segmentOf("alice") + "/" + UUID.randomUUID() + ".xlsm";

        byte[] bytes;
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Packing List");
            sheet.createRow(0).createCell(0).setCellValue("B/L NUMBER");
            sheet.createRow(2).createCell(0).setCellValue("container");
            workbook.write(out);
            bytes = out.toByteArray();
        }
        when(storage.downloadFile(tempKey))
                .thenReturn(new FileDownloadResponse(bytes, "t.xlsm", "application/octet-stream", bytes.length));
        when(storage.uploadFile(any(byte[].class), anyString(), anyString(), anyString())).thenAnswer(inv -> {
            String folder = inv.getArgument(3);
            return new FileUploadResponse(inv.getArgument(1), folder + "/" + inv.getArgument(1), null,
                    inv.getArgument(2), 1L, "ok");
        });
        when(dataFetcher.isTableRegistered(anyString())).thenReturn(true);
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
    @NullSource
    @ValueSource(strings = { "", "  ", "No Such Sheet" })
    void aBlockThatCannotBePlacedIsRefusedAndNoTemplateIsStored(String sheetName) {
        assertThatThrownBy(() -> service.createFromMapping(request(sheetName)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Repeating block sheet not found");

        // no working template was stored and no version was created, so nothing can be published and fail later
        verify(storage, never()).uploadFile(any(byte[].class), anyString(), anyString(),
                startsWith("templates/excel/"));
        verify(versionRepository, never()).save(any());
    }

    @Test
    void aValidBlockIsStoredAndStillRepeatsItsRowAtGeneration() throws Exception {
        service.createFromMapping(request("Packing List"));

        ArgumentCaptor<byte[]> stored = ArgumentCaptor.forClass(byte[].class);
        verify(storage).uploadFile(stored.capture(), anyString(), anyString(),
                eq("templates/excel/" + documentTypeId));
        try (Workbook template = new XSSFWorkbook(new ByteArrayInputStream(stored.getValue()))) {
            assertThat(metadataService.readMetadata(template).blocks())
                    .containsExactly(new ExcelTemplateMetadataService.ExcelTemplateBlock("Packing List", 2, 2,
                            "containers"));
        }

        ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
                new ExcelWorkbookService(), metadataService);
        try (Workbook result = new XSSFWorkbook(
                new ByteArrayInputStream(renderer.renderBytes(stored.getValue(), context())))) {
            Sheet sheet = result.getSheet("Packing List");
            assertThat(sheet.getRow(0).getCell(1).getStringCellValue()).isEqualTo("MEDU1234567");
            assertThat(sheet.getRow(2).getCell(0).getStringCellValue()).isEqualTo("MSCU1234565");
            assertThat(sheet.getRow(3).getCell(0).getStringCellValue()).isEqualTo("MSCU7654321");
        }
    }

    private TemplateMappingRequest request(String blockSheet) {
        BlockMapping block = new BlockMapping("containers", blockSheet, 2, 2, "containers",
                Map.of("0", "containerNumber"));
        return new TemplateMappingRequest(tempKey, "EXCEL", "Packing", documentTypeId, "EXCEL",
                Map.of("bl", "shipments.blNumber"), Map.of("bl", "Packing List!B1"), List.of(block), null, null,
                null, null);
    }

    private static DocumentContext context() {
        Map<String, Object> shipment = new LinkedHashMap<>();
        shipment.put("blNumber", "MEDU1234567");
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("containerNumber", "MSCU1234565");
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("containerNumber", "MSCU7654321");
        return new DocumentContext("E2E-0002", "PKL", "Packing List", "DRAFT", "V1.0", Instant.now(), Map.of(),
                List.of(new TableData("shipments", List.of(shipment)),
                        new TableData("containers", List.of(first, second))),
                Map.of());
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
