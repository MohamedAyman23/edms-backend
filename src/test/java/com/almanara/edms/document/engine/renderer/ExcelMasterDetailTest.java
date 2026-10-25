package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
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

/** DE-16B Phase 1: one-level Excel master/detail blocks ({@code {{orders.items.productName}}} in an orders block). */
class ExcelMasterDetailTest {

    private static final String S = "S";

    private final FileStorageService storage = mock(FileStorageService.class);
    private final ExcelTemplateMetadataService metadataService = mock(ExcelTemplateMetadataService.class);
    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(storage, new ExcelWorkbookService(),
            metadataService);

    /** Master row "number | Total total", detail row "number | product | qty", then a footer. */
    private byte[] masterDetailTemplate() throws Exception {
        return workbook(s -> {
            text(s, 0, 0, "Header");
            text(s, 1, 0, "{{orders.orderNumber}}");
            text(s, 1, 1, "Total {{orders.total}}");
            text(s, 2, 0, "{{orders.orderNumber}}");
            text(s, 2, 1, "{{orders.items.productName}}");
            text(s, 2, 2, "{{orders.items.qty}}");
            text(s, 3, 0, "Footer {{document.number}}");
        });
    }

    // ------------------------------------------------------------ master/detail shapes

    @Test
    void oneParentWithThreeChildrenRepeatsTheDetailRowPerChildAndShowsTheParentInEach() throws Exception {
        blocks(new ExcelTemplateBlock(S, 1, 2, "orders"));

        List<String> grid = render(masterDetailTemplate(),
                orders(order("O1", 100, item("A1", 1), item("A2", 2), item("A3", 3))));

        assertThat(grid).containsExactly("Header", "O1|Total 100", "O1|A1|1.0", "O1|A2|2.0", "O1|A3|3.0",
                "Footer DOC-1");
    }

    @Test
    void parentsWithZeroOneAndThreeChildrenGetOneBlankDetailRowNoCopyAndThreeRows() throws Exception {
        blocks(new ExcelTemplateBlock(S, 1, 2, "orders"));

        List<String> grid = render(masterDetailTemplate(), orders(order("O1", 10), order("O2", 20, item("B1", 5)),
                order("O3", 30, item("C1", 1), item("C2", 2), item("C3", 3))));

        assertThat(grid).containsExactly("Header", "O1|Total 10", "O1||", "O2|Total 20", "O2|B1|5.0",
                "O3|Total 30", "O3|C1|1.0", "O3|C2|2.0", "O3|C3|3.0", "Footer DOC-1");
    }

    @Test
    void aRelationThatWasNotSelectedIsZeroChildren() throws Exception {
        blocks(new ExcelTemplateBlock(S, 1, 2, "orders"));
        Map<String, Object> withoutItems = new LinkedHashMap<>(Map.of("orderNumber", "O1", "total", 1));

        List<String> grid = render(masterDetailTemplate(), orders(withoutItems));

        assertThat(grid).containsExactly("Header", "O1|Total 1", "O1||", "Footer DOC-1");
    }

