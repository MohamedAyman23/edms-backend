package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.apache.poi.ss.usermodel.Cell;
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
 * Whole-workbook characterization of flat Excel rendering: every cell's type, value or formula and wrap flag, and every
 * merged region in sheet order. The expected dumps were taken from the renderer before DE-16B Phase 0 and must not
 * change while the renderer is refactored.
 */
class ExcelTemplateRendererCharacterizationTest {

    private final ExcelTemplateMetadataService metadataService = mock(ExcelTemplateMetadataService.class);
    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(
            mock(FileStorageService.class), new ExcelWorkbookService(), metadataService);

    @Test
    void everyFlatTokenKindBlocksMergesAndFormulas() throws Exception {
        byte[] template = workbook(wb -> {
            Sheet s = wb.createSheet("Main");
            // header: document, runtime, collection, sum, scalar outside a block, unknown and malformed tokens
            text(s, 0, 0, "{{document.number}}");
            text(s, 0, 2, "{{document.typeName}} v{{document.version}} ({{document.typeCode}}) {{document.nope}}");
            text(s, 0, 3, "{{runtime:ref|N/A}} / {{runtime:who}} / {{runtime:blank|d\\nx}}");
            s.addMergedRegion(new CellRangeAddress(0, 0, 0, 1)); // A1:B1, token in the anchor
            text(s, 1, 0, "{{collection:items.name}}|{{collection:items.name|; }}|{{collection:items.name|\\n}}");
            text(s, 1, 1, "{{sum:items.qty}}");
            text(s, 1, 2, "Total: {{sum:items.qty}} of {{sum:nosuch.qty}}");
            text(s, 1, 3, "{{items.name}}");
            text(s, 1, 4, "{{nosuch.name}}|{{items.nosuch}}|{{not a token}}|{{items.big}}");
            text(s, 1, 5, "{{items.big}}");
            text(s, 1, 6, "{{items.qty}}");
            text(s, 1, 7, "{{items.tricky}}");
            text(s, 1, 9, "{{items.name}}");
            s.addMergedRegion(new CellRangeAddress(1, 2, 8, 9)); // I2:J3, token only in a non-anchor cell
            // 1-row block "items": tokens, a native formula, a merge within the row, another table's token
            text(s, 3, 0, "{{items.name}}");
            text(s, 3, 1, "{{items.qty}}");
            text(s, 3, 2, "{{items.name}}-{{items.big}}");
            s.getRow(3).createCell(3).setCellFormula("B4*2");
            text(s, 3, 4, "{{lines.code}}");
            text(s, 3, 5, "{{items.big}}");
            s.addMergedRegion(new CellRangeAddress(3, 3, 5, 6)); // F4:G4
            // 2-row block "lines" with a vertical merge over both rows
            text(s, 5, 0, "{{lines.code}}");
            text(s, 5, 1, "{{lines.amount}}");
            text(s, 6, 1, "{{lines.note}}");
            s.addMergedRegion(new CellRangeAddress(5, 6, 0, 0)); // A6:A7
            // empty block with a merge
            text(s, 8, 0, "{{empty.x}}");
            text(s, 8, 1, "keep");
            text(s, 8, 2, "{{empty.y}} tail");
            s.addMergedRegion(new CellRangeAddress(8, 8, 2, 3)); // C9:D9
            // formula tokens and native formulas below the blocks
            text(s, 10, 1, "{{formula:SUM(@items.qty)}}");
            text(s, 10, 2, "{{formula:SUM(@lines.amount)}}");
            text(s, 10, 3, "{{formula:SUM(@empty.x)+1}}");
            s.createRow(11).createCell(1).setCellFormula("SUM(B4:B5)");
            text(s, 12, 0, "{{items.name}} after");

            Sheet second = wb.createSheet("Second");
            text(second, 0, 0, "{{items.name}}");
            text(second, 1, 0, "{{items.name}}");
            text(second, 1, 1, "{{sum:lines.amount}}");
            text(second, 2, 0, "end");
        });
        blocks(new ExcelTemplateBlock("Main", 3, 3, "items"), new ExcelTemplateBlock("Main", 5, 6, "lines"),
                new ExcelTemplateBlock("Main", 8, 8, "empty"), new ExcelTemplateBlock("Second", 1, 1, "ITEMS"));

        DocumentContext context = context(Map.of("who", "Ann", "blank", " "),
                table("items",
                        row("name", "n1", "qty", 2, "big", new BigDecimal("1234567890.1234567"), "tricky", "{{items.name}}"),
                        row("name", "n2", "qty", new BigDecimal("3.5"), "big", 7L),
                        row("name", "n3", "qty", "x")),
                table("lines",
                        row("code", "L1", "amount", 10, "note", "first"),
                        row("code", "L2", "amount", 20.5, "note", "second")),
                table("empty"));

        try (Workbook out = render(template, context)) {
            assertThat(dump(out)).isEqualTo("""
                    # Main
                    merges [A1:B1, I2:J3, F4:G4, F5:G5, F6:G6, C13:D13, A8:A9, A10:A11]
                    A1 STRING "DOC-1"
                    C1 STRING "Type vV1.0 (TYPE) "
                    D1 STRING "N/A / Ann / d\\nx" [wrap]
                    A2 STRING "n1, n2, n3|n1; n2; n3|n1\\nn2\\nn3" [wrap]
                    B2 NUMERIC 5.5
                    C2 STRING "Total: 5.5 of 0"
                    D2 STRING "n1"
                    E2 STRING "||{{not a token}}|1234567890.1234567"
                    F2 STRING "1234567890.1234567"
                    G2 NUMERIC 2.0
                    H2 STRING "{{items.name}}"
                    I2 STRING "n1"
                    J2 STRING "{{items.name}}"
                    A4 STRING "n1"
                    B4 NUMERIC 2.0
                    C4 STRING "n1-1234567890.1234567"
                    D4 FORMULA B4*2 = NUMERIC:4.0
                    E4 STRING "L1"
                    F4 STRING "1234567890.1234567"
                    A5 STRING "n2"
                    B5 NUMERIC 3.5
                    C5 STRING "n2-7"
                    D5 FORMULA B5*2 = NUMERIC:7.0
                    E5 STRING "L1"
                    F5 NUMERIC 7.0
                    A6 STRING "n3"
                    B6 STRING "x"
                    C6 STRING "n3-"
                    D6 FORMULA B6*2 = ERROR:
                    E6 STRING "L1"
                    F6 STRING ""
                    A8 STRING "L1"
                    B8 NUMERIC 10.0
                    B9 STRING "first"
                    A10 STRING "L2"
                    B10 NUMERIC 20.5
                    B11 STRING "second"
                    A13 BLANK
                    B13 STRING "keep"
                    C13 BLANK
                    B15 FORMULA SUM(B4:B6) = NUMERIC:5.5
                    C15 FORMULA SUM(B8,B10) = NUMERIC:30.5
                    D15 FORMULA SUM(A13)+1 = NUMERIC:1.0
                    B16 FORMULA SUM(B4:B7) = NUMERIC:5.5
                    A17 STRING "n1 after"
                    # Second
                    merges []
                    A1 STRING "n1"
                    A2 STRING "n1"
                    B2 NUMERIC 30.5
                    A3 STRING "n2"
                    B3 NUMERIC 30.5
                    A4 STRING "n3"
                    B4 NUMERIC 30.5
                    A5 STRING "end"
                    """);
        }
    }

