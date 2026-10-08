package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.xmlbeans.XmlCursor;
import org.junit.jupiter.api.Test;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STMerge;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.relation.RelationDefinition;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.file.service.FileStorageService;

/**
 * M1d: same-table master/detail along a relation path ({@code customers.orders.items}): a run of rows of a deeper
 * relation inside a detail run repeats once per grandchild of each child, and so on. M1b nested tables stay one level.
 */
class WordDeepMasterDetailTest {

    /** customers.orders then orders.items, plus a sibling customers.shipments to make ambiguous rows. */
    private static final RelationRegistry CHAIN = new RelationRegistry(List.of(
            new RelationDefinition("customers", "orders", "orders", "customer", List.of()),
            new RelationDefinition("orders", "items", "order_items", "order", List.of()),
            new RelationDefinition("customers", "shipments", "shipments", "customer", List.of())));

    private final WordFileTemplateRenderer renderer = new WordFileTemplateRenderer(mock(FileStorageService.class));

    {
        renderer.useRelationRegistry(CHAIN);
    }

    // ------------------------------------------------------------ data

    private static Map<String, Object> item(String name) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("productName", name);
        return row;
    }

    @SafeVarargs
    private static Map<String, Object> order(String number, Map<String, Object>... items) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("orderNumber", number);
        row.put(ChildRows.keyFor("items"), new ChildRows(List.of(items)));
        return row;
    }

    @SafeVarargs
    private static Map<String, Object> customer(String name, Map<String, Object>... orders) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("name", name);
        row.put(ChildRows.keyFor("orders"), new ChildRows(List.of(orders)));
        row.put(ChildRows.keyFor("shipments"), new ChildRows(List.of(Map.of("shipmentNumber", "S-" + name))));
        return row;
    }

    private DocumentContext context(List<Map<String, Object>> customers) {
        return new DocumentContext("DOC-1", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(), Map.of(),
                List.of(new TableData("customers", customers)), Map.of());
    }

    /** K1: O1 [A1 A2], O2 [B1] | K2: O3 [C1]. */
    private List<Map<String, Object>> customers() {
        return List.of(customer("K1", order("O1", item("A1"), item("A2")), order("O2", item("B1"))),
                customer("K2", order("O3", item("C1"))));
    }

    // ------------------------------------------------------------ templates

    private static byte[] template(String... rowTexts) throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(rowTexts.length + 1, 1);
        table.getRow(0).getCell(0).setText("Head");
        for (int i = 0; i < rowTexts.length; i++) {
            table.getRow(i + 1).getCell(0).setText(rowTexts[i]);
        }
        return WordDocxFixtures.write(doc);
    }

    private XWPFDocument open(byte[] docx) throws Exception {
        return new XWPFDocument(new ByteArrayInputStream(docx));
    }

    private List<String> rows(byte[] rendered) throws Exception {
        try (XWPFDocument out = open(rendered)) {
            List<String> texts = new ArrayList<>();
            for (XWPFTableRow row : out.getTables().get(0).getRows()) {
                texts.add(row.getCell(0).getText());
            }
            return texts;
        }
    }

    private List<String> render(List<Map<String, Object>> customers, String... rowTexts) throws Exception {
        return rows(renderer.renderBytes(template(rowTexts), context(customers)));
    }

    private static final String CUSTOMER = "{{customers.name}}";
    private static final String ORDER = "{{customers.orders.orderNumber}}";
    private static final String ITEM = "{{customers.orders.items.productName}}";

    // ------------------------------------------------------------ expansion

    @Test
    void eachLevelRepeatsForTheRowsOfItsOwnParent() throws Exception {
        // before M1d a two-relation token was not a token at all: it stayed literal in one row per order
        assertThat(render(customers(), CUSTOMER, ORDER, ITEM))
                .containsExactly("Head", "K1", "O1", "A1", "A2", "O2", "B1", "K2", "O3", "C1");
    }

    @Test
    void theProductionRegistryRendersTheCustomersOrdersItemsChain() throws Exception {
        WordFileTemplateRenderer production = new WordFileTemplateRenderer(mock(FileStorageService.class));

        assertThat(rows(production.renderBytes(template(CUSTOMER, ORDER, ITEM), context(customers()))))
                .containsExactly("Head", "K1", "O1", "A1", "A2", "O2", "B1", "K2", "O3", "C1");
    }

    @Test
    void aRunOfOnlyTheDeepestRowsRepeatsEveryGrandchild() throws Exception {
        assertThat(render(customers(), CUSTOMER, ITEM)).containsExactly("Head", "K1", "A1", "A2", "B1", "K2", "C1");
        assertThat(render(customers(), ITEM)).containsExactly("Head", "A1", "A2", "B1", "C1");
    }

    @Test
    void zeroChildrenAtAnyLevelGiveOneBlankRowOfThatLevel() throws Exception {
        List<Map<String, Object>> customers = List.of(customer("K1", order("O1"), order("O2", item("B1"))),
                customer("K2"));

        assertThat(render(customers, CUSTOMER, ORDER, ITEM))
                .containsExactly("Head", "K1", "O1", "", "O2", "B1", "K2", "", "");
        assertThat(render(customers, CUSTOMER, ITEM)).containsExactly("Head", "K1", "", "B1", "K2", "");
    }

    @Test
    void parentAndChildTokensInsideADeeperRowShowTheirOwnAncestors() throws Exception {
        assertThat(render(customers(), ITEM + " of " + ORDER + " for " + CUSTOMER))
                .containsExactly("Head", "A1 of O1 for K1", "A2 of O1 for K1", "B1 of O2 for K1", "C1 of O3 for K2");
    }

    @Test
    void rowsBeforeAndAfterADeeperRunStayOncePerTheirLevel() throws Exception {
        assertThat(render(customers(), CUSTOMER, ORDER, ITEM, "End " + ORDER, "Total " + CUSTOMER))
                .containsExactly("Head",
                        "K1", "O1", "A1", "A2", "End O1", "O2", "B1", "End O2", "Total K1",
                        "K2", "O3", "C1", "End O3", "Total K2");
    }

    @Test
    void aDuplicatedParentRepeatsItsWholeTree() throws Exception {
        Map<String, Object> k1 = customer("K1", order("O1", item("A1"), item("A2")));

        assertThat(render(List.of(k1, k1), CUSTOMER, ORDER, ITEM))
                .containsExactly("Head", "K1", "O1", "A1", "A2", "K1", "O1", "A1", "A2");
    }

    @Test
    void rowsNamingSiblingRelationPathsAreNotDetailRows() throws Exception {
        // orders and shipments are two branches of customers: neither row is a detail row, so both show the first
        // order (and item) of the record, once per customer
        assertThat(render(customers(), CUSTOMER, ORDER + " / {{customers.shipments.shipmentNumber}}",
                ITEM + " / {{customers.shipments.shipmentNumber}}"))
                .containsExactly("Head", "K1", "O1 / S-K1", "A1 / S-K1", "K2", "O3 / S-K2", "C1 / S-K2");
    }

    @Test
    void aBrokenOrUnregisteredPathStaysLiteral() throws Exception {
        assertThat(render(customers(), CUSTOMER, "{{customers.items.productName}}"))
                .containsExactly("Head", "K1", "K2", "{{customers.items.productName}}");
    }

    // ------------------------------------------------------------ produced-row cap

    @Test
    void theRenderedRowCapCountsEveryLevelBeforeAnythingIsCloned() throws Exception {
        byte[] template = template(CUSTOMER, ORDER, ITEM);
        // K1, O1, A1, A2, O2, B1, K2, O3, C1 = 9 rows
        ReflectionTestUtils.setField(renderer, "maxRenderedRows", 8);
        assertThatThrownBy(() -> renderer.renderBytes(template, context(customers())))
                .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("maximum 8");

        ReflectionTestUtils.setField(renderer, "maxRenderedRows", 9);
        assertThat(rows(renderer.renderBytes(template, context(customers())))).hasSize(10);
    }

    // ------------------------------------------------------------ vertical merges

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
            row.getCell(1).setText(rows[i][1]);
        }
        return WordDocxFixtures.write(doc);
    }

    private static String merge(XWPFTableCell cell) {
        var tcPr = cell.getCTTc().getTcPr();
        if (tcPr == null || !tcPr.isSetVMerge()) {
            return "-";
        }
        return !tcPr.getVMerge().isSetVal() || tcPr.getVMerge().getVal() == STMerge.CONTINUE ? "C" : "R";
    }

    /** Per row: the merge of column 0 and the text of column 1; every continue cell follows a merged cell. */
    private List<String> mergeRows(byte[] rendered) throws Exception {
        try (XWPFDocument out = open(rendered)) {
            List<String> texts = new ArrayList<>();
            List<XWPFTableRow> rows = out.getTables().get(0).getRows();
            for (int r = 0; r < rows.size(); r++) {
                String merge = merge(rows.get(r).getCell(0));
                if ("C".equals(merge)) {
                    assertThat(merge(rows.get(r - 1).getCell(0))).as("above row %d", r).isNotEqualTo("-");
                }
                texts.add(merge + " " + rows.get(r).getCell(1).getText());
            }
            return texts;
        }
    }

    @Test
    void aMergeFromAChildRowOverItsGrandchildrenRepeatsPerChild() throws Exception {
        byte[] template = mergeTemplate(new String[] { null, CUSTOMER }, new String[] { "R", ORDER },
                new String[] { "C", ITEM });
        List<Map<String, Object>> customers = List.of(
                customer("K1", order("O1", item("A1"), item("A2")), order("O2", item("B1"))),
                customer("K2", order("O3")));

        assertThat(mergeRows(renderer.renderBytes(template, context(customers)))).containsExactly("- H1",
                "- K1", "R O1", "C A1", "C A2", "R O2", "C B1", "- K2", "R O3", "C ");
    }

    @Test
    void aMergeFromAGrandchildRowPastItsRunSpansEveryGrandchild() throws Exception {
        byte[] template = mergeTemplate(new String[] { null, ORDER }, new String[] { "R", ITEM },
                new String[] { "C", "End " + ORDER });

        assertThat(mergeRows(renderer.renderBytes(template, context(customers())))).containsExactly("- H1",
                "- O1", "R A1", "C A2", "C End O1", "- O2", "R B1", "C End O2", "- O3", "R C1", "C End O3");
    }

    @Test
    void aMergeIntoTheFirstRowOfARepeatedNestedRunRestartsInEachFurtherCopy() throws Exception {
        byte[] template = mergeTemplate(new String[] { "R", CUSTOMER }, new String[] { "C", ORDER },
                new String[] { null, ITEM });

        assertThat(mergeRows(renderer.renderBytes(template, context(customers())))).containsExactly("- H1",
                "R K1", "C O1", "- A1", "- A2", "R O2", "- B1", "R K2", "C O3", "- C1");
    }

    // ------------------------------------------------------------ M1b nested tables stay one level

    private static XWPFTable nested(XWPFTableCell cell, String... rowTexts) {
        XmlCursor cursor = cell.getParagraphs().get(0).getCTP().newCursor();
        XWPFTable nested = cell.insertNewTbl(cursor);
        cursor.dispose();
        for (String text : rowTexts) {
            nested.getCTTbl().addNewTr().addNewTc().addNewP().addNewR().addNewT().setStringValue(text);
        }
        return nested;
    }

    @Test
    void aDeeperTokenInANestedChildBlockFillsWithinItsChildButDoesNotExpandFurther() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(2, 2);
        table.getRow(0).getCell(0).setText("Customer");
        table.getRow(1).getCell(0).setText(CUSTOMER);
        nested(table.getRow(1).getCell(1), "Orders", ORDER + ": " + ITEM, ITEM);

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context(customers()));

        try (XWPFDocument out = open(rendered)) {
            XWPFTable t = out.getTables().get(0);
            assertThat(t.getRows()).hasSize(3);
            // both rows bind to orders (their first relation) and repeat per order; the item is the order's first
            assertThat(nestedTexts(t.getRow(1).getCell(1))).containsExactly("Orders", "O1: A1", "A1", "O2: B1", "B1");
            assertThat(nestedTexts(t.getRow(2).getCell(1))).containsExactly("Orders", "O3: C1", "C1");
        }
    }

    private static List<String> nestedTexts(XWPFTableCell cell) {
        List<String> texts = new ArrayList<>();
        cell.getTables().get(0).getRows().forEach(r -> texts.add(r.getCell(0).getText()));
        return texts;
    }
}
