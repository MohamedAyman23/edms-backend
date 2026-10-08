package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.relation.RelationDefinition;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateBlock;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateMetadata;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.file.service.FileStorageService;

/**
 * DE-16B Phase 2: nested Excel master/detail, orders &gt; items &gt; lines (a test-only relation registry). An order
 * row shows {@code [order]}, an item row {@code [order, item]}, a line row {@code [order, item, line]}.
 */
class ExcelNestedMasterDetailTest {

    private static final String S = "S";

    /** orders.items and order_items.lines, plus order_items.notes for the two-branch case. */
    static final RelationRegistry REGISTRY = new RelationRegistry(List.of(
            new RelationDefinition("orders", "items", "order_items", "order", List.of()),
            new RelationDefinition("order_items", "lines", "item_lines", "item", List.of()),
            new RelationDefinition("order_items", "notes", "item_notes", "item", List.of())));

    private final ExcelTemplateMetadataService metadataService = mock(ExcelTemplateMetadataService.class);
    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
            new ExcelWorkbookService(), metadataService);

    @BeforeEach
    void nestedRegistry() {
        renderer.useRelationRegistry(REGISTRY);
    }

    /** Order row, item row, a line row that also shows its order and item, then a row below the block. */
    private byte[] orderItemLineTemplate() throws Exception {
        return workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, "{{orders.items.productName}}");
            text(s, 2, 0, "{{orders.orderNumber}}");
            text(s, 2, 1, "{{orders.items.productName}}");
            text(s, 2, 2, "{{orders.items.lines.text}}");
            text(s, 3, 0, "end");
        });
    }

    // ------------------------------------------------------------ shapes and scopes

    @Test
    void eachLevelRepeatsForTheRowsOfItsOwnParentAndALineRowShowsItsAncestors() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 2, "orders"));

        List<String> grid = render(orderItemLineTemplate(), orders(order("O1", 1,
                item("I1", 1, line("L1a", 1), line("L1b", 1)),
                item("I2", 1, line("L2a", 1), line("L2b", 1), line("L2c", 1)))));

        assertThat(grid).containsExactly("O1", "I1", "O1|I1|L1a", "O1|I1|L1b", "I2", "O1|I2|L2a", "O1|I2|L2b",
                "O1|I2|L2c", "end");
    }

    @Test
    void zeroChildrenAtAnyLevelGiveOneBlankRowOfThatLevelAndBelow() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 2, "orders"));

        List<String> grid = render(orderItemLineTemplate(), orders(order("O1", 1), order("O2", 2, item("I", 1))));

        assertThat(grid).containsExactly("O1", "", "O1||", "O2", "I", "O2|I|", "end");
    }

    @Test
    void aRunOfOnlyLineRowsRepeatsEveryLineOfEveryItem() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 0, 1, "{{orders.items.lines.text}}");
            text(s, 1, 0, "end");
        });
        blocks(new ExcelTemplateBlock(S, 0, 0, "orders"));

        List<String> grid = render(template, orders(
                order("O1", 1, item("I1", 1, line("L1", 1), line("L2", 1)), item("I2", 1, line("L3", 1))),
                order("O2", 2)));

        assertThat(grid).containsExactly("O1|L1", "O1|L2", "O1|L3", "O2|", "end");
    }

    @Test
    void itemHeaderAndFooterRowsShowOncePerItemAroundItsLines() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, "{{orders.items.productName}} head");
            text(s, 2, 0, "{{orders.items.lines.text}}");
            text(s, 3, 0, "{{orders.items.productName}} foot");
            text(s, 4, 0, "end");
        });
        blocks(new ExcelTemplateBlock(S, 0, 3, "orders"));

        List<String> grid = render(template, orders(order("O1", 1,
                item("I1", 1, line("La", 1), line("Lb", 1)), item("I2", 1, line("Lc", 1)))));

        assertThat(grid).containsExactly("O1", "I1 head", "La", "Lb", "I1 foot", "I2 head", "Lc", "I2 foot", "end");
    }

    @Test
    void aPathThatIsNotARegisteredRelationStaysLiteralInANestedBlock() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.items.productName}} {{orders.items.foo.bar}}");
            text(s, 0, 1, "{{orders.items.lines.text.more}}");
        });
        blocks(new ExcelTemplateBlock(S, 0, 0, "orders"));

        assertThat(render(template, orders(order("O1", 1, item("I1", 1), item("I2", 1)))))
                .containsExactly("I1 {{orders.items.foo.bar}}|{{orders.items.lines.text.more}}",
                        "I2 {{orders.items.foo.bar}}|{{orders.items.lines.text.more}}");
    }

    // ------------------------------------------------------------ aggregates

    @Test
    void relationAggregatesCoverTheActiveRowAtEveryDepth() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{sum:orders.items.lines.qty}}");
            text(s, 0, 1, "{{collection:orders.items.lines.text}}");
            text(s, 1, 0, "{{orders.orderNumber}}");
            text(s, 1, 1, "{{sum:orders.items.lines.qty}}");
            text(s, 1, 2, "{{collection:orders.items.lines.text|;}}");
            text(s, 1, 3, "{{sum:orders.total}}");
            text(s, 2, 0, "{{orders.items.productName}}");
            text(s, 2, 1, "{{sum:orders.items.lines.qty}}");
            text(s, 2, 2, "{{collection:orders.items.lines.text|;}}");
            text(s, 2, 3, "{{sum:orders.items.qty}}");
            text(s, 3, 0, "{{orders.items.lines.text}}");
            text(s, 3, 1, "{{sum:orders.items.lines.qty}}");
        });
        blocks(new ExcelTemplateBlock(S, 1, 3, "orders"));

        List<String> grid = render(template, orders(
                order("O1", 10, item("I1", 1, line("a", 1), line("b", 2)), item("I2", 2, line("c", 4))),
                order("O2", 20, item("I3", 5, line("d", 8)))));

        assertThat(grid).containsExactly(
                "15.0|a, b, c, d",
                "O1|7.0|a;b;c|30.0",
                "I1|3.0|a;b|3.0", "a|3.0", "b|3.0",
                "I2|4.0|c|3.0", "c|4.0",
                "O2|8.0|d|30.0",
                "I3|8.0|d|5.0", "d|8.0");
    }

    // ------------------------------------------------------------ limits

    @Test
    void theRenderedRowBudgetCountsBlankNestedRowsBeforeAnyRowMoves() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 2, "orders"));
        DocumentContext twoWithoutItems = orders(order("O1", 1), order("O2", 2));

        ReflectionTestUtils.setField(renderer, "maxRenderedRows", 5);
        assertThatThrownBy(() -> render(orderItemLineTemplate(), twoWithoutItems))
                .isInstanceOf(TemplateResourceLimitException.class)
                .hasMessage("Excel template expands to too many rows: 6 (maximum 5).");

        ReflectionTestUtils.setField(renderer, "maxRenderedRows", 6);
        assertThat(render(orderItemLineTemplate(), twoWithoutItems)).hasSize(7);
    }

    @Test
    void grandchildrenPastTheSheetRowLimitAreRefusedBeforeAnyRowIsPlannedOrMoved() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 2, "orders"));
        Map<String, Object> item = item("I", 1);
        item.put(ChildRows.keyFor("lines"), new ChildRows(Collections.nCopies(1_048_576, line("x", 1))));

        assertThatThrownBy(() -> render(orderItemLineTemplate(), orders(order("O1", 1, item))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Sheet 'S' would exceed the Excel limit of 1048576 rows: 1 records of the block of table"
                        + " 'orders' expand to 1048578 rows.");
    }

    // ------------------------------------------------------------ merges and formulas

    @Test
    void mergesWithinRowsOfOnePathRepeatWithThem() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, "{{orders.items.productName}}");
            text(s, 2, 0, "{{orders.items.lines.text}}");
            s.addMergedRegion(new CellRangeAddress(2, 2, 1, 2)); // B3:C3, one line row
            text(s, 3, 0, "qty {{orders.items.lines.qty}}");
            s.addMergedRegion(new CellRangeAddress(2, 3, 3, 3)); // D3:D4, both rows of the line run
        });
        blocks(new ExcelTemplateBlock(S, 0, 3, "orders"));

        try (Workbook out = renderWorkbook(template, orders(order("O1", 1,
                item("I1", 1, line("a", 1), line("b", 2)), item("I2", 1, line("c", 3)))))) {
            Sheet sheet = out.getSheet(S);
            assertThat(grid(sheet)).containsExactly("O1", "I1", "a", "qty 1", "b", "qty 2", "I2", "c", "qty 3");
            assertThat(sheet.getMergedRegions().stream().map(CellRangeAddress::formatAsString).toList())
                    .containsExactlyInAnyOrder("B3:C3", "D3:D4", "B5:C5", "D5:D6", "B8:C8", "D8:D9");
        }
    }

    @Test
    void aMergeFromAnItemRowOverItsLineRowsIsRefused() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.items.productName}}");
            text(s, 1, 1, "{{orders.items.lines.text}}");
            s.addMergedRegion(new CellRangeAddress(0, 1, 0, 0)); // A1:A2, item row and line row
        });
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));

        assertThatThrownBy(() -> render(template, orders(order("O1", 1, item("I1", 1, line("a", 1))))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Merged region S!A1:A2 crosses the boundary between master and detail rows");
    }

    @Test
    void nativeFormulasInCopiedLineRowsAreReAnchored() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, "{{orders.items.productName}}");
            text(s, 2, 0, "{{orders.items.lines.text}}");
            text(s, 2, 1, "{{orders.items.lines.qty}}");
            s.getRow(2).createCell(2).setCellFormula("B3*10");
        });
        blocks(new ExcelTemplateBlock(S, 0, 2, "orders"));

        try (Workbook out = renderWorkbook(template, orders(order("O1", 1,
                item("I1", 1, line("a", 1), line("b", 2)), item("I2", 1, line("c", 3)))))) {
            Sheet sheet = out.getSheet(S);
            assertThat(grid(sheet)).containsExactly("O1", "I1", "a|1.0|=B3*10", "b|2.0|=B4*10", "I2",
                    "c|3.0|=B6*10");
            assertThat(sheet.getRow(5).getCell(2).getNumericCellValue()).isEqualTo(30.0);
        }
    }

    @Test
    void aFlatFormulaReferenceToALineRowFieldIsRefused() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, "{{orders.items.lines.text}}");
            text(s, 1, 1, "{{orders.total}}");
            text(s, 3, 1, "{{formula:SUM(@orders.total)}}");
        });
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));

        assertThatThrownBy(() -> render(template, orders(order("O1", 1))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("refers to a field in a detail row")
                .hasMessageContaining("repeats once per items.lines row");
    }

    @Test
    void aNestedRelationReferenceInAFormulaIsRefused() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.items.lines.text}}");
            text(s, 2, 0, "{{formula:SUM(@orders.items.lines.qty)}}");
        });
        blocks(new ExcelTemplateBlock(S, 0, 0, "orders"));

        assertThatThrownBy(() -> render(template, orders(order("O1", 1))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Relation references in formulas are not supported yet: @orders.items.lines.qty at S!A3.");
    }

    @Test
    void aRowNamingTwoBranchesBelowTheSameItemIsRefused() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.items.productName}} {{orders.items.lines.text}}");
            text(s, 0, 1, "{{orders.items.notes.text}}");
        });
        blocks(new ExcelTemplateBlock(S, 0, 0, "orders"));

        assertThatThrownBy(() -> render(template, orders(order("O1", 1))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(SIBLING_MESSAGE);
    }

    /** The two-branch refusal of {@link #aRowNamingTwoBranchesBelowTheSameItemIsRefused} (the analyzer's too). */
    static final String SIBLING_MESSAGE = "Row S!1 of the repeating block of table 'orders' names more than one"
            + " relation [items, items.lines, items.notes]; a detail row repeats for exactly one relation path.";

    // ------------------------------------------------------------ helpers

    @SafeVarargs
    private static Map<String, Object> order(String number, int total, Map<String, Object>... items) {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("orderNumber", number);
        order.put("total", total);
        order.put(ChildRows.keyFor("items"), new ChildRows(List.of(items)));
        return order;
    }

    @SafeVarargs
    private static Map<String, Object> item(String product, int qty, Map<String, Object>... lines) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("productName", product);
        item.put("qty", qty);
        item.put(ChildRows.keyFor("lines"), new ChildRows(List.of(lines)));
        return item;
    }

    private static Map<String, Object> line(String text, int qty) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("text", text);
        line.put("qty", qty);
        return line;
    }

    @SafeVarargs
    private static DocumentContext orders(Map<String, Object>... orders) {
        return new DocumentContext("DOC-1", "TYPE", "Type", "PROCESSING", "V1.0", null, Map.of(),
                List.of(new TableData("orders", List.of(orders))), Map.of());
    }

    private void blocks(ExcelTemplateBlock... blocks) {
        when(metadataService.readMetadata(any())).thenReturn(new ExcelTemplateMetadata(1, List.of(blocks)));
    }

    private List<String> render(byte[] template, DocumentContext context) throws Exception {
        try (Workbook out = renderWorkbook(template, context)) {
            return grid(out.getSheet(S));
        }
    }

    private Workbook renderWorkbook(byte[] template, DocumentContext context) throws Exception {
        return new XSSFWorkbook(new ByteArrayInputStream(renderer.renderBytes(template, context)));
    }

    private static byte[] workbook(Consumer<Sheet> builder) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            builder.accept(wb.createSheet(S));
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void text(Sheet sheet, int row, int col, String value) {
        Row r = sheet.getRow(row) != null ? sheet.getRow(row) : sheet.createRow(row);
        r.createCell(col).setCellValue(value);
    }

    /** Every row from the first to the last as its cells' values joined by "|" (formulas as "=formula"). */
    private static List<String> grid(Sheet sheet) {
        List<String> rows = new ArrayList<>();
        for (int r = 0; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            List<String> cells = new ArrayList<>();
            for (int c = 0; row != null && c < row.getLastCellNum(); c++) {
                Cell cell = row.getCell(c);
                cells.add(cell == null ? "" : switch (cell.getCellType()) {
                    case STRING -> cell.getStringCellValue();
                    case NUMERIC -> String.valueOf(cell.getNumericCellValue());
                    case FORMULA -> "=" + cell.getCellFormula();
                    default -> "";
                });
            }
            rows.add(String.join("|", cells));
        }
        return rows;
    }
}