    @Test
    void multiRowBlocksWithMergesAndAnEmptyMultiRowBlock() throws Exception {
        byte[] template = workbook(wb -> {
            Sheet s = wb.createSheet("S");
            text(s, 0, 0, "Title {{document.number}}");
            s.addMergedRegion(new CellRangeAddress(0, 0, 0, 3)); // A1:D1
            // 3-row block "a"
            text(s, 1, 0, "{{a.name}}");
            s.addMergedRegion(new CellRangeAddress(1, 3, 0, 0)); // A2:A4, across the whole block
            text(s, 1, 1, "{{a.qty}}");
            s.getRow(1).createCell(2).setCellFormula("B2*10");
            text(s, 2, 1, "{{a.note}}");
            text(s, 2, 2, "{{a.name}}");
            s.addMergedRegion(new CellRangeAddress(2, 2, 1, 3)); // B3:D3, token also in a non-anchor cell
            text(s, 3, 1, "x{{a.note}}y");
            text(s, 3, 3, "{{a.name}}");
            // below: formula token, native total, a 2-row block with no records, aggregates
            text(s, 5, 1, "{{formula:SUM(@a.qty)}}");
            s.getRow(5).createCell(2).setCellFormula("SUM(C2:C4)");
            text(s, 6, 0, "{{b.k}}");
            s.addMergedRegion(new CellRangeAddress(6, 7, 0, 1)); // A7:B8
            text(s, 6, 2, "lit");
            text(s, 7, 2, "{{b.k}} and {{a.name}}");
            text(s, 8, 0, "{{sum:a.qty}}");
            text(s, 8, 1, "{{collection:b.k}}|{{collection:a.note|, }}");
        });
        blocks(new ExcelTemplateBlock("S", 1, 3, "a"), new ExcelTemplateBlock("S", 6, 7, "b"));

        DocumentContext context = context(Map.of(),
                table("a", row("name", "A", "qty", 1, "note", "na"), row("name", "B", "qty", 2, "note", "nb"),
                        row("name", "C", "qty", 3)),
                table("b"));

        try (Workbook out = render(template, context)) {
            assertThat(dump(out)).isEqualTo("""
                    # S
                    merges [A1:D1, A13:B14, A2:A4, B3:D3, A5:A7, B6:D6, A8:A10, B9:D9]
                    A1 STRING "Title DOC-1"
                    A2 STRING "A"
                    B2 NUMERIC 1.0
                    C2 FORMULA B2*10 = NUMERIC:10.0
                    B3 STRING "A"
                    C3 STRING "{{a.name}}"
                    B4 STRING "xnay"
                    D4 STRING "A"
                    A5 STRING "B"
                    B5 NUMERIC 2.0
                    C5 FORMULA B5*10 = NUMERIC:20.0
                    B6 STRING "B"
                    C6 STRING "{{a.name}}"
                    B7 STRING "xnby"
                    D7 STRING "B"
                    A8 STRING "C"
                    B8 NUMERIC 3.0
                    C8 FORMULA B8*10 = NUMERIC:30.0
                    B9 STRING "C"
                    C9 STRING "{{a.name}}"
                    B10 STRING "xy"
                    D10 STRING "C"
                    B12 FORMULA SUM(B2,B5,B8) = NUMERIC:6.0
                    C12 FORMULA SUM(C2:C4) = NUMERIC:10.0
                    A13 BLANK
                    C13 STRING "lit"
                    C14 BLANK
                    A15 NUMERIC 6.0
                    B15 STRING "|na, nb"
                    """);
        }
    }

