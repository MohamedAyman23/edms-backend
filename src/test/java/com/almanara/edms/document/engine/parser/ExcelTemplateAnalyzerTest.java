package com.almanara.edms.document.engine.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.AnalyzedTemplate;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.relation.RelationDefinition;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateBlock;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateMetadata;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.document.template.dto.TemplateTokenIssue;
import com.almanara.edms.file.service.FileStorageService;

/** DE-16B Phase 1: the Excel analyzer validates relation tokens and reports the renderer's layout rules. */
class ExcelTemplateAnalyzerTest {

    private static final String S = "S";

    private final DataFetcherService dataFetcher = mock(DataFetcherService.class);
    private final ExcelTemplateMetadataService metadataService = mock(ExcelTemplateMetadataService.class);
    private final ExcelTemplateAnalyzer analyzer = new ExcelTemplateAnalyzer(dataFetcher, metadataService);

    @BeforeEach
    void registeredTables() {
        when(dataFetcher.isTableRegistered(anyString())).thenAnswer(call -> !"nosuch".equals(call.getArgument(0)));
    }

    @Test
    void aRegisteredRelationFieldInADetailRowIsValid() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));

        AnalyzedTemplate analyzed = analyze(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, "{{orders.items.productName}}");
        });

        assertThat(analyzed.validation().valid()).isTrue();
        assertThat(analyzed.tokens()).extracting(TemplateCellToken::tableName, TemplateCellToken::fieldName)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("orders", "orderNumber"),
                        org.assertj.core.groups.Tuple.tuple("orders", "items.productName"));
    }

    @Test
    void anUnknownRelationPathIsInvalid() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 0, "orders"));

        AnalyzedTemplate analyzed = analyze(s -> text(s, 0, 0, "{{orders.orderNumber}} {{orders.foo.bar}}"));

        assertThat(analyzed.validation().valid()).isFalse();
        assertThat(invalidMessages(analyzed)).containsExactly("Unknown relation path 'foo' on orders.");
    }

    @Test
    void anUnknownChildFieldIsInvalid() throws Exception {
        doThrow(new IllegalArgumentException("Unknown field 'nope' on order_items"))
                .when(dataFetcher).validateFieldNames("orders", List.of("items.nope"));
        blocks(new ExcelTemplateBlock(S, 0, 0, "orders"));

        AnalyzedTemplate analyzed = analyze(s -> text(s, 0, 0, "{{orders.items.nope}}"));

        assertThat(invalidMessages(analyzed)).containsExactly("Unknown field 'nope' on order_items");
    }

    @Test
    void aTemplateOfOnlyRelationAggregatesHasTokens() throws Exception {
        blocks();

        AnalyzedTemplate analyzed = analyze(s -> {
            text(s, 0, 0, "{{sum:orders.items.qty}}");
            text(s, 1, 0, "Items: {{collection:orders.items.productName|; }}");
        });

        assertThat(analyzed.validation().valid()).isTrue();
        assertThat(analyzed.validation().tokensFound()).isEqualTo(2);
        assertThat(analyzed.tokens()).extracting(TemplateCellToken::fieldName)
                .containsExactly("items.qty", "items.productName");
    }

    @Test
    void flatAggregatesAndFlatFormulaReferencesAreNotListedAsBefore() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 0, "orders"));

        AnalyzedTemplate analyzed = analyze(s -> {
            text(s, 0, 0, "{{orders.total}}");
            text(s, 2, 0, "{{sum:orders.total}} {{collection:orders.total}}");
            text(s, 3, 0, "{{formula:SUM(@orders.total)}}");
        });

        assertThat(analyzed.tokens()).extracting(TemplateCellToken::rawToken).containsExactly("{{orders.total}}");
        assertThat(analyzed.validation().valid()).isTrue();
    }

    @Test
    void aRelationReferenceInAFormulaIsListedAndRefused() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));

        AnalyzedTemplate analyzed = analyze(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, "{{orders.items.qty}}");
            text(s, 3, 0, "{{formula:SUM(@orders.items.qty)}}");
        });

        assertThat(analyzed.tokens()).extracting(TemplateCellToken::rawToken).contains("@orders.items.qty");
        assertThat(invalidMessages(analyzed))
                .containsExactly("Relation references in formulas are not supported yet: @orders.items.qty at S!A4.");
    }

    @Test
    void aNestedTemplateOfOrderItemAndLineRowsIsValid() throws Exception {
        analyzer.useRelationRegistry(new RelationRegistry(List.of(
                new RelationDefinition("orders", "items", "order_items", "order", List.of()),
                new RelationDefinition("order_items", "lines", "item_lines", "item", List.of()))));
        blocks(new ExcelTemplateBlock(S, 0, 2, "orders"));

        AnalyzedTemplate analyzed = analyze(s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, "{{orders.items.productName}} {{sum:orders.items.lines.qty}}");
            text(s, 2, 0, "{{orders.items.productName}} {{orders.items.lines.text}}");
        });

        assertThat(analyzed.validation().valid()).isTrue();
        assertThat(analyzed.tokens()).extracting(TemplateCellToken::fieldName)
                .contains("items.lines.qty", "items.lines.text");
    }

    @Test
    void aRowNamingTwoBranchesIsRefusedWithTheRenderersMessage() throws Exception {
        analyzer.useRelationRegistry(new RelationRegistry(List.of(
                new RelationDefinition("orders", "items", "order_items", "order", List.of()),
                new RelationDefinition("order_items", "lines", "item_lines", "item", List.of()),
                new RelationDefinition("order_items", "notes", "item_notes", "item", List.of()))));
        blocks(new ExcelTemplateBlock(S, 0, 0, "orders"));

        AnalyzedTemplate analyzed = analyze(s -> {
            text(s, 0, 0, "{{orders.items.productName}} {{orders.items.lines.text}}");
            text(s, 0, 1, "{{orders.items.notes.text}}");
        });

        // the same text ExcelNestedMasterDetailTest#aRowNamingTwoBranchesBelowTheSameItemIsRefused pins for rendering
        assertThat(invalidMessages(analyzed)).containsExactly("Row S!1 of the repeating block of table 'orders'"
                + " names more than one relation [items, items.lines, items.notes]; a detail row repeats for exactly"
                + " one relation path.");
    }

    @Test
    void layoutIssuesAreTheRenderersOwnRefusals() throws Exception {
        blocks(new ExcelTemplateBlock(S, 1, 1, "orders"));
        Consumer<Sheet> template = s -> {
            text(s, 0, 0, "{{orders.items.productName}}");
            text(s, 1, 0, "{{orders.orderNumber}}");
        };

        AnalyzedTemplate analyzed = analyze(template);

        ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
                new ExcelWorkbookService(), metadataService);
        DocumentContext context = new DocumentContext("D", "T", "T", "DRAFT", "1", null, Map.of(),
                List.of(new TableData("orders", List.of(Map.of("orderNumber", "O1")))), Map.of());
        assertThatThrownBy(() -> renderer.renderBytes(bytes(template), context))
                .hasMessage(invalidMessages(analyzed).get(0));
        assertThat(invalidMessages(analyzed)).containsExactly("Relation field {{orders.items.productName}} at S!A1"
                + " must be in a detail row of a repeating block of table 'orders'.");
    }

    // What the template preview does: analyze, build sample data from the tokens, render.
    @Test
    void aMasterDetailPreviewShowsSampleChildrenUnderEachSampleParent() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 1, "orders"));
        Consumer<Sheet> template = s -> {
            text(s, 0, 0, "{{orders.orderNumber}}");
            text(s, 1, 0, "{{orders.items.productName}}");
        };
        DocumentContext sample = new com.almanara.edms.document.engine.service.SampleDataFactory()
                .buildSampleContext(analyze(template), null);
        ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
                new ExcelWorkbookService(), metadataService);

        try (XSSFWorkbook out = new XSSFWorkbook(
                new java.io.ByteArrayInputStream(renderer.renderBytes(bytes(template), sample)))) {
            Sheet sheet = out.getSheet(S);
            List<String> columnA = new java.util.ArrayList<>();
            sheet.forEach(row -> columnA.add(row.getCell(0).getStringCellValue()));
            assertThat(columnA).containsExactly("Sample orderNumber 1", "Sample productName 1",
                    "Sample productName 2", "Sample orderNumber 2", "Sample productName 1", "Sample productName 2");
        }
    }

    // The production registry (no test registry): customers.orders.items validates and renders as customer, order and
    // item rows.
    @Test
    void theProductionCustomersOrdersItemsChainIsValidAndRenders() throws Exception {
        blocks(new ExcelTemplateBlock(S, 0, 2, "customers"));
        Consumer<Sheet> template = s -> {
            text(s, 0, 0, "{{customers.companyName}}");
            text(s, 1, 0, "{{customers.orders.orderNumber}}");
            text(s, 2, 0, "{{customers.orders.items.productName}}");
        };

        assertThat(analyze(template).validation().valid()).isTrue();

        Map<String, Object> order = new java.util.LinkedHashMap<>(Map.of("orderNumber", "O1"));
        order.put(com.almanara.edms.document.engine.dto.ChildRows.keyFor("items"),
                new com.almanara.edms.document.engine.dto.ChildRows(List.of(Map.of("productName", "A1"),
                        Map.of("productName", "A2"))));
        Map<String, Object> customer = new java.util.LinkedHashMap<>(Map.of("companyName", "K1"));
        customer.put(com.almanara.edms.document.engine.dto.ChildRows.keyFor("orders"),
                new com.almanara.edms.document.engine.dto.ChildRows(List.of(order)));
        DocumentContext context = new DocumentContext("D", "T", "T", "DRAFT", "1", null, Map.of(),
                List.of(new TableData("customers", List.of(customer))), Map.of());
        ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
                new ExcelWorkbookService(), metadataService);

        try (XSSFWorkbook out = new XSSFWorkbook(
                new java.io.ByteArrayInputStream(renderer.renderBytes(bytes(template), context)))) {
            List<String> columnA = new java.util.ArrayList<>();
            out.getSheet(S).forEach(row -> columnA.add(row.getCell(0).getStringCellValue()));
            assertThat(columnA).containsExactly("K1", "O1", "A1", "A2");
        }
    }

    // ------------------------------------------------------------ helpers

    private void blocks(ExcelTemplateBlock... blocks) {
        when(metadataService.readMetadata(any())).thenReturn(new ExcelTemplateMetadata(1, List.of(blocks)));
    }

    private AnalyzedTemplate analyze(Consumer<Sheet> builder) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            builder.accept(wb.createSheet(S));
            return analyzer.analyze(wb);
        }
    }

    private static byte[] bytes(Consumer<Sheet> builder) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            builder.accept(wb.createSheet(S));
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static List<String> invalidMessages(AnalyzedTemplate analyzed) {
        return analyzed.validation().issues().stream().filter(issue -> !issue.valid())
                .map(TemplateTokenIssue::message).toList();
    }

    private static void text(Sheet sheet, int row, int col, String value) {
        Row r = sheet.getRow(row) != null ? sheet.getRow(row) : sheet.createRow(row);
        r.createCell(col).setCellValue(value);
    }
}
