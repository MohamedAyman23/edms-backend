package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.file.service.FileStorageService;

/** E7: tokens are replaced in one pass; a replacement is never rescanned for further tokens. */
class ExcelTemplateRendererTokenTest {

    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
            new ExcelWorkbookService(), new ExcelTemplateMetadataService());

    private DocumentContext context(List<Map<String, Object>> rows, Map<String, String> runtime) {
        return new DocumentContext("N1", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(), Map.of(),
                List.of(new TableData("items", rows)), runtime);
    }

    private List<Map<String, Object>> rows(Object... names) {
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        int qty = 1;
        for (Object name : names) {
            rows.add(Map.of("name", name, "qty", qty++));
        }
        return rows;
    }

    /** Renders a one-sheet template whose column A holds the given cell texts and returns the rendered A cells. */
    private List<String> render(DocumentContext context, String... cells) throws Exception {
        byte[] template;
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("S");
            for (int i = 0; i < cells.length; i++) {
                sheet.createRow(i).createCell(0).setCellValue(cells[i]);
            }
            workbook.write(out);
            template = out.toByteArray();
        }
        try (Workbook result = new XSSFWorkbook(new ByteArrayInputStream(renderer.renderBytes(template, context)))) {
            List<String> values = new java.util.ArrayList<>();
            for (int i = 0; i < cells.length; i++) {
                values.add(result.getSheet("S").getRow(i).getCell(0).getStringCellValue());
            }
            return values;
        }
    }

    // ------------------------------------------------------------ values containing tokens stay literal

    @Test
    void collectionValuesContainingTokensStayLiteral() throws Exception {
        DocumentContext context = context(rows("{{document.number}}", "{{runtime:k|X}}", "{{items.qty}}"),
                Map.of("k", "runtime-value"));

        List<String> out = render(context, "Names: {{collection:items.name|; }}");

        assertThat(out.get(0)).isEqualTo("Names: {{document.number}}; {{runtime:k|X}}; {{items.qty}}");
    }

    @Test
    void runtimeValuesContainingTokensStayLiteral() throws Exception {
        DocumentContext context = context(rows("a", "b"),
                Map.of("k", "{{items.name}} {{sum:items.qty}} {{document.number}} {{collection:items.name}}"));

        List<String> out = render(context, "R= {{runtime:k}}");

        assertThat(out.get(0))
                .isEqualTo("R= {{items.name}} {{sum:items.qty}} {{document.number}} {{collection:items.name}}");
    }

    @Test
    void aRuntimeDefaultIsLiteralToo() throws Exception {
        List<String> out = render(context(rows("a"), Map.of()), "D= {{runtime:missing|{x}}}");

        assertThat(out.get(0)).isEqualTo("D= {x}");
    }

    @Test
    void scalarValuesContainingTokensStayLiteralAndMatchTheSoleTokenResult() throws Exception {
        DocumentContext context = context(rows("{{document.number}}", "b"), Map.of());

        List<String> out = render(context, "{{items.name}}", "Name: {{items.name}}");

        assertThat(out.get(0)).isEqualTo("{{document.number}}"); // sole token (typed path)
        assertThat(out.get(1)).isEqualTo("Name: {{document.number}}"); // mixed text: same value, not expanded
    }

    // ------------------------------------------------------------ every token kind in one cell

    @Test
    void multipleTokenTypesInOneCellStillResolve() throws Exception {
        DocumentContext context = context(rows("a", "b"), Map.of("u", "bob"));

        List<String> out = render(context,
                "Doc {{document.number}} total {{sum:items.qty}} names {{collection:items.name|, }} user {{runtime:u|anon}}"
                        + " default {{runtime:none|anon}} first {{items.name}}");

        assertThat(out.get(0)).isEqualTo("Doc N1 total 3 names a, b user bob default anon first a");
    }

    @Test
    void theSameTokenKindRepeatedInOneCellResolvesEachOccurrence() throws Exception {
        List<String> out = render(context(rows("a", "b"), Map.of()), "{{sum:items.qty}}/{{sum:items.qty}} {{document.number}}-{{document.number}}");

        assertThat(out.get(0)).isEqualTo("3/3 N1-N1");
    }

    // ------------------------------------------------------------ unknown / malformed tokens

    @Test
    void unknownAndMalformedTokensAreLeftUntouched() throws Exception {
        String text = "{{unknown}} {{sum:items}} {{collection:items}} {{items.name {{ items.name }} {{runtime:}} {{a.b.c}}";

        List<String> out = render(context(rows("a"), Map.of()), text);

        assertThat(out.get(0)).isEqualTo(text);
    }

    @Test
    void aMalformedTokenDoesNotStopTheValidOnesAroundIt() throws Exception {
        List<String> out = render(context(rows("a"), Map.of()), "{{unknown}} {{items.name}} {{sum:items}}");

        assertThat(out.get(0)).isEqualTo("{{unknown}} a {{sum:items}}");
    }

    // ------------------------------------------------------------ DE-16A: resolution behaviour (characterization)

    private DocumentContext contextWithTable(String tableName, List<Map<String, Object>> rows) {
        return new DocumentContext("N1", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(), Map.of(),
                List.of(new TableData(tableName, rows)), Map.of());
    }

    @Test
    void anUnknownTableOrFieldRendersBlank() throws Exception {
        List<String> out = render(context(rows("a"), Map.of()), "[{{nosuch.name}}]", "[{{items.nosuch}}]");

        assertThat(out).containsExactly("[]", "[]");
    }

    @Test
    void theTableNameOfATokenIsCaseInsensitive() throws Exception {
        List<String> out = render(context(rows("a", "b"), Map.of()), "[{{Items.name}}]",
                "[{{collection:ITEMS.name}}]", "[{{sum:Items.qty}}]");

        assertThat(out).containsExactly("[a]", "[a, b]", "[3]");
    }

    @Test
    void aContextTableNameWithSurroundingSpacesStillResolves() throws Exception {
        List<String> out = render(contextWithTable(" items ", rows("a", "b")), "[{{items.name}}]",
                "[{{collection:items.name}}]", "[{{sum:items.qty}}]");

        assertThat(out).containsExactly("[a]", "[a, b]", "[3]");
    }

    @Test
    void aCollectionUsesCommaSpaceByDefaultAndTheEscapedDelimitersVerbatim() throws Exception {
        List<String> out = render(context(rows("a", "b", "c"), Map.of()), "{{collection:items.name}}",
                "{{collection:items.name|; }}", "{{collection:items.name|\\n}}",
                "{{collection:items.name|\\t}}", "{{collection:items.name|\\|}}");

        assertThat(out).containsExactly("a, b, c", "a; b; c", "a\nb\nc", "a\tb\tc", "a|b|c");
    }

    @Test
    void aCollectionSkipsNullValues() throws Exception {
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        for (String name : new String[] { "a", null, "c" }) {
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("name", name);
            rows.add(row);
        }

        List<String> out = render(contextWithTable("items", rows), "[{{collection:items.name}}]");

        assertThat(out).containsExactly("[a, c]");
    }

    @Test
    void aCollectionOfAnEmptyOrMissingTableIsEmptyText() throws Exception {
        List<String> out = render(contextWithTable("items", List.of()), "[{{collection:items.name}}]",
                "[{{collection:nosuch.name}}]");

        assertThat(out).containsExactly("[]", "[]");
    }
}
