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
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.Document;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.xmlbeans.XmlCursor;
import org.junit.jupiter.api.Test;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBookmark;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.file.service.FileStorageService;

/**
 * M1b: a nested table in a parent row holds a child block ({@code {{orders.items.productName}}}) that repeats once per
 * child of that parent row, with the same clone fidelity as any repeating row, and nothing else changes.
 */
class WordNestedChildBlockTest {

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

    // ------------------------------------------------------------ template building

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

    /**
     * Header row + one parent row {@code {{orders.orderNumber}}} whose second cell holds a nested table: a static
     * heading row, the child row(s), and a static total row.
     */
    private byte[] template(String... nestedRows) throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(2, 2);
        table.getRow(0).getCell(0).setText("Order");
        table.getRow(0).getCell(1).setText("Items");
        table.getRow(1).getCell(0).setText("{{orders.orderNumber}}");
        nested(table.getRow(1).getCell(1), nestedRows);
        return WordDocxFixtures.write(doc);
    }

    private byte[] standardTemplate() throws Exception {
        return template("Product", "{{orders.items.productName}} x {{orders.items.quantity}}", "end");
    }

    private XWPFDocument open(byte[] docx) throws Exception {
        return new XWPFDocument(new ByteArrayInputStream(docx));
    }

    /** The text of each row of the nested table in cell 1 of the given top-level row. */
    private List<String> nestedRows(XWPFDocument doc, int row) {
        XWPFTable nested = doc.getTables().get(0).getRow(row).getCell(1).getTables().get(0);
        List<String> texts = new ArrayList<>();
        nested.getRows().forEach(r -> texts.add(r.getCell(0).getText()));
        return texts;
    }

    // ------------------------------------------------------------ expansion per parent

    @Test
    void eachParentRowRepeatsTheChildRowOncePerItsOwnChildren() throws Exception {
        byte[] rendered = renderer.renderBytes(standardTemplate(), context(List.of(
                order("O1", item("A1", 1), item("A2", 2)),
                order("O2", item("B1", 3), item("B2", 4), item("B3", 5)))));

        try (XWPFDocument doc = open(rendered)) {
            XWPFTable table = doc.getTables().get(0);
            assertThat(table.getRows()).hasSize(3); // header + one row per order
            assertThat(table.getRow(1).getCell(0).getText()).isEqualTo("O1");
            assertThat(table.getRow(2).getCell(0).getText()).isEqualTo("O2");
            assertThat(nestedRows(doc, 1)).containsExactly("Product", "A1 x 1", "A2 x 2", "end");
            assertThat(nestedRows(doc, 2)).containsExactly("Product", "B1 x 3", "B2 x 4", "B3 x 5", "end");
        }
    }

    @Test
    void zeroOneAndManyChildrenGiveOneBlankRowNoCloneAndAllOfThem() throws Exception {
        byte[] rendered = renderer.renderBytes(standardTemplate(), context(List.of(
                order("O1"), order("O2", item("B1", 3)), order("O3", item("C1", 1), item("C2", 2)))));

        try (XWPFDocument doc = open(rendered)) {
            assertThat(nestedRows(doc, 1)).containsExactly("Product", " x ", "end"); // one blank child row
            assertThat(nestedRows(doc, 2)).containsExactly("Product", "B1 x 3", "end"); // one child: no clone
            assertThat(nestedRows(doc, 3)).containsExactly("Product", "C1 x 1", "C2 x 2", "end");
        }
    }

    @Test
    void aSingleParentWithManyChildrenOnlyClonesTheChildRows() throws Exception {
        byte[] rendered = renderer.renderBytes(standardTemplate(),
                context(List.of(order("O1", item("A1", 1), item("A2", 2), item("A3", 3)))));

        try (XWPFDocument doc = open(rendered)) {
            assertThat(doc.getTables().get(0).getRows()).hasSize(2);
            assertThat(nestedRows(doc, 1)).containsExactly("Product", "A1 x 1", "A2 x 2", "A3 x 3", "end");
        }
    }

    @Test
    void aChildBlockOfSeveralRowsRepeatsAsAGroup() throws Exception {
        byte[] rendered = renderer.renderBytes(
                template("{{orders.items.productName}}", "qty {{orders.items.quantity}}", "end"),
                context(List.of(order("O1", item("A1", 1), item("A2", 2)))));

        try (XWPFDocument doc = open(rendered)) {
            assertThat(nestedRows(doc, 1)).containsExactly("A1", "qty 1", "A2", "qty 2", "end");
        }
    }

    @Test
    void parentFieldsInsideChildRowsShowTheirOwnParent() throws Exception {
        byte[] rendered = renderer.renderBytes(
                template("{{orders.orderNumber}}: {{orders.items.productName}}"),
                context(List.of(order("O1", item("A1", 1), item("A2", 2)), order("O2", item("B1", 3)))));

        try (XWPFDocument doc = open(rendered)) {
            assertThat(nestedRows(doc, 1)).containsExactly("O1: A1", "O1: A2");
            assertThat(nestedRows(doc, 2)).containsExactly("O2: B1");
        }
    }

    @Test
    void aParentRowWhoseOnlyTokensAreNestedRelationTokensIsStillARepeatingRow() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(2, 2);
        table.getRow(0).getCell(0).setText("Header");
        nested(table.getRow(1).getCell(1), "{{orders.items.productName}}"); // no flat token anywhere in the row

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc),
                context(List.of(order("O1", item("A1", 1)), order("O2", item("B1", 1), item("B2", 2)))));

        try (XWPFDocument out = open(rendered)) {
            XWPFTable t = out.getTables().get(0);
            assertThat(t.getRows()).hasSize(3);
            assertThat(nestedRows(out, 1)).containsExactly("A1");
            assertThat(nestedRows(out, 2)).containsExactly("B1", "B2");
        }
    }

    @Test
    void aParentSelectedTwiceRepeatsItsRowWithItsChildren() throws Exception {
        Map<String, Object> o1 = order("O1", item("A1", 1), item("A2", 2));
        byte[] rendered = renderer.renderBytes(standardTemplate(), context(List.of(o1, order("O2", item("B1", 3)), o1)));

        try (XWPFDocument doc = open(rendered)) {
            assertThat(doc.getTables().get(0).getRows()).hasSize(4);
            assertThat(nestedRows(doc, 1)).containsExactly("Product", "A1 x 1", "A2 x 2", "end");
            assertThat(nestedRows(doc, 2)).containsExactly("Product", "B1 x 3", "end");
            assertThat(nestedRows(doc, 3)).containsExactly("Product", "A1 x 1", "A2 x 2", "end");
        }
    }

    @Test
    void withoutAnyParentTheBlockIsBlankAndNothingIsExpanded() throws Exception {
        byte[] rendered = renderer.renderBytes(standardTemplate(), context(List.of()));

        try (XWPFDocument doc = open(rendered)) {
            assertThat(doc.getTables().get(0).getRows()).hasSize(2);
            assertThat(doc.getTables().get(0).getRow(1).getCell(0).getText()).isEmpty();
            assertThat(nestedRows(doc, 1)).containsExactly("Product", " x ", "end");
        }
    }

    // ------------------------------------------------------------ values are final

    @Test
    void valuesContainingTokensAreNotExpandedASecondTime() throws Exception {
        byte[] rendered = renderer.renderBytes(
                template("{{orders.orderNumber}} / {{orders.items.productName}}"),
                context(List.of(order("{{document.number}}", item("{{orders.orderNumber}}", 1),
                        item("{{orders.items.quantity}}", 2)))));

        try (XWPFDocument doc = open(rendered)) {
            assertThat(nestedRows(doc, 1)).containsExactly("{{document.number}} / {{orders.orderNumber}}",
                    "{{document.number}} / {{orders.items.quantity}}");
        }
    }

    // ------------------------------------------------------------ clone fidelity and ids

    @Test
    void clonedChildRowsKeepTheirFormattingPicturesAndBookmarksWithUniqueIds() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(2, 2);
        table.getRow(0).getCell(0).setText("Order");
        table.getRow(1).getCell(0).setText("{{orders.orderNumber}}");
        nested(table.getRow(1).getCell(1), "Product", "{{orders.items.productName}}");
        // reopen so the nested cells are POI objects, then decorate the child row
        try (XWPFDocument reopened = open(WordDocxFixtures.write(doc))) {
            XWPFTableCell childCell = reopened.getTables().get(0).getRow(1).getCell(1).getTables().get(0).getRow(1)
                    .getCell(0);
            childCell.getCTTc().addNewTcPr().addNewShd().setFill("FFFF00");
            XWPFParagraph paragraph = childCell.getParagraphs().get(0);
            XWPFRun picture = paragraph.createRun();
            picture.addPicture(new ByteArrayInputStream(png()), Document.PICTURE_TYPE_PNG, "p.png", Units.toEMU(20),
                    Units.toEMU(20));
            CTBookmark bookmark = paragraph.getCTP().addNewBookmarkStart();
            bookmark.setId(BigInteger.valueOf(7));
            bookmark.setName("mark1");
            paragraph.getCTP().addNewBookmarkEnd().setId(BigInteger.valueOf(7));
            byte[] template = WordDocxFixtures.write(reopened);

            byte[] rendered = renderer.renderBytes(template,
                    context(List.of(order("O1", item("A1", 1), item("A2", 2), item("A3", 3)))));

            String xml = WordDocxFixtures.part(rendered, "word/document.xml");
            assertThat(all(xml, "(<w:drawing>)")).hasSize(3);
            assertThat(all(xml, "w:fill=\"FFFF00\"")).hasSize(3);
            List<String> drawingIds = all(xml, "<wp:docPr id=\"(\\d+)\"");
            List<String> bookmarkIds = all(xml, "<w:bookmarkStart w:id=\"(\\d+)\"");
            List<String> bookmarkNames = all(xml, "<w:bookmarkStart w:id=\"\\d+\" w:name=\"([^\"]+)\"");
            assertThat(drawingIds).hasSize(3).doesNotHaveDuplicates();
            assertThat(bookmarkIds).hasSize(3).doesNotHaveDuplicates();
            assertThat(bookmarkNames).hasSize(3).doesNotHaveDuplicates().contains("mark1");
            try (XWPFDocument out = open(rendered)) {
                assertThat(nestedRows(out, 1)).hasSize(4);
            }
        }
    }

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

    // ------------------------------------------------------------ what is NOT a child block

    @Test
    void unregisteredAndInvalidThreePartReferencesStayLiteral() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFParagraph paragraph = doc.createParagraph();
        paragraph.createRun().setText("{{orders.nope.productName}} ");
        paragraph.createRun().setText("{{customers.items.productName}} ");
        paragraph.createRun().setText("{{document.items.productName}} ");
        paragraph.createRun().setText("{{items.productName}}"); // flat reference to an unregistered table: blank, as ever

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc),
                context(List.of(order("O1", item("A1", 1)))));

        try (XWPFDocument out = open(rendered)) {
            assertThat(out.getParagraphs().get(0).getText()).isEqualTo(
                    "{{orders.nope.productName}} {{customers.items.productName}} {{document.items.productName}} ");
        }
    }

    @Test
    void anUnregisteredThreePartTokenKeepsItsRunFormatting() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFParagraph paragraph = doc.createParagraph();
        XWPFRun first = paragraph.createRun();
        first.setText("{{orders.no");
        first.setBold(true);
        paragraph.createRun().setText("pe.x}}");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context(List.of(order("O1"))));

        try (XWPFDocument out = open(rendered)) {
            XWPFParagraph result = out.getParagraphs().get(0);
            assertThat(result.getRuns()).hasSize(2);
            assertThat(result.getRuns().get(0).isBold()).isTrue();
            assertThat(result.getText()).isEqualTo("{{orders.nope.x}}");
        }
    }

    @Test
    void aRelationTokenOutsideAParentBlockResolvesToTheFirstChildOfTheFirstParentAndExpandsNothing() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("First item: {{orders.items.productName}}");
        // a table row that names two data tables is not a block, so its nested child row is not a child block either
        XWPFTable table = doc.createTable(1, 2);
        table.getRow(0).getCell(0).setText("{{orders.orderNumber}} {{customers.name}}");
        nested(table.getRow(0).getCell(1), "{{orders.items.productName}}");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context(List.of(
                order("O1", item("A1", 1), item("A2", 2)), order("O2", item("B1", 3)))));

        try (XWPFDocument out = open(rendered)) {
            assertThat(out.getParagraphs().get(0).getText()).isEqualTo("First item: A1");
            XWPFTable t = out.getTables().get(0);
            assertThat(t.getRows()).hasSize(1);
            assertThat(t.getRow(0).getCell(0).getText()).isEqualTo("O1 ACME");
            XWPFTable nested = t.getRow(0).getCell(1).getTables().get(0);
            assertThat(nested.getRows()).hasSize(1); // not expanded across the children of any parent
            assertThat(nested.getRow(0).getCell(0).getText()).isEqualTo("A1");
        }
    }

    @Test
    void aChildRowMixingTheRelationWithAnotherTableIsNotExpanded() throws Exception {
        byte[] rendered = renderer.renderBytes(
                template("{{orders.items.productName}} for {{customers.name}}"),
                context(List.of(order("O1", item("A1", 1), item("A2", 2)))));

        try (XWPFDocument doc = open(rendered)) {
            assertThat(nestedRows(doc, 1)).containsExactly("A1 for ACME");
        }
    }

    @Test
    void aRelationTokenInAHeaderResolvesAtDocumentScope() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("Body");
        doc.createHeader(HeaderFooterType.DEFAULT).createParagraph().createRun()
                .setText("{{orders.orderNumber}} {{orders.items.quantity}}");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context(List.of(
                order("O1", item("A1", 7), item("A2", 8)))));

        try (XWPFDocument out = open(rendered)) {
            assertThat(out.getHeaderList().get(0).getParagraphs().get(0).getText()).isEqualTo("O1 7");
        }
    }

    // ------------------------------------------------------------ flat behaviour is untouched

    @Test
    void aFlatTemplateRendersIdenticallyWhetherOrNotTheContextCarriesChildRows() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("Doc {{document.number}} first {{orders.orderNumber}}");
        XWPFTable table = doc.createTable(2, 2);
        table.getRow(0).getCell(0).setText("Order");
        table.getRow(1).getCell(0).setText("{{orders.orderNumber}}");
        table.getRow(1).getCell(1).setText("{{customers.name}}");
        byte[] template = WordDocxFixtures.write(doc);

        List<Map<String, Object>> withChildren = List.of(order("O1", item("A1", 1)), order("O2", item("B1", 2)));
        List<Map<String, Object>> flat = new ArrayList<>();
        for (Map<String, Object> parent : withChildren) {
            Map<String, Object> copy = new LinkedHashMap<>(parent);
            copy.keySet().removeIf(key -> key.startsWith("@"));
            flat.add(copy);
        }

        String withChildRows = WordDocxFixtures.part(renderer.renderBytes(template, context(withChildren)),
                "word/document.xml");
        String withoutChildRows = WordDocxFixtures.part(renderer.renderBytes(template, context(flat)),
                "word/document.xml");

        assertThat(withChildRows).isEqualTo(withoutChildRows);
        assertThat(withChildRows).contains("Doc DOC-1 first O1");
    }

    // ------------------------------------------------------------ DE-04: one rendered-row limit for every block

    private List<Map<String, Object>> twoOrdersWithTwoAndThreeItems() {
        return List.of(order("O1", item("A1", 1), item("A2", 2)), order("O2", item("B1", 3), item("B2", 4),
                item("B3", 5)));
    }

    @Test
    void flatRepeatingRowsCountAgainstTheRenderedRowLimit() throws Exception {
        byte[] flat = template("Product"); // the nested table holds no child block: only the 2 order rows repeat
        org.springframework.test.util.ReflectionTestUtils.setField(renderer, "maxRenderedRows", 1);

        assertThatThrownBy(() -> renderer.renderBytes(flat, context(twoOrdersWithTwoAndThreeItems())))
                .isInstanceOf(com.almanara.edms.document.engine.exception.TemplateResourceLimitException.class)
                .hasMessageContaining("too many table rows: 2 (maximum 1)");
    }

    @Test
    void nestedChildRowsCountAgainstTheSameLimit() throws Exception {
        // 2 order rows + 2 + 3 item rows = 7: only the nested child blocks take it past 6
        org.springframework.test.util.ReflectionTestUtils.setField(renderer, "maxRenderedRows", 6);

        assertThatThrownBy(() -> renderer.renderBytes(standardTemplate(), context(twoOrdersWithTwoAndThreeItems())))
                .isInstanceOf(com.almanara.edms.document.engine.exception.TemplateResourceLimitException.class)
                .hasMessageContaining("(maximum 6)");
    }

    @Test
    void renderingWithinTheLimitIsUnchanged() throws Exception {
        org.springframework.test.util.ReflectionTestUtils.setField(renderer, "maxRenderedRows", 7);

        byte[] rendered = renderer.renderBytes(standardTemplate(), context(twoOrdersWithTwoAndThreeItems()));

        try (XWPFDocument doc = open(rendered)) {
            assertThat(nestedRows(doc, 1)).containsExactly("Product", "A1 x 1", "A2 x 2", "end");
            assertThat(nestedRows(doc, 2)).containsExactly("Product", "B1 x 3", "B2 x 4", "B3 x 5", "end");
        }
    }
}