    @Test
    void aBlockOfOnlyDetailRowsIsOneRowPerChildOfEveryParent() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 0, 1, "{{orders.items.productName}}");
            text(s, 1, 0, "end");
        });
        blocks(new ExcelTemplateBlock(S, 0, 0, "orders"));

        List<String> grid = render(template, orders(order("O1", 1, item("A1", 1), item("A2", 2)), order("O2", 2),
                order("O3", 3, item("C1", 1))));

        assertThat(grid).containsExactly("O1|A1", "O1|A2", "O2|", "O3|C1", "end");
    }

    @Test
    void aMultiRowDetailRunRepeatsAsAGroup() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, "{{orders.items.productName}}");
            text(s, 2, 0, "qty {{orders.items.qty}}");
            text(s, 3, 0, "end");
        });
        blocks(new ExcelTemplateBlock(S, 0, 2, "orders"));

        List<String> grid = render(template, orders(order("O1", 1, item("A1", 1), item("A2", 2))));

        assertThat(grid).containsExactly("O1", "A1", "qty 1", "A2", "qty 2", "end");
    }

    @Test
    void aParentSelectedTwiceRepeatsWithItsChildren() throws Exception {
        blocks(new ExcelTemplateBlock(S, 1, 2, "orders"));
        Map<String, Object> o1 = order("O1", 5, item("A1", 1), item("A2", 2));

        List<String> grid = render(masterDetailTemplate(), orders(o1, o1));

        assertThat(grid).containsExactly("Header", "O1|Total 5", "O1|A1|1.0", "O1|A2|2.0", "O1|Total 5", "O1|A1|1.0",
                "O1|A2|2.0", "Footer DOC-1");
    }

    @Test
    void aDetailRowBeforeTheMasterRowReplacesTheTemplateRowsCleanly() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.items.productName}}");
            text(s, 0, 1, "{{orders.items.qty}}");
            s.getRow(0).createCell(2).setCellFormula("B1*2");
            text(s, 1, 0, "{{orders.orderNumber}} done");
            text(s, 1, 3, "master only");
        });
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));

        try (Workbook out = renderWorkbook(template, orders(order("O1", 1, item("A1", 1), item("A2", 2))))) {
            Sheet sheet = out.getSheet(S);
            assertThat(grid(sheet)).containsExactly("A1|1.0|=B1*2", "A2|2.0|=B2*2", "O1 done|||master only");
            assertThat(sheet.getRow(1).getCell(2).getNumericCellValue()).isEqualTo(4.0);
        }
    }

    @Test
    void laterBlocksOnTheSameSheetAndRowsBelowKeepTheirPlace() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, "{{orders.items.productName}}");
            text(s, 2, 0, "mid");
            text(s, 3, 0, "{{customers.name}}");
            text(s, 4, 0, "end");
        });
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"), new ExcelTemplateBlock(S, 3, 3, "customers"));

        List<String> grid = render(template, context(table("orders", order("O1", 1, item("A1", 1), item("A2", 2)),
                order("O2", 2, item("B1", 1))), table("customers", Map.of("name", "C1"), Map.of("name", "C2"))));

        assertThat(grid).containsExactly("O1", "A1", "A2", "O2", "B1", "mid", "C1", "C2", "end");
    }

    @Test
    void independentBlocksOnDifferentSheetsExpandSeparately() throws Exception {
        byte[] template = workbook(wb -> {
            Sheet first = wb.createSheet(S);
            text(first, 0, 0, "{{customers.name}}");
            text(first, 1, 0, "end");
            Sheet second = wb.createSheet("D");
            text(second, 0, 0, "{{orders.orderNumber}}");
            text(second, 1, 0, "{{orders.items.productName}}");
            text(second, 2, 0, "end");
        }, true);
        blocks(new ExcelTemplateBlock(S, 0, 0, "customers"), new ExcelTemplateBlock("D", 0, 1, "orders"));

        try (Workbook out = renderWorkbook(template, context(
                table("orders", order("O1", 1, item("A1", 1), item("A2", 2))),
                table("customers", Map.of("name", "C1"), Map.of("name", "C2"), Map.of("name", "C3"))))) {
            assertThat(grid(out.getSheet(S))).containsExactly("C1", "C2", "C3", "end");
            assertThat(grid(out.getSheet("D"))).containsExactly("O1", "A1", "A2", "end");
        }
    }

    @Test
    void aPathThatIsNotARegisteredRelationStaysLiteral() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}} {{orders.foo.bar}}");
            text(s, 0, 1, "{{orders.foo.bar}}");
            text(s, 0, 2, "{{document.a.b}}");
        });
        blocks(new ExcelTemplateBlock(S, 0, 0, "orders"));

        assertThat(render(template, orders(order("O1", 1))))
                .containsExactly("O1 {{orders.foo.bar}}|{{orders.foo.bar}}|{{document.a.b}}");
    }

    // ------------------------------------------------------------ aggregates

    @Test
    void relationAggregatesCoverTheRowsRecordInsideItsBlockAndEveryRecordOutsideFlatOnesStayDocumentWide()
            throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{sum:orders.items.qty}}");
            text(s, 0, 1, "{{collection:orders.items.productName}}");
            text(s, 1, 0, "{{orders.orderNumber}}");
            text(s, 1, 1, "{{sum:orders.items.qty}}");
            text(s, 1, 2, "{{collection:orders.items.productName|; }}");
            text(s, 1, 3, "{{sum:orders.total}}");
            text(s, 2, 0, "{{orders.items.productName}}");
            text(s, 2, 1, "sub {{sum:orders.items.qty}}");
        });
        blocks(new ExcelTemplateBlock(S, 1, 2, "orders"));

        List<String> grid = render(template, orders(order("O1", 100, item("A1", 1), item("A2", 2)),
                order("O2", 200, item("B1", 5)), order("O3", 300)));

        assertThat(grid).containsExactly("8.0|A1, A2, B1", "O1|3.0|A1; A2|600.0", "A1|sub 3", "A2|sub 3",
                "O2|5.0|B1|600.0", "B1|sub 5", "O3|0.0||600.0", "|sub 0");
    }

    // ------------------------------------------------------------ layout errors

    @Test
    void aRowNamingTwoRelationsIsRefused() throws Exception {
        renderer.useRelationRegistry(registry(relation("orders", "items", "order_items"),
                relation("orders", "notes", "order_notes")));
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.items.productName}}");
            text(s, 0, 1, "{{orders.notes.text}}");
        });
        blocks(new ExcelTemplateBlock(S, 0, 0, "orders"));

        assertThatThrownBy(() -> render(template, orders(order("O1", 1))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("names more than one relation [items, notes]");
    }

    @Test
    void aRelationOfAnotherTableInABlockRowIsRefused() throws Exception {
        byte[] template = workbook(s -> text(s, 0, 0, "{{customers.name}} {{orders.items.productName}}"));
        blocks(new ExcelTemplateBlock(S, 0, 0, "customers"));

        assertThatThrownBy(() -> render(template, context(table("customers", Map.of("name", "C")))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Relation field {{orders.items.productName}} at S!A1 belongs to table 'orders' but its row"
                        + " is in a repeating block of table 'customers'.");
    }

    @Test
    void aScalarRelationFieldOutsideAnyDetailRowIsRefused() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.items.productName}}");
            text(s, 1, 0, "{{orders.orderNumber}}");
        });
        blocks(new ExcelTemplateBlock(S, 1, 1, "orders"));

        assertThatThrownBy(() -> render(template, orders(order("O1", 1, item("A1", 1)))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Relation field {{orders.items.productName}} at S!A1 must be in a detail row of a repeating"
                        + " block of table 'orders'.");
    }

    // Phase 2: a registered nested path is no longer refused; it repeats per grandchild (ExcelNestedMasterDetailTest).
    @Test
    void aNestedRelationPathExpandsSinceNestedDetailRowsAreSupported() throws Exception {
        renderer.useRelationRegistry(registry(relation("orders", "items", "order_items"),
                relation("order_items", "lines", "item_lines")));
        byte[] template = workbook(s -> text(s, 0, 0, "{{orders.items.lines.text}}"));
        blocks(new ExcelTemplateBlock(S, 0, 0, "orders"));
        Map<String, Object> item = item("A1", 1);
        item.put(ChildRows.keyFor("lines"), new ChildRows(List.of(Map.of("text", "x"), Map.of("text", "y"))));

        assertThat(render(template, orders(order("O1", 1, item)))).containsExactly("x", "y");
    }

    @Test
    void aMergeAcrossTheMasterDetailBoundaryIsRefused() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 1, "{{orders.items.productName}}");
            s.addMergedRegion(new CellRangeAddress(0, 1, 0, 0)); // A1:A2, master and detail row
        });
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));

        assertThatThrownBy(() -> render(template, orders(order("O1", 1, item("A1", 1)))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Merged region S!A1:A2 crosses the boundary between master and detail rows");
    }

    // ------------------------------------------------------------ limits

    @Test
    void theRenderedRowBudgetCountsBlankDetailRowsAndIsCheckedBeforeExpansion() throws Exception {
        blocks(new ExcelTemplateBlock(S, 1, 2, "orders"));
        DocumentContext threeWithoutChildren = orders(order("O1", 1), order("O2", 2), order("O3", 3));

        ReflectionTestUtils.setField(renderer, "maxRenderedRows", 5);
        assertThatThrownBy(() -> render(masterDetailTemplate(), threeWithoutChildren))
                .isInstanceOf(TemplateResourceLimitException.class)
                .hasMessage("Excel template expands to too many rows: 6 (maximum 5).");

        ReflectionTestUtils.setField(renderer, "maxRenderedRows", 6);
        assertThat(render(masterDetailTemplate(), threeWithoutChildren)).hasSize(8);
    }

    @Test
    void anExpansionPastTheSheetRowLimitIsRefusedBeforeAnyRowIsPlannedOrMoved() throws Exception {
        blocks(new ExcelTemplateBlock(S, 1, 2, "orders"));
        Map<String, Object> huge = new LinkedHashMap<>(Map.of("orderNumber", "O1", "total", 1));
        huge.put(ChildRows.keyFor("items"), new ChildRows(Collections.nCopies(1_048_576, item("A", 1))));

        assertThatThrownBy(() -> render(masterDetailTemplate(), orders(huge)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Sheet 'S' would exceed the Excel limit of 1048576 rows: 1 records of the block of table"
                        + " 'orders' expand to 1048577 rows.");
    }

    // ------------------------------------------------------------ formulas

    @Test
    void nativeFormulasInCopiedDetailRowsAndRowsBelowAreReAnchored() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            s.getRow(0).createCell(1).setCellFormula("E4"); // a cell below the block
            text(s, 1, 0, "{{orders.items.productName}}");
            text(s, 1, 1, "{{orders.items.qty}}");
            s.getRow(1).createCell(2).setCellFormula("B2*10");
            s.createRow(3).createCell(4).setCellValue(7);
        });
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));

        try (Workbook out = renderWorkbook(template, orders(order("O1", 1, item("A1", 1), item("A2", 2),
                item("A3", 3))))) {
            Sheet sheet = out.getSheet(S);
            assertThat(sheet.getRow(0).getCell(1).getCellFormula()).isEqualTo("E6");
            assertThat(sheet.getRow(0).getCell(1).getNumericCellValue()).isEqualTo(7.0);
            assertThat(List.of(sheet.getRow(1).getCell(2).getCellFormula(), sheet.getRow(2).getCell(2).getCellFormula(),
                    sheet.getRow(3).getCell(2).getCellFormula())).containsExactly("B2*10", "B3*10", "B4*10");
            assertThat(sheet.getRow(3).getCell(2).getNumericCellValue()).isEqualTo(30.0);
        }
    }

    /** Master row "number | total", detail row "product", a formula over the master total below. */
    private byte[] masterTotalFormulaTemplate(String formula) throws Exception {
        return workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 0, 1, "{{orders.total}}");
            text(s, 1, 0, "{{orders.items.productName}}");
            text(s, 3, 1, formula);
        });
    }

    @Test
    void aFlatFormulaReferenceToAMasterRowFieldIsOneCellPerRecord() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));

        try (Workbook out = renderWorkbook(masterTotalFormulaTemplate("{{formula:SUM(@orders.total)}}"),
                orders(order("O1", 10, item("A1", 1), item("A2", 2)), order("O2", 20, item("B1", 1))))) {
            Cell total = out.getSheet(S).getRow(3 + 3).getCell(1);
            assertThat(total.getCellFormula()).isEqualTo("SUM(B1,B4)");
            assertThat(total.getNumericCellValue()).isEqualTo(30.0);
        }
    }

    @Test
    void aFlatFormulaReferenceToADetailRowFieldIsRefused() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, "{{orders.items.productName}}");
            text(s, 1, 1, "{{orders.total}}");
            text(s, 3, 1, "{{formula:SUM(@orders.total)}}");
        });
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));

        assertThatThrownBy(() -> render(template, orders(order("O1", 10, item("A1", 1)))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Formula reference @orders.total at S!B4 refers to a field in a detail row");
    }

    @Test
    void aRelationReferenceInAFormulaIsRefused() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));

        assertThatThrownBy(() -> render(masterTotalFormulaTemplate("{{formula:SUM(@orders.items.qty)}}"),
                orders(order("O1", 10, item("A1", 1)))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Relation references in formulas are not supported yet: @orders.items.qty at S!B4.");
    }

    @Test
    void theFormulaArgumentLimitCountsRecordsOfAMasterDetailBlock() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));
        byte[] template = masterTotalFormulaTemplate("{{formula:SUM(@orders.total)}}");

        try (Workbook out = renderWorkbook(template, orders(ordersWithoutChildren(255)))) {
            Cell total = out.getSheet(S).getRow(3 + 255 * 2 - 2).getCell(1);
            assertThat(total.getCellFormula()).startsWith("SUM(B1,B3,").endsWith(",B509)");
            assertThat(total.getNumericCellValue()).isEqualTo(255.0);
        }
        assertThatThrownBy(() -> render(template, orders(ordersWithoutChildren(256))))
                .isInstanceOf(TemplateResourceLimitException.class)
                .hasMessageContaining("covers 256 records");
    }

    // ------------------------------------------------------------ merges

    @Test
    void mergesWithinMasterRowsAndWithinADetailRunRepeatWithTheirRows() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            s.addMergedRegion(new CellRangeAddress(0, 0, 0, 1)); // A1:B1, master row
            text(s, 1, 0, "{{orders.items.productName}}");
            s.addMergedRegion(new CellRangeAddress(1, 1, 1, 2)); // B2:C2, detail row
            text(s, 2, 0, "{{orders.items.qty}}");
            s.addMergedRegion(new CellRangeAddress(1, 2, 3, 3)); // D2:D3, across the two-row detail run
            text(s, 3, 0, "end");
            s.addMergedRegion(new CellRangeAddress(3, 3, 0, 1)); // A4:B4, below the block
        });
        blocks(new ExcelTemplateBlock(S, 0, 2, "orders"));

        try (Workbook out = renderWorkbook(template, orders(order("O1", 1, item("A1", 1), item("A2", 2)),
                order("O2", 2, item("B1", 1))))) {
            Sheet sheet = out.getSheet(S);
            assertThat(grid(sheet)).containsExactly("O1", "A1", "1.0", "A2", "2.0", "O2", "B1", "1.0", "end");
            List<String> merges = sheet.getMergedRegions().stream().map(CellRangeAddress::formatAsString).toList();
            assertThat(merges).containsExactlyInAnyOrder("A9:B9", "A1:B1", "B2:C2", "D2:D3", "B4:C4", "D4:D5",
                    "A6:B6", "B7:C7", "D7:D8");
        }
    }

    // ------------------------------------------------------------ boundary and repeated work

    @Test
    void renderingReadsOnlyTheContextItIsGiven() throws Exception {
        blocks(new ExcelTemplateBlock(S, 1, 2, "orders"));

        renderer.renderBytes(masterDetailTemplate(), orders(order("O1", 1, item("A1", 1))));

        verifyNoInteractions(storage);
    }

    @Test
    void manyParentsWithRepeatedAggregateTokensInDetailRowsRenderInLinearTime() throws Exception {
        byte[] template = workbook(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 0, 1, "{{sum:orders.items.qty}}");
            text(s, 1, 0, "{{orders.items.productName}}");
            text(s, 1, 1, "{{orders.items.qty}} of {{sum:orders.items.qty}}");
            text(s, 1, 2, "{{collection:orders.items.productName}}");
        });
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));
        List<Map<String, Object>> orders = new ArrayList<>();
        for (int o = 0; o < 500; o++) {
            @SuppressWarnings("unchecked")
            Map<String, Object>[] items = new Map[10];
            Arrays.setAll(items, i -> item("P" + i, 1));
            orders.add(order("O" + o, o, items));
        }

        List<String> grid = assertTimeoutPreemptively(Duration.ofSeconds(30),
                () -> render(template, context(new TableData("orders", orders))));

        assertThat(grid).hasSize(500 * 11);
        assertThat(grid.get(grid.size() - 1)).isEqualTo("P9|1 of 10|P0, P1, P2, P3, P4, P5, P6, P7, P8, P9");
    }

    // ------------------------------------------------------------ helpers

    @SafeVarargs
    private static Map<String, Object> order(String number, int total, Map<String, Object>... items) {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("orderNumber", number);
        order.put("total", total);
        order.put(ChildRows.keyFor("items"), new ChildRows(List.of(items)));
        return order;
    }

    private static Map<String, Object> item(String product, int qty) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("productName", product);
        item.put("qty", qty);
        return item;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object>[] ordersWithoutChildren(int count) {
        Map<String, Object>[] orders = new Map[count];
        Arrays.setAll(orders, o -> order("O" + o, 1));
        return orders;
    }

    @SafeVarargs
    private static DocumentContext orders(Map<String, Object>... orders) {
        return context(new TableData("orders", List.of(orders)));
    }

    @SafeVarargs
    private static TableData table(String name, Map<String, Object>... rows) {
        return new TableData(name, List.of(rows));
    }

    private static DocumentContext context(TableData... tables) {
        return new DocumentContext("DOC-1", "TYPE", "Type", "PROCESSING", "V1.0", null, Map.of(), List.of(tables),
                Map.of());
    }

    private static RelationDefinition relation(String parent, String name, String child) {
        return new RelationDefinition(parent, name, child, "parent", List.of());
    }

    private static RelationRegistry registry(RelationDefinition... relations) {
        return new RelationRegistry(List.of(relations));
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
        return workbook(wb -> builder.accept(wb.createSheet(S)), true);
    }

    private static byte[] workbook(Consumer<XSSFWorkbook> builder, boolean whole) throws Exception {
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
