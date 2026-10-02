package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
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

class ExcelTemplateRendererTest {

    private static final String SHEET = "Items";

    private final ExcelTemplateMetadataService metadataService = mock(ExcelTemplateMetadataService.class);
    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(
            mock(FileStorageService.class), new ExcelWorkbookService(), metadataService);

    // D06: a block below an expanded block must be filled at its shifted position
    @Test
    void laterBlockIsFilledAtItsExpandedPosition() throws Exception {
        byte[] template = workbook(sheet -> {
            text(sheet, 0, 0, "Header");
            text(sheet, 1, 0, "{{a.name}}");
            text(sheet, 2, 0, "Middle");
            text(sheet, 3, 0, "{{b.code}}");
            text(sheet, 4, 0, "{{b.label}}");
        });
        blocks(new ExcelTemplateBlock(SHEET, 1, 1, "a"), new ExcelTemplateBlock(SHEET, 3, 4, "b"));

        DocumentContext context = context(
                table("a", row("name", "a0"), row("name", "a1"), row("name", "a2")),
                table("b", row("code", "b0", "label", "l0"), row("code", "b1", "label", "l1")));

        try (Workbook out = render(template, context)) {
            assertThat(columnA(out.getSheet(SHEET))).containsExactly(
                    "Header", "a0", "a1", "a2", "Middle", "b0", "l0", "b1", "l1");
        }
    }

    // D06: a 2-row block with 3 records pushes the next block down by 4 rows
    @Test
    void blockAfterMultiRowBlockIsShiftedByAddedRows() throws Exception {
        byte[] template = workbook(sheet -> {
            text(sheet, 0, 0, "Header");
            text(sheet, 1, 0, "{{a.name}}");
            text(sheet, 2, 0, "{{a.label}}");
            text(sheet, 3, 0, "Middle");
            text(sheet, 4, 0, "{{b.code}}");
        });
        blocks(new ExcelTemplateBlock(SHEET, 1, 2, "a"), new ExcelTemplateBlock(SHEET, 4, 4, "b"));

        DocumentContext context = context(
                table("a", row("name", "a0", "label", "l0"), row("name", "a1", "label", "l1"),
                        row("name", "a2", "label", "l2")),
                table("b", row("code", "b0")));

        try (Workbook out = render(template, context)) {
            List<String> rows = columnA(out.getSheet(SHEET));
            assertThat(rows).containsExactly(
                    "Header", "a0", "l0", "a1", "l1", "a2", "l2", "Middle", "b0");
            assertThat(rows.indexOf("b0")).isEqualTo(4 + 4);
        }
    }

    // D06: an empty block adds no rows, so the next block keeps its template position
    @Test
    void blockAfterEmptyBlockKeepsItsPosition() throws Exception {
        byte[] template = workbook(sheet -> {
            text(sheet, 0, 0, "Header");
            text(sheet, 1, 0, "{{a.name}}");
            text(sheet, 2, 0, "Middle");
            text(sheet, 3, 0, "{{b.code}}");
        });
        blocks(new ExcelTemplateBlock(SHEET, 1, 1, "a"), new ExcelTemplateBlock(SHEET, 3, 3, "b"));

        DocumentContext context = context(table("a"), table("b", row("code", "b0")));

        try (Workbook out = render(template, context)) {
            assertThat(columnA(out.getSheet(SHEET))).containsExactly("Header", "", "Middle", "b0");
        }
    }

    // D07 + snapshot-after-shift: copies keep string literals intact and point at
    // cells below the block at their post-shift location
    @Test
    void copiedFormulasAreShiftedFormulaAware() throws Exception {
        byte[] template = workbook(sheet -> {
            text(sheet, 1, 0, "{{a.name}}");
            sheet.getRow(1).createCell(1).setCellFormula("IF(C2>0,C2*$F$4,\"A2\")");
            sheet.createRow(3).createCell(5).setCellValue(10); // F4, below the block
        });
        blocks(new ExcelTemplateBlock(SHEET, 1, 1, "a"));

        DocumentContext context = context(table("a", row("name", "x"), row("name", "y"), row("name", "z")));

        try (Workbook out = render(template, context)) {
            Sheet sheet = out.getSheet(SHEET);
            // F4 moved down by 2 rows (to F6); every copy must reference it there
            assertThat(sheet.getRow(5).getCell(5).getNumericCellValue()).isEqualTo(10);
            assertThat(sheet.getRow(1).getCell(1).getCellFormula()).isEqualTo("IF(C2>0,C2*$F$6,\"A2\")");
            assertThat(sheet.getRow(2).getCell(1).getCellFormula()).isEqualTo("IF(C3>0,C3*$F$6,\"A2\")");
            assertThat(sheet.getRow(3).getCell(1).getCellFormula()).isEqualTo("IF(C4>0,C4*$F$6,\"A2\")");
        }
    }

