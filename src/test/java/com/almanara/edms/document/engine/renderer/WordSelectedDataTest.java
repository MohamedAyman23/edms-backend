package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.MissingTemplateDataException;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;

/**
 * DE-03 for Word: generating a document ({@code render(storageKey, ...)}) refuses a token of a selected table that
 * reads a field or relation the selection does not include, in a paragraph, a repeating row or a nested detail row
 * (the production {@code customers.orders.items} chain); {@code renderBytes} (previews) stays lenient.
 */
class WordSelectedDataTest {

    private static final String KEY = "templates/t.docx";

    private final FileStorageService storage = mock(FileStorageService.class);
    private final WordFileTemplateRenderer renderer = new WordFileTemplateRenderer(storage);

    // ------------------------------------------------------------ refused

    @Test
    void aParagraphTokenOfAFieldTheSelectionDoesNotIncludeFails() throws Exception {
        assertThatThrownBy(() -> generate(document("Notes: {{orders.notes}}"), orders(order("O1"))))
                .isInstanceOf(MissingTemplateDataException.class)
                .hasMessage("Template token {{orders.notes}} at the Word template reads field 'notes' of orders, which"
                        + " the document's selection does not include; add it to the selection.");
    }

    @Test
    void aRepeatingRowTokenOfAFieldTheSelectionDoesNotIncludeFails() throws Exception {
        assertThatThrownBy(() -> generate(table("{{orders.orderNumber}} {{orders.notes}}"),
                orders(order("O1"), order("O2"))))
                .isInstanceOf(MissingTemplateDataException.class).hasMessageContaining("field 'notes' of orders");
    }

    @Test
    void aNestedDetailRowReadingAnUnselectedChildFieldOrRelationFails() throws Exception {
        byte[] template = table("{{customers.companyName}}", "{{customers.orders.orderNumber}}",
                "{{customers.orders.items.color}}");

        assertThatThrownBy(() -> generate(template, customers(customer("K1", order("O1", item("A1"))))))
                .isInstanceOf(MissingTemplateDataException.class)
                .hasMessageContaining("field 'color' of customers.orders.items");

        Map<String, Object> withoutItems = new LinkedHashMap<>(Map.of("orderNumber", "O1"));
        assertThatThrownBy(() -> generate(template, customers(customer("K1", withoutItems))))
                .isInstanceOf(MissingTemplateDataException.class)
                .hasMessageContaining("relation 'items' of customers.orders");
    }

    // ------------------------------------------------------------ still blank

    @Test
    void aNullValueATableWithoutASelectionAndZeroChildrenStillRenderBlank() throws Exception {
        Map<String, Object> order = order("O1");
        order.put("notes", null);
        assertThat(paragraphs(generate(document("[{{orders.notes}}] [{{customers.companyName}}]"), orders(order))))
                .containsExactly("[] []");

        assertThat(rows(generate(table("{{customers.companyName}}", "{{customers.orders.orderNumber}}",
                "{{customers.orders.items.productName}}"), customers(customer("K1", order("O1"))))))
                .containsExactly("Head", "K1", "O1", "");
    }

    @Test
    void renderBytesStaysLenientForPreviews() throws Exception {
        assertThat(paragraphs(renderer.renderBytes(document("[{{orders.notes}}]"), orders(order("O1")))))
                .containsExactly("[]");
    }

    // The template preview: Word sample data has no relation children, so only the lenient path can preview it.
    @Test
    void aWordPreviewWithRelationTokensStillRenders() throws Exception {
        byte[] template = table("{{orders.orderNumber}}", "{{orders.items.productName}}");
        DocumentContext sample = new com.almanara.edms.document.engine.service.SampleDataFactory()
                .buildSampleContextFromWord(document("{{orders.orderNumber}}"), null);

        assertThat(rows(renderer.renderBytes(template, sample)))
                .containsExactly("Head", "Sample orderNumber 1", "", "Sample orderNumber 2", "");
        assertThatThrownBy(() -> generate(template, sample)).isInstanceOf(MissingTemplateDataException.class);
    }

    // ------------------------------------------------------------ helpers

    @SafeVarargs
    private static Map<String, Object> order(String number, Map<String, Object>... items) {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("orderNumber", number);
        order.put(ChildRows.keyFor("items"), new ChildRows(List.of(items)));
        return order;
    }

    private static Map<String, Object> item(String product) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("productName", product);
        return item;
    }

    @SafeVarargs
    private static Map<String, Object> customer(String name, Map<String, Object>... orders) {
        Map<String, Object> customer = new LinkedHashMap<>();
        customer.put("companyName", name);
        customer.put(ChildRows.keyFor("orders"), new ChildRows(List.of(orders)));
        return customer;
    }

    @SafeVarargs
    private static DocumentContext orders(Map<String, Object>... orders) {
        return context(new TableData("orders", List.of(orders)));
    }

    @SafeVarargs
    private static DocumentContext customers(Map<String, Object>... customers) {
        return context(new TableData("customers", List.of(customers)));
    }

    private static DocumentContext context(TableData table) {
        return new DocumentContext("DOC-1", "TYPE", "Type", "PROCESSING", "V1.0", null, Map.of(), List.of(table),
                Map.of());
    }

    private static byte[] document(String paragraph) throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText(paragraph);
        return WordDocxFixtures.write(doc);
    }

    /** A table with a "Head" row, then one row per text. */
    private static byte[] table(String... rowTexts) throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(rowTexts.length + 1, 1);
        table.getRow(0).getCell(0).setText("Head");
        for (int i = 0; i < rowTexts.length; i++) {
            table.getRow(i + 1).getCell(0).setText(rowTexts[i]);
        }
        return WordDocxFixtures.write(doc);
    }

    /** Generation: the template comes from storage, as {@code DocumentEngineService} renders it. */
    private byte[] generate(byte[] template, DocumentContext context) {
        when(storage.downloadFile(KEY)).thenReturn(new FileDownloadResponse(template, "t.docx", "x", template.length));
        return renderer.render(KEY, context);
    }

    private static List<String> paragraphs(byte[] docx) throws Exception {
        try (XWPFDocument out = new XWPFDocument(new ByteArrayInputStream(docx))) {
            return out.getParagraphs().stream().map(XWPFParagraph::getText).toList();
        }
    }

    private static List<String> rows(byte[] docx) throws Exception {
        try (XWPFDocument out = new XWPFDocument(new ByteArrayInputStream(docx))) {
            List<String> texts = new ArrayList<>();
            for (XWPFTableRow row : out.getTables().get(0).getRows()) {
                texts.add(row.getCell(0).getText());
            }
            return texts;
        }
    }
}