    @Test
    void overlappingAndLargeMergedRegionsResolveTheFirstRegionInSheetOrder() throws Exception {
        byte[] template = workbook(wb -> {
            Sheet s = wb.createSheet("M");
            text(s, 0, 1, "{{t.v}}");
            text(s, 1, 1, "[{{t.v}}]");
            text(s, 4, 6, "anchor");
            text(s, 5, 7, "{{t.w}}");
            text(s, 40, 3, "{{t.v}}");
            // overlapping regions only a hand-edited file can hold (POI's checked add refuses them)
            s.addMergedRegionUnsafe(new CellRangeAddress(0, 0, 0, 2)); // A1:C1
            s.addMergedRegionUnsafe(new CellRangeAddress(0, 1, 1, 1)); // B1:B2
            s.addMergedRegion(new CellRangeAddress(4, 60, 6, 9)); // G5:J61, one large region
            s.addMergedRegion(new CellRangeAddress(40, 40, 0, 2)); // A41:C41, beside D41
        });
        blocks();

        DocumentContext context = context(Map.of(), table("t", row("v", "V", "w", "W")));

        try (Workbook out = render(template, context)) {
            assertThat(dump(out)).isEqualTo("""
                    # M
                    merges [A1:C1, B1:B2, G5:J61, A41:C41]
                    A1 STRING "V"
                    B1 STRING "[V]"
                    B2 STRING "[{{t.v}}]"
                    G5 STRING "W"
                    H6 STRING "{{t.w}}"
                    D41 STRING "V"
                    """);
        }
    }