    // Supported totals pattern: a range that reaches one row past the block grows
    // with the expansion, and its cached value is refreshed before writing (R3)
    @Test
    void totalsRangeEndingBelowBlockGrowsAndIsRecalculated() throws Exception {
        byte[] template = workbook(sheet -> {
            text(sheet, 1, 1, "{{a.qty}}");
            sheet.createRow(2); // spacer row directly below the block
            sheet.createRow(3).createCell(1).setCellFormula("SUM(B2:B3)");
        });
        blocks(new ExcelTemplateBlock(SHEET, 1, 1, "a"));

        DocumentContext context = context(table("a", row("qty", 1), row("qty", 2), row("qty", 3)));

        try (Workbook out = render(template, context)) {
            Cell total = out.getSheet(SHEET).getRow(5).getCell(1);
            assertThat(total.getCellFormula()).isEqualTo("SUM(B2:B5)");
            assertThat(total.getNumericCellValue()).isEqualTo(6.0);
        }
    }

    // Blocks that overlap would corrupt each other's rows; reject them up front
    @Test
    void overlappingBlocksAreRejected() throws Exception {
        byte[] template = workbook(sheet -> {
            text(sheet, 1, 0, "{{a.name}}");
            text(sheet, 2, 0, "{{b.name}}");
        });
        blocks(new ExcelTemplateBlock(SHEET, 1, 2, "a"), new ExcelTemplateBlock(SHEET, 2, 2, "b"));

        DocumentContext context = context(table("a", row("name", "x")), table("b", row("name", "y")));

        assertThatThrownBy(() -> renderer.renderBytes(template, context))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("overlap");
    }

    // D08: null values in a SUM token used to throw NullPointerException
    @Test
    void sumTokenSkipsNullValues() throws Exception {
        byte[] template = workbook(sheet -> text(sheet, 0, 0, "Total {{sum:a.amount}}"));
        blocks();

        Map<String, Object> nullAmount = new HashMap<>();
        nullAmount.put("amount", null);
        DocumentContext context = context(table("a", row("amount", 10), nullAmount, row("amount", "5")));

        try (Workbook out = render(template, context)) {
            assertThat(out.getSheet(SHEET).getRow(0).getCell(0).getStringCellValue()).isEqualTo("Total 15.0");
        }
    }

    // ---------- helpers ----------

    private Workbook render(byte[] template, DocumentContext context) throws Exception {
        return new XSSFWorkbook(new ByteArrayInputStream(renderer.renderBytes(template, context)));
    }

    private void blocks(ExcelTemplateBlock... blocks) {
        when(metadataService.readMetadata(any())).thenReturn(new ExcelTemplateMetadata(1, List.of(blocks)));
    }

    private static byte[] workbook(Consumer<Sheet> builder) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            builder.accept(wb.createSheet(SHEET));
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void text(Sheet sheet, int row, int col, String value) {
        Row r = sheet.getRow(row) != null ? sheet.getRow(row) : sheet.createRow(row);
        r.createCell(col).setCellValue(value);
    }

    private static List<String> columnA(Sheet sheet) {
        List<String> values = new ArrayList<>();
        for (int r = 0; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            values.add(row == null || row.getCell(0) == null ? null : row.getCell(0).getStringCellValue());
        }
        return values;
    }

    private static Map<String, Object> row(Object... keyValues) {
        Map<String, Object> row = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            row.put((String) keyValues[i], keyValues[i + 1]);
        }
        return row;
    }

    @SafeVarargs
    private static TableData table(String name, Map<String, Object>... rows) {
        return new TableData(name, List.of(rows));
    }

    private static DocumentContext context(TableData... tables) {
        return new DocumentContext("DOC-1", "TYPE", "Type", "PROCESSING", "V1.0", null, Map.of(),
                List.of(tables), Map.of());
    }
}
