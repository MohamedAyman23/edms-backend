package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateBlock;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateMetadata;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.file.service.FileStorageService;

/** E1: block expansion never pushes a sheet past Excel's row limit, and normal expansion is unchanged. */
class ExcelTemplateRendererRowLimitTest {

    private final ExcelTemplateMetadataService metadata = new ExcelTemplateMetadataService();
    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
            new ExcelWorkbookService(), metadata);

    /** A sheet whose repeating block spans rows [0, height-1]; only the first row holds the token. */
    private byte[] template(int height) throws Exception {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Sheet1");
            sheet.createRow(0).createCell(0).setCellValue("{{items.name}}");
            metadata.writeMetadata(workbook,
                    new ExcelTemplateMetadata(1, List.of(new ExcelTemplateBlock("Sheet1", 0, height - 1, "items"))));
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private DocumentContext context(int records) {
        List<Map<String, Object>> rows = new ArrayList<>(records);
        for (int i = 0; i < records; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", "item-" + i);
            rows.add(row);
        }
        return new DocumentContext("N1", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(), Map.of(),
                List.of(new TableData("items", rows)), Map.of());
    }

    @Test
    void anExpansionPastTheExcelRowLimitIsRejectedBeforeAnyRowIsMoved() throws Exception {
        // 1,100 records x 1,000 rows each = ~1.1M rows > 1,048,576
        byte[] template = template(1000);

        assertThatThrownBy(() -> renderer.renderBytes(template, context(1100)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Excel limit of 1048576 rows").hasMessageContaining("Sheet1");
    }

    @Test
    void anExpansionThatWouldOverflowIntegerArithmeticIsRejectedToo() throws Exception {
        byte[] template = template(100_000);

        assertThatThrownBy(() -> renderer.renderBytes(template, context(50_000)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Excel limit");
    }

    @Test
    void normalExpansionIsUnchanged() throws Exception {
        byte[] result = renderer.renderBytes(template(1), context(3));

        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(result))) {
            Sheet sheet = workbook.getSheet("Sheet1");
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("item-0");
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).isEqualTo("item-1");
            assertThat(sheet.getRow(2).getCell(0).getStringCellValue()).isEqualTo("item-2");
        }
    }

    // ------------------------------------------------------------ DE-04: the shared rendered-row limit

    @Test
    void anExpansionPastTheRenderedRowLimitIsRejectedBeforeAnyRowIsMoved() throws Exception {
        org.springframework.test.util.ReflectionTestUtils.setField(renderer, "maxRenderedRows", 5);

        // 3 records x 2 rows = 6 > 5
        assertThatThrownBy(() -> renderer.renderBytes(template(2), context(3)))
                .isInstanceOf(com.almanara.edms.document.engine.exception.TemplateResourceLimitException.class)
                .hasMessageContaining("Excel template expands to too many rows: 6 (maximum 5)");
    }

    @Test
    void anExpansionWithinTheRenderedRowLimitIsUnchanged() throws Exception {
        org.springframework.test.util.ReflectionTestUtils.setField(renderer, "maxRenderedRows", 6);

        byte[] result = renderer.renderBytes(template(2), context(3));

        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(result))) {
            Sheet sheet = workbook.getSheet("Sheet1");
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("item-0");
            assertThat(sheet.getRow(2).getCell(0).getStringCellValue()).isEqualTo("item-1");
            assertThat(sheet.getRow(4).getCell(0).getStringCellValue()).isEqualTo("item-2");
        }
    }
}
