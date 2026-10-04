package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateBlock;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateMetadata;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.file.service.FileStorageService;

/**
 * The token pass must not do work per token cell that grows with the size of the workbook: finding a cell's merged
 * anchor, the block record a row shows, or a flat total. A generous time bound catches a quadratic regression.
 */
class ExcelTemplateRendererScaleTest {

    private static final int RECORDS = 5_000;
    private static final int MERGES = 2_000;

    private final ExcelTemplateMetadataService metadataService = mock(ExcelTemplateMetadataService.class);
    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(
            mock(FileStorageService.class), new ExcelWorkbookService(), metadataService);

    @Test
    void manyTokenCellsBesideManyMergedRegionsAndBlocksRenderInLinearTime() throws Exception {
        byte[] template;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("S");
            Row row = sheet.createRow(0);
            row.createCell(0).setCellValue("{{a.name}}");
            row.createCell(1).setCellValue("{{a.qty}}");
            row.createCell(2).setCellValue("#{{a.name}} of {{collection:b.code}} = {{sum:a.qty}}");
            row.createCell(3).setCellValue("{{sum:a.qty}}");
            for (int b = 0; b < 50; b++) { // many small blocks below, to look rows up among
                sheet.createRow(2 + b).createCell(0).setCellValue("{{b.code}}");
            }
            for (int m = 0; m < MERGES; m++) { // static layout merges, away from every token cell
                sheet.addMergedRegion(new CellRangeAddress(100 + m, 100 + m, 5, 6));
            }
            wb.write(out);
            template = out.toByteArray();
        }
        List<ExcelTemplateBlock> blocks = new ArrayList<>();
        blocks.add(new ExcelTemplateBlock("S", 0, 0, "a"));
        for (int b = 0; b < 50; b++) {
            blocks.add(new ExcelTemplateBlock("S", 2 + b, 2 + b, "b"));
        }
        when(metadataService.readMetadata(any())).thenReturn(new ExcelTemplateMetadata(1, blocks));

        List<Map<String, Object>> rows = new ArrayList<>();
        for (int k = 0; k < RECORDS; k++) {
            rows.add(Map.of("name", "n" + k, "qty", 1));
        }
        DocumentContext context = new DocumentContext("DOC-1", "TYPE", "Type", "PROCESSING", "V1.0", null,
                Map.of(), List.of(new TableData("a", rows), new TableData("b", List.of(Map.of("code", "B")))),
                Map.of());

        byte[] rendered = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> renderer.renderBytes(template, context));

        try (Workbook out = new XSSFWorkbook(new ByteArrayInputStream(rendered))) {
            Sheet sheet = out.getSheet("S");
            Row last = sheet.getRow(RECORDS - 1);
            assertThat(last.getCell(0).getStringCellValue()).isEqualTo("n" + (RECORDS - 1));
            assertThat(last.getCell(2).getStringCellValue()).isEqualTo("#n" + (RECORDS - 1) + " of B = " + RECORDS);
            assertThat(last.getCell(3).getNumericCellValue()).isEqualTo(RECORDS);
            assertThat(sheet.getRow(RECORDS + 1 + 49).getCell(0).getStringCellValue()).isEqualTo("B");
            assertThat(sheet.getNumMergedRegions()).isEqualTo(MERGES);
        }
    }
}
