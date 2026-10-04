package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.apache.poi.util.Units;
import org.apache.poi.xwpf.usermodel.Document;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.xmlbeans.XmlCursor;
import org.junit.jupiter.api.Test;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBookmark;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STMerge;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.file.service.FileStorageService;

/**
 * M1c: rows of a top-level repeating block that name a relation of the block's table ({@code {{orders.items.x}}})
 * are detail rows; each contiguous run of them repeats once per child of the parent record it belongs to.
 */
class WordSameTableMasterDetailTest {

    private final WordFileTemplateRenderer renderer = new WordFileTemplateRenderer(mock(FileStorageService.class));

    // ------------------------------------------------------------ data

    private static Map<String, Object> item(String name, Object quantity) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("productName", name);
        row.put("quantity", quantity);
        return row;
    }

    @SafeVarargs
    private static Map<String, Object> order(String number, Map<String, Object>... items) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("orderNumber", number);
        row.put(ChildRows.keyFor("items"), new ChildRows(List.of(items)));
        return row;
    }

    private DocumentContext context(List<Map<String, Object>> orders) {
        return new DocumentContext("DOC-1", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(), Map.of(),
                List.of(new TableData("orders", orders), new TableData("customers", List.of(Map.of("name", "ACME")))),
                Map.of());
    }

    private List<Map<String, Object>> twoOrders() {
        return List.of(order("O1", item("A1", 1), item("A2", 2)), order("O2", item("B1", 3), item("B2", 4)));
    }

    // ------------------------------------------------------------ template building

    /** A one-column table: a static header row "Order", then one row per text. */
    private static XWPFDocument table(String... rowTexts) {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(rowTexts.length + 1, 1);
        table.getRow(0).getCell(0).setText("Order");
        for (int i = 0; i < rowTexts.length; i++) {
            table.getRow(i + 1).getCell(0).setText(rowTexts[i]);
        }
        return doc;
    }

    private static byte[] template(String... rowTexts) throws Exception {
        return WordDocxFixtures.write(table(rowTexts));
    }

    /** Adds a nested table to the cell, one single-cell row per text, built through the XML. */
    private static XWPFTable nested(XWPFTableCell cell, String... rowTexts) {
        XmlCursor cursor = cell.getParagraphs().get(0).getCTP().newCursor();
        XWPFTable nested = cell.insertNewTbl(cursor);
        cursor.dispose();
        for (String text : rowTexts) {
            nested.getCTTbl().addNewTr().addNewTc().addNewP().addNewR().addNewT().setStringValue(text);
        }
        return nested;
    }

    private XWPFDocument open(byte[] docx) throws Exception {
        return new XWPFDocument(new ByteArrayInputStream(docx));
    }

    /** The text of the first cell of every row of the first table. */
    private List<String> rows(byte[] rendered) throws Exception {
        try (XWPFDocument out = open(rendered)) {
            List<String> texts = new ArrayList<>();
            for (XWPFTableRow row : out.getTables().get(0).getRows()) {
                texts.add(row.getCell(0).getText());
            }
            return texts;
        }
    }

    private List<String> render(List<Map<String, Object>> orders, String... rowTexts) throws Exception {
        return rows(renderer.renderBytes(template(rowTexts), context(orders)));
    }

    // ------------------------------------------------------------ expansion

    @Test
    void aDetailRowRepeatsForEveryChildInsteadOfShowingOnlyTheFirst() throws Exception {
        // before M1c a top-level relation row showed only the first child of each parent: Order, O1, A1 x 1, O2, B1 x 3
        assertThat(render(twoOrders(), "{{orders.orderNumber}}",
                "{{orders.items.productName}} x {{orders.items.quantity}}"))
                .containsExactly("Order", "O1", "A1 x 1", "A2 x 2", "O2", "B1 x 3", "B2 x 4");
    }

    @Test
    void zeroOneAndManyChildrenGiveOneBlankRowNoCloneAndAllOfThem() throws Exception {
        List<Map<String, Object>> orders = List.of(order("O1", item("A1", 1), item("A2", 2)), order("O2"),
                order("O3", item("C1", 5)), order("O4", item("D1", 6), item("D2", 7), item("D3", 8)));

        assertThat(render(orders, "{{orders.orderNumber}}", "{{orders.items.productName}}"))
                .containsExactly("Order", "O1", "A1", "A2", "O2", "", "O3", "C1", "O4", "D1", "D2", "D3");
    }

    @Test
    void oneParentWithOneChildKeepsTheTemplateRows() throws Exception {
        assertThat(render(List.of(order("O1", item("A1", 1))), "{{orders.orderNumber}}",
                "{{orders.items.productName}}")).containsExactly("Order", "O1", "A1");
    }

    @Test
    void aBlockOfOnlyDetailRowsRepeatsEveryChildOfEveryParent() throws Exception {
        assertThat(render(twoOrders(), "{{orders.items.productName}}"))
                .containsExactly("Order", "A1", "A2", "B1", "B2");
    }

    @Test
    void aMultiRowDetailRunRepeatsAsAGroup() throws Exception {
        assertThat(render(twoOrders(), "{{orders.orderNumber}}", "{{orders.items.productName}}",
                "qty {{orders.items.quantity}}"))
                .containsExactly("Order", "O1", "A1", "qty 1", "A2", "qty 2", "O2", "B1", "qty 3", "B2", "qty 4");
    }

    @Test
    void separateDetailRunsOfAParentExpandIndependentlyAndMasterRowsStayOnce() throws Exception {
        List<Map<String, Object>> orders = List.of(order("O1", item("A1", 1), item("A2", 2)),
                order("O2", item("B1", 3)));

        assertThat(render(orders, "{{orders.orderNumber}}", "{{orders.items.productName}}",
                "Quantities of {{orders.orderNumber}}", "{{orders.items.quantity}}", "End {{orders.orderNumber}}"))
                .containsExactly("Order",
                        "O1", "A1", "A2", "Quantities of O1", "1", "2", "End O1",
                        "O2", "B1", "Quantities of O2", "3", "End O2");
    }

    @Test
    void parentFieldsInsideADetailRowShowTheirOwnParent() throws Exception {
        assertThat(render(twoOrders(), "{{orders.items.productName}} of {{orders.orderNumber}}"))
                .containsExactly("Order", "A1 of O1", "A2 of O1", "B1 of O2", "B2 of O2");
    }

    @Test
    void aParentSelectedTwiceRepeatsItsUnitWithItsChildren() throws Exception {
        Map<String, Object> o1 = order("O1", item("A1", 1), item("A2", 2));

        assertThat(render(List.of(o1, o1), "{{orders.orderNumber}}", "{{orders.items.productName}}"))
                .containsExactly("Order", "O1", "A1", "A2", "O1", "A1", "A2");
    }

    @Test
    void withoutAnyParentTheBlockIsBlankAndNothingIsExpanded() throws Exception {
        assertThat(render(List.of(), "{{orders.orderNumber}}", "{{orders.items.productName}}"))
                .containsExactly("Order", "", "");
    }

    @Test
    void aRowNamingAnotherTableIsNeitherABlockNorADetailRow() throws Exception {
        // outside any block: document scope, the first child of the first parent (unchanged)
        assertThat(render(twoOrders(), "{{orders.orderNumber}}",
                "{{orders.items.productName}} {{customers.name}}"))
                .containsExactly("Order", "O1", "O2", "A1 ACME");
    }

    @Test
    void aFlatBlockIsUnchanged() throws Exception {
        assertThat(render(twoOrders(), "{{orders.orderNumber}}", "No. {{orders.orderNumber}}"))
                .containsExactly("Order", "O1", "No. O1", "O2", "No. O2");
    }

    // ------------------------------------------------------------ nested tables

    @Test
    void anM1bChildBlockInAMasterRowStillExpandsForItsOwnParent() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(3, 2);
        table.getRow(0).getCell(0).setText("Order");
        table.getRow(1).getCell(0).setText("{{orders.orderNumber}}");
        nested(table.getRow(1).getCell(1), "{{orders.items.productName}}");
        table.getRow(2).getCell(0).setText("qty {{orders.items.quantity}}");
        List<Map<String, Object>> orders = List.of(order("O1", item("A1", 1), item("A2", 2)),
                order("O2", item("B1", 3), item("B2", 4), item("B3", 5)));

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context(orders));

        assertThat(rows(rendered)).containsExactly("Order", "O1", "qty 1", "qty 2", "O2", "qty 3", "qty 4", "qty 5");
        try (XWPFDocument out = open(rendered)) {
            XWPFTable t = out.getTables().get(0);
            assertThat(nestedTexts(t.getRow(1).getCell(1))).containsExactly("A1", "A2");
            assertThat(nestedTexts(t.getRow(4).getCell(1))).containsExactly("B1", "B2", "B3");
        }
    }

    @Test
    void aNestedTableInADetailRowIsFilledForThatChildButNotExpanded() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(3, 2);
        table.getRow(0).getCell(0).setText("Order");
        table.getRow(1).getCell(0).setText("{{orders.orderNumber}}");
        table.getRow(2).getCell(0).setText("{{orders.items.productName}}");
        nested(table.getRow(2).getCell(1), "qty {{orders.items.quantity}} of {{orders.orderNumber}}");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context(twoOrders()));

        assertThat(rows(rendered)).containsExactly("Order", "O1", "A1", "A2", "O2", "B1", "B2");
        try (XWPFDocument out = open(rendered)) {
            XWPFTable t = out.getTables().get(0);
            assertThat(nestedTexts(t.getRow(2).getCell(1))).containsExactly("qty 1 of O1");
            assertThat(nestedTexts(t.getRow(3).getCell(1))).containsExactly("qty 2 of O1");
            assertThat(nestedTexts(t.getRow(5).getCell(1))).containsExactly("qty 3 of O2");
            assertThat(nestedTexts(t.getRow(6).getCell(1))).containsExactly("qty 4 of O2");
        }
    }

    private static List<String> nestedTexts(XWPFTableCell cell) {
        List<String> texts = new ArrayList<>();
        cell.getTables().get(0).getRows().forEach(r -> texts.add(r.getCell(0).getText()));
        return texts;
    }

    // ------------------------------------------------------------ several blocks

    @Test
    void laterBlocksAndTablesKeepTheirPlaceAfterADetailRunGrows() throws Exception {
        XWPFDocument doc = table("{{orders.orderNumber}}", "{{orders.items.productName}}", "Customer",
                "{{customers.name}}", "{{orders.orderNumber}} again");
        doc.createParagraph().createRun().setText("Number {{document.number}}");
        XWPFTable second = doc.createTable(2, 1);
        second.getRow(0).getCell(0).setText("{{orders.items.productName}}");
        second.getRow(1).getCell(0).setText("{{customers.name}}");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context(twoOrders()));

        assertThat(rows(rendered)).containsExactly("Order", "O1", "A1", "A2", "O2", "B1", "B2", "Customer", "ACME",
                "O1 again", "O2 again");
        try (XWPFDocument out = open(rendered)) {
            List<String> texts = new ArrayList<>();
            out.getTables().get(1).getRows().forEach(r -> texts.add(r.getCell(0).getText()));
            assertThat(texts).containsExactly("A1", "A2", "B1", "B2", "ACME");
            assertThat(out.getParagraphs().get(out.getParagraphs().size() - 1).getText()).isEqualTo("Number DOC-1");
        }
    }

    // ------------------------------------------------------------ clone fidelity and ids

    @Test
    void clonedDetailRowsKeepTheirFormattingPicturesAndBookmarksWithUniqueIds() throws Exception {
        XWPFDocument doc = table("{{orders.orderNumber}}", "{{orders.items.productName}}");
        XWPFTableRow detail = doc.getTables().get(0).getRow(2);
        detail.getCtRow().addNewTrPr().addNewCantSplit();
        XWPFTableCell cell = detail.getCell(0);
        cell.getCTTc().addNewTcPr().addNewShd().setFill("FFFF00");
        XWPFParagraph paragraph = cell.getParagraphs().get(0);
        XWPFRun picture = paragraph.createRun();
        picture.addPicture(new ByteArrayInputStream(png()), Document.PICTURE_TYPE_PNG, "p.png", Units.toEMU(20),
                Units.toEMU(20));
        CTBookmark bookmark = paragraph.getCTP().addNewBookmarkStart();
        bookmark.setId(BigInteger.valueOf(7));
        bookmark.setName("mark1");
        paragraph.getCTP().addNewBookmarkEnd().setId(BigInteger.valueOf(7));

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc),
                context(List.of(order("O1", item("A1", 1), item("A2", 2)), order("O2", item("B1", 3)))));

        String xml = WordDocxFixtures.part(rendered, "word/document.xml");
        assertThat(all(xml, "(<w:drawing>)")).hasSize(3);
        assertThat(all(xml, "w:fill=\"FFFF00\"")).hasSize(3);
        assertThat(all(xml, "(<w:cantSplit/>)")).hasSize(3);
        List<String> drawingIds = all(xml, "<wp:docPr id=\"(\\d+)\"");
        List<String> bookmarkIds = all(xml, "<w:bookmarkStart w:id=\"(\\d+)\"");
        List<String> bookmarkEnds = all(xml, "<w:bookmarkEnd w:id=\"(\\d+)\"");
        List<String> bookmarkNames = all(xml, "<w:bookmarkStart w:id=\"\\d+\" w:name=\"([^\"]+)\"");
        assertThat(drawingIds).hasSize(3).doesNotHaveDuplicates();
        assertThat(bookmarkIds).hasSize(3).doesNotHaveDuplicates();
        assertThat(bookmarkEnds).containsExactlyInAnyOrderElementsOf(bookmarkIds);
        assertThat(bookmarkNames).hasSize(3).doesNotHaveDuplicates().contains("mark1");
        assertThat(rows(rendered)).containsExactly("Order", "O1", "A1", "A2", "O2", "B1");
    }

    @Test
    void aVerticalMergeFromTheMasterCellOverItsDetailRowsIsRepeatedPerParent() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(3, 2);
        table.getRow(0).getCell(0).setText("Order");
        table.getRow(0).getCell(1).setText("Items");
        table.getRow(1).getCell(0).setText("{{orders.orderNumber}}");
        table.getRow(1).getCell(0).getCTTc().addNewTcPr().addNewVMerge().setVal(STMerge.RESTART);
        table.getRow(1).getCell(1).setText("Items of {{orders.orderNumber}}");
        table.getRow(2).getCell(0).getCTTc().addNewTcPr().addNewVMerge().setVal(STMerge.CONTINUE);
        table.getRow(2).getCell(1).setText("{{orders.items.productName}}");
        List<Map<String, Object>> orders = List.of(order("O1", item("A1", 1), item("A2", 2)),
                order("O2", item("B1", 3), item("B2", 4), item("B3", 5)));

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context(orders));

        String xml = WordDocxFixtures.part(rendered, "word/document.xml");
        assertThat(all(xml, "(<w:vMerge w:val=\"restart\"/>)")).hasSize(2);
        assertThat(all(xml, "(<w:vMerge w:val=\"continue\"/>)")).hasSize(5);
        try (XWPFDocument out = open(rendered)) {
            List<String> texts = new ArrayList<>();
            out.getTables().get(0).getRows().forEach(r -> texts.add(r.getCell(1).getText()));
            assertThat(texts).containsExactly("Items", "Items of O1", "A1", "A2", "Items of O2", "B1", "B2", "B3");
        }
    }

    // ------------------------------------------------------------ vertical merges inside detail runs

    /**
     * A two-column table: a static header row, then one row per spec. Each spec is {@code {mergeOfColumn0, text0,
     * text1}} where the merge is "R" (restart), "C" (continue) or null (none).
     */
    private static byte[] mergeTemplate(String[]... rows) throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(rows.length + 1, 2);
        table.getRow(0).getCell(0).setText("H0");
        table.getRow(0).getCell(1).setText("H1");
        for (int i = 0; i < rows.length; i++) {
            XWPFTableRow row = table.getRow(i + 1);
            if (rows[i][0] != null) {
                row.getCell(0).getCTTc().addNewTcPr().addNewVMerge()
                        .setVal("R".equals(rows[i][0]) ? STMerge.RESTART : STMerge.CONTINUE);
            }
            row.getCell(0).setText(rows[i][1]);
            row.getCell(1).setText(rows[i][2]);
        }
        return WordDocxFixtures.write(doc);
    }

    /** Per row of the first table: the merge of column 0 ("R", "C" or "-") and the text of column 1. */
    private List<String> mergeRows(byte[] rendered) throws Exception {
        try (XWPFDocument out = open(rendered)) {
            List<String> rows = new ArrayList<>();
            XWPFTable table = out.getTables().get(0);
            for (XWPFTableRow row : table.getRows()) {
                rows.add(merge(row.getCell(0)) + " " + row.getCell(1).getText());
            }
            assertNoOrphanContinue(table);
            return rows;
        }
    }

    private static String merge(XWPFTableCell cell) {
        var tcPr = cell.getCTTc().getTcPr();
        if (tcPr == null || !tcPr.isSetVMerge()) {
            return "-";
        }
        return !tcPr.getVMerge().isSetVal() || tcPr.getVMerge().getVal() == STMerge.CONTINUE ? "C" : "R";
    }

    /** Every continue cell follows a restart or continue cell of the same column. */
    private static void assertNoOrphanContinue(XWPFTable table) {
        List<XWPFTableRow> rows = table.getRows();
        for (int r = 0; r < rows.size(); r++) {
            for (int c = 0; c < rows.get(r).getTableCells().size(); c++) {
                if ("C".equals(merge(rows.get(r).getCell(c)))) {
                    assertThat(r).as("continue cell at row %d column %d", r, c).isPositive();
                    assertThat(merge(rows.get(r - 1).getCell(c))).as("above row %d column %d", r, c).isNotEqualTo("-");
                }
            }
        }
    }

    @Test
    void aMergeWithinAMultiRowDetailRunIsRepeatedPerChild() throws Exception {
        byte[] template = mergeTemplate(new String[] { null, "", "{{orders.orderNumber}}" },
                new String[] { "R", "{{orders.items.productName}}", "qty {{orders.items.quantity}}" },
                new String[] { "C", "", "of {{orders.items.productName}}" });

        assertThat(mergeRows(renderer.renderBytes(template, context(List.of(order("O1", item("A1", 1),
                item("A2", 2), item("A3", 3)), order("O2"))))))
                .containsExactly("- H1", "- O1", "R qty 1", "C of A1", "R qty 2", "C of A2", "R qty 3", "C of A3",
                        "- O2", "R qty ", "C of ");
    }

    @Test
    void aMergeStartingAtADetailRowAndContinuingPastTheRunSpansEveryChild() throws Exception {
        // before the fix every child row restarted: R, R, R, C (the footer joined only the last child)
        byte[] template = mergeTemplate(new String[] { null, "", "{{orders.orderNumber}}" },
                new String[] { "R", "Lines of {{orders.orderNumber}}", "{{orders.items.productName}}" },
                new String[] { "C", "", "End {{orders.orderNumber}}" });

        assertThat(mergeRows(renderer.renderBytes(template, context(List.of(
                order("O1", item("A1", 1), item("A2", 2), item("A3", 3)), order("O2", item("B1", 4)), order("O3"))))))
                .containsExactly("- H1",
                        "- O1", "R A1", "C A2", "C A3", "C End O1",
                        "- O2", "R B1", "C End O2",
                        "- O3", "R ", "C End O3");
    }

    @Test
    void aMergeFromTheMasterIntoTheFirstRowOfAMultiRowRunRestartsInEachFurtherChild() throws Exception {
        // before the fix the further children's first rows were orphan continue cells (C after a row without merge)
        byte[] template = mergeTemplate(new String[] { "R", "{{orders.orderNumber}}", "Order" },
                new String[] { "C", "", "{{orders.items.productName}}" },
                new String[] { null, "", "qty {{orders.items.quantity}}" });

        assertThat(mergeRows(renderer.renderBytes(template, context(List.of(
                order("O1", item("A1", 1), item("A2", 2), item("A3", 3)), order("O2", item("B1", 4)), order("O3"))))))
                .containsExactly("- H1",
                        "R Order", "C A1", "- qty 1", "R A2", "- qty 2", "R A3", "- qty 3",
                        "R Order", "C B1", "- qty 4",
                        "R Order", "C ", "- qty ");
    }

    @Test
    void aMergeCoveringTheWholeRunFromAboveContinuesThroughEveryChild() throws Exception {
        byte[] template = mergeTemplate(new String[] { "R", "{{orders.orderNumber}}", "Order" },
                new String[] { "C", "", "{{orders.items.productName}}" },
                new String[] { "C", "", "End" + " {{orders.orderNumber}}" });

        assertThat(mergeRows(renderer.renderBytes(template, context(List.of(
                order("O1", item("A1", 1), item("A2", 2)), order("O2"))))))
                .containsExactly("- H1", "R Order", "C A1", "C A2", "C End O1", "R Order", "C ", "C End O2");
    }

    @Test
    void mergedDetailRowsKeepTheirContentFormattingAndReopen() throws Exception {
        byte[] template = mergeTemplate(new String[] { null, "", "{{orders.orderNumber}}" },
                new String[] { "R", "Lines of {{orders.orderNumber}}", "{{orders.items.productName}}" },
                new String[] { "C", "", "End {{orders.orderNumber}}" });

        byte[] rendered = renderer.renderBytes(template, context(List.of(order("O1", item("A1", 1), item("A2", 2)))));

        try (XWPFDocument out = open(rendered)) {
            XWPFTable t = out.getTables().get(0);
            assertThat(t.getRows()).hasSize(5);
            assertThat(t.getRow(2).getCell(0).getText()).isEqualTo("Lines of O1");
            // the restart cell's copy keeps its (hidden) content; only its merge changed
            assertThat(t.getRow(3).getCell(0).getText()).isEqualTo("Lines of O1");
        }
        try (XWPFDocument again = open(WordDocxFixtures.write(open(rendered)))) {
            assertThat(again.getTables().get(0).getRows()).hasSize(5);
        }
    }

    // ------------------------------------------------------------ produced-row cap

    @Test
    void aMasterDetailExpansionAboveTheRenderedRowCapFailsBeforeGrowing() throws Exception {
        ReflectionTestUtils.setField(renderer, "maxRenderedRows", 5);
        byte[] template = template("{{orders.orderNumber}}", "{{orders.items.productName}}");

        // 2 parents + 4 children = 6 produced rows
        assertThatThrownBy(() -> renderer.renderBytes(template, context(twoOrders())))
                .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("maximum 5");
        // exactly at the cap renders
        assertThat(rows(renderer.renderBytes(template, context(List.of(order("O1", item("A1", 1), item("A2", 2)),
                order("O2", item("B1", 3))))))).containsExactly("Order", "O1", "A1", "A2", "O2", "B1");
    }

    /** DE-04: the cap is one limit for every block of the document, flat and nested child blocks included. */
    @Test
    void theRenderedRowCapAlsoAppliesToFlatAndNestedChildBlocks() throws Exception {
        List<Map<String, Object>> orders = List.of(order("O1", item("A1", 1), item("A2", 2)), order("O2"),
                order("O3"));

        ReflectionTestUtils.setField(renderer, "maxRenderedRows", 2); // 3 flat order rows
        assertThatThrownBy(() -> render(orders, "{{orders.orderNumber}}"))
                .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("maximum 2");
        ReflectionTestUtils.setField(renderer, "maxRenderedRows", 3);
        assertThat(render(orders, "{{orders.orderNumber}}")).containsExactly("Order", "O1", "O2", "O3");

        XWPFDocument doc = table("{{orders.orderNumber}}");
        nested(doc.getTables().get(0).getRow(1).getCell(0), "{{orders.items.productName}}");
        byte[] nestedTemplate = WordDocxFixtures.write(doc);
        // 3 order rows + child rows 2 + 1 + 1 (no children still give one blank row) = 7
        ReflectionTestUtils.setField(renderer, "maxRenderedRows", 6);
        assertThatThrownBy(() -> renderer.renderBytes(nestedTemplate, context(orders)))
                .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("maximum 6");
        ReflectionTestUtils.setField(renderer, "maxRenderedRows", 7);
        try (XWPFDocument out = open(renderer.renderBytes(nestedTemplate, context(orders)))) {
            assertThat(nestedTexts(out.getTables().get(0).getRow(1).getCell(0))).containsExactly("A1", "A2");
        }
    }

    // ------------------------------------------------------------ helpers

    private static byte[] png() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private static List<String> all(String xml, String regex) {
        List<String> found = new ArrayList<>();
        Matcher m = Pattern.compile(regex).matcher(xml);
        while (m.find()) {
            found.add(m.groupCount() > 0 ? m.group(1) : m.group());
        }
        return found;
    }
}