    // A merged region whose top-left row holds no cell has no row object: the value is written to a new anchor row.
    @Test
    void aTokenInAMergedRegionWhoseAnchorRowDoesNotExistIsWrittenToTheAnchor() throws Exception {
        byte[] template = workbook(wb -> {
            Sheet s = wb.createSheet("M");
            text(s, 5, 7, "{{t.w}}");
            s.addMergedRegion(new CellRangeAddress(4, 6, 6, 8)); // G5:I7, no row 5 in the file
        });
        blocks();

        try (Workbook out = render(template, context(Map.of(), table("t", row("w", "W"))))) {
            assertThat(dump(out)).isEqualTo("""
                    # M
                    merges [G5:I7]
                    G5 STRING "W"
                    H6 STRING "{{t.w}}"
                    """);
        }
    }

    // The anchor cell is created before the row's cells are iterated, not while a later cell of the row is visited.
    @Test
    void aTokenInAMergedRegionWhoseAnchorCellDoesNotExistIsWrittenToTheAnchor() throws Exception {
        byte[] template = workbook(wb -> {
            Sheet s = wb.createSheet("M");
            text(s, 0, 1, "{{t.w}}");
            text(s, 0, 3, "after {{t.w}}");
            s.addMergedRegion(new CellRangeAddress(0, 0, 0, 1)); // A1:B1, no A1 cell in the file
        });
        blocks();

        try (Workbook out = render(template, context(Map.of(), table("t", row("w", "W"))))) {
            assertThat(dump(out)).isEqualTo("""
                    # M
                    merges [A1:B1]
                    A1 STRING "W"
                    B1 STRING "{{t.w}}"
                    D1 STRING "after W"
                    """);
        }
    }

    // ---------------------------------------------------------------- helpers

    private Workbook render(byte[] template, DocumentContext context) throws Exception {
        return new XSSFWorkbook(new ByteArrayInputStream(renderer.renderBytes(template, context)));
    }

    private void blocks(ExcelTemplateBlock... blocks) {
        when(metadataService.readMetadata(any())).thenReturn(new ExcelTemplateMetadata(1, List.of(blocks)));
    }

    private static byte[] workbook(Consumer<XSSFWorkbook> builder) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            builder.accept(wb);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void text(Sheet sheet, int row, int col, String value) {
        Row r = sheet.getRow(row) != null ? sheet.getRow(row) : sheet.createRow(row);
        r.createCell(col).setCellValue(value);
    }

    private static Map<String, Object> row(Object... keyValues) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            row.put((String) keyValues[i], keyValues[i + 1]);
        }
        return row;
    }

    @SafeVarargs
    private static TableData table(String name, Map<String, Object>... rows) {
        return new TableData(name, List.of(rows));
    }

    private static DocumentContext context(Map<String, String> runtime, TableData... tables) {
        return new DocumentContext("DOC-1", "TYPE", "Type", "PROCESSING", "V1.0", null, Map.of(),
                List.of(tables), runtime);
    }

    /** Every sheet: its merged regions in order, then every cell as ADDRESS TYPE value [wrap]. */
    static String dump(Workbook workbook) {
        StringBuilder out = new StringBuilder();
        for (Sheet sheet : workbook) {
            out.append("# ").append(sheet.getSheetName()).append('\n');
            List<String> merges = new ArrayList<>();
            sheet.getMergedRegions().forEach(region -> merges.add(region.formatAsString()));
            out.append("merges ").append(merges).append('\n');
            for (Row row : sheet) {
                for (Cell cell : row) {
                    out.append(cell.getAddress()).append(' ').append(cell.getCellType()).append(' ');
                    switch (cell.getCellType()) {
                        case STRING -> out.append('"').append(cell.getStringCellValue().replace("\n", "\\n")).append('"');
                        case NUMERIC -> out.append(cell.getNumericCellValue());
                        case FORMULA -> out.append(cell.getCellFormula()).append(" = ")
                                .append(cell.getCachedFormulaResultType()).append(':')
                                .append(switch (cell.getCachedFormulaResultType()) {
                                    case NUMERIC -> String.valueOf(cell.getNumericCellValue());
                                    case STRING -> cell.getStringCellValue();
                                    default -> "";
                                });
                        case BOOLEAN -> out.append(cell.getBooleanCellValue());
                        default -> {
                        }
                    }
                    if (cell.getCellStyle().getWrapText()) {
                        out.append(" [wrap]");
                    }
                    while (out.charAt(out.length() - 1) == ' ') { // a text block keeps no trailing spaces
                        out.setLength(out.length() - 1);
                    }
                    out.append('\n');
                }
            }
        }
        return out.toString();
    }
}
