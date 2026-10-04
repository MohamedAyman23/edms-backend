package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.file.service.FileStorageService;

/** E9: tokens are filled wherever a Word document can hold them, values are written safely, and null input is handled. */
class WordRendererRobustnessTest {

    private final FileStorageService storage = mock(FileStorageService.class);
    private final WordFileTemplateRenderer renderer = new WordFileTemplateRenderer(storage);

    // ------------------------------------------------------------ fixtures

    private DocumentContext context(List<TableData> tables) {
        return new DocumentContext("DOC-1", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(), Map.of(), tables, Map.of());
    }

    private DocumentContext context(Object name) {
        Map<String, Object> row = new java.util.HashMap<>();
        row.put("name", name);
        return context(List.of(new TableData("items", List.of(row))));
    }

    private XWPFDocument open(byte[] docx) throws Exception {
        return new XWPFDocument(new ByteArrayInputStream(docx));
    }

    // ------------------------------------------------------------ headers and footers

    @Test
    void aTokenInTheHeaderIsFilled() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("Body");
        XWPFHeader header = doc.createHeader(HeaderFooterType.DEFAULT);
        header.createParagraph().createRun().setText("Header {{document.number}} / {{items.name}}");

        try (XWPFDocument out = open(renderer.renderBytes(WordDocxFixtures.write(doc), context("n0")))) {
            assertThat(out.getHeaderList().get(0).getParagraphs().get(0).getText()).isEqualTo("Header DOC-1 / n0");
        }
    }

    @Test
    void aTokenInTheFooterIsFilled() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("Body");
        XWPFFooter footer = doc.createFooter(HeaderFooterType.DEFAULT);
        footer.createParagraph().createRun().setText("Page of {{document.number}}");

        try (XWPFDocument out = open(renderer.renderBytes(WordDocxFixtures.write(doc), context("n0")))) {
            assertThat(out.getFooterList().get(0).getParagraphs().get(0).getText()).isEqualTo("Page of DOC-1");
        }
    }

    @Test
    void aTokenInATableInsideTheHeaderIsFilled() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("Body");
        XWPFHeader header = doc.createHeader(HeaderFooterType.DEFAULT);
        XWPFTable table = header.createTable(1, 1);
        table.getRow(0).getCell(0).setText("{{document.number}}");

        try (XWPFDocument out = open(renderer.renderBytes(WordDocxFixtures.write(doc), context("n0")))) {
            assertThat(out.getHeaderList().get(0).getTables().get(0).getRow(0).getCell(0).getText())
                    .isEqualTo("DOC-1");
        }
    }

    // ------------------------------------------------------------ nested tables, text boxes, content controls

    @Test
    void aTokenInANestedTableIsFilled() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable outer = doc.createTable(1, 1);
        WordDocxFixtures.addNestedTable(outer, "Nested {{document.number}} {{items.name}}");

        try (XWPFDocument out = open(renderer.renderBytes(WordDocxFixtures.write(doc), context("n0")))) {
            XWPFTable nested = out.getTables().get(0).getRow(0).getCell(0).getTables().get(0);
            assertThat(nested.getRow(0).getCell(0).getText()).isEqualTo("Nested DOC-1 n0");
        }
    }

    @Test
    void aTokenInATextBoxIsFilled() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        WordDocxFixtures.addTextBox(doc.createParagraph(), "Box {{document.number}}");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context("n0"));

        String xml = WordDocxFixtures.part(rendered, "word/document.xml");
        assertThat(xml).contains("txbxContent").contains("Box DOC-1").doesNotContain("{{document.number}}");
    }

    @Test
    void aTokenInABlockContentControlIsFilled() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("Body");
        WordDocxFixtures.addContentControl(doc, "Control {{document.number}}");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context("n0"));

        String xml = WordDocxFixtures.part(rendered, "word/document.xml");
        assertThat(xml).contains("sdtContent").contains("Control DOC-1").doesNotContain("{{document.number}}");
    }

    @Test
    void aValueContainingATokenIsNotExpandedASecondTimeInAnyLocation() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("{{items.name}}");
        doc.createHeader(HeaderFooterType.DEFAULT).createParagraph().createRun().setText("{{items.name}}");
        XWPFTable outer = doc.createTable(1, 1);
        WordDocxFixtures.addNestedTable(outer, "{{items.name}}");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context("{{document.number}}"));

        try (XWPFDocument out = open(rendered)) {
            assertThat(out.getParagraphs().get(0).getText()).isEqualTo("{{document.number}}");
            assertThat(out.getHeaderList().get(0).getParagraphs().get(0).getText()).isEqualTo("{{document.number}}");
            assertThat(out.getTables().get(0).getRow(0).getCell(0).getTables().get(0).getRow(0).getCell(0).getText())
                    .isEqualTo("{{document.number}}");
        }
    }

    // ------------------------------------------------------------ multi-line values

    @Test
    void aMultiLineValueBecomesRealLineBreaks() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("Address: {{items.name}}!");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context("line1\nline2\r\nline3"));

        String xml = WordDocxFixtures.part(rendered, "word/document.xml");
        assertThat(xml).containsPattern("Address: line1</w:t>\\s*<w:br/>\\s*<w:t[^>]*>line2</w:t>\\s*<w:br/>\\s*<w:t[^>]*>line3!</w:t>");
        assertThat(xml).doesNotContain("&#13;").doesNotContain("line1\nline2");
    }

    // ------------------------------------------------------------ invalid XML characters

    @Test
    void invalidControlCharactersAreRemovedSoTheDocumentStillOpens() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("Name: {{items.name}}");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc),
                context("A\u0001B\u0000C\u000BD￾E\ud800F\tG"));

        try (XWPFDocument reopened = open(rendered)) { // fails with the control characters left in
            assertThat(reopened.getParagraphs().get(0).getText()).isEqualTo("Name: ABCDEF\tG");
        }
        assertThat(WordDocxFixtures.part(rendered, "word/document.xml")).doesNotContain("\u0001").doesNotContain("\u0000");
    }

    // ------------------------------------------------------------ null input

    @Test
    void nullTablesNullTableNamesAndNullRowsAreTolerated() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("{{document.number}} [{{items.name}}] [{{other.x}}]");
        byte[] template = WordDocxFixtures.write(doc);

        List<TableData> tables = new ArrayList<>();
        tables.add(null);
        tables.add(new TableData(null, List.of(Map.of("name", "x"))));
        tables.add(new TableData("items", null));

        assertThatCode(() -> renderer.renderBytes(template, context((List<TableData>) null))).doesNotThrowAnyException();
        try (XWPFDocument out = open(renderer.renderBytes(template, context(tables)))) {
            assertThat(out.getParagraphs().get(0).getText()).isEqualTo("DOC-1 [] []");
        }
    }

    @Test
    void aMissingTemplateAndEmptyOrNullArgumentsAreRejectedClearly() {
        when(storage.downloadFile(anyString())).thenReturn(null);

        assertThatThrownBy(() -> renderer.render("templates/word/x/t.docx", context("n0")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not found");
        assertThatThrownBy(() -> renderer.renderBytes(new byte[0], context("n0")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("empty");
        assertThatThrownBy(() -> renderer.renderBytes(null, context("n0"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> renderer.renderBytes(new byte[] { 1 }, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("context");
    }

    // ------------------------------------------------------------ the existing places still work exactly once

    @Test
    void bodyAndTopLevelTableTokensAreStillFilledOnce() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFParagraph body = doc.createParagraph();
        body.createRun().setText("{{items.name}}");
        doc.createTable(1, 1).getRow(0).getCell(0).setText("{{items.name}}");

        try (XWPFDocument out = open(renderer.renderBytes(WordDocxFixtures.write(doc), context("{{document.number}}")))) {
            assertThat(out.getParagraphs().get(0).getText()).isEqualTo("{{document.number}}");
            assertThat(out.getTables().get(0).getRow(0).getCell(0).getText()).isEqualTo("{{document.number}}");
        }
    }
}
