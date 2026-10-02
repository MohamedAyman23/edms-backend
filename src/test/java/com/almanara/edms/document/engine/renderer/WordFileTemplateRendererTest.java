package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.file.service.FileStorageService;

class WordFileTemplateRendererTest {

    private final WordFileTemplateRenderer renderer = new WordFileTemplateRenderer(mock(FileStorageService.class));

    // D05: each record of a 2-row block must fill both of its rows
    @Test
    void multiRowBlockKeepsRecordsTogether() throws Exception {
        byte[] template = template(
                "Header",
                "{{items.name}}",
                "{{items.qty}}",
                "Footer {{document.number}}");

        List<String> rows = firstColumn(renderer.renderBytes(template, context(items(3))));

        assertThat(rows).containsExactly(
                "Header", "n0", "q0", "n1", "q1", "n2", "q2", "Footer DOC-1");
    }

    // D05: a later block must still be found after an earlier block expands
    @Test
    void secondBlockIsFilledAfterFirstBlockExpands() throws Exception {
        byte[] template = template("{{items.name}}", "Between", "{{others.code}}");

        Map<String, Object> other = Map.of("code", "X1");
        DocumentContext context = context(items(2), new TableData("others", List.of(other)));

        assertThat(firstColumn(renderer.renderBytes(template, context)))
                .containsExactly("n0", "n1", "Between", "X1");
    }

    // D05: a 2-row block with 3 records pushes the next block down by 4 rows
    @Test
    void blockAfterMultiRowBlockIsShiftedByAddedRows() throws Exception {
        byte[] template = template("{{items.name}}", "{{items.qty}}", "{{others.code}}");

        DocumentContext context = context(items(3), new TableData("others", List.of(Map.of("code", "X1"))));

        List<String> rows = firstColumn(renderer.renderBytes(template, context));
        assertThat(rows).containsExactly("n0", "q0", "n1", "q1", "n2", "q2", "X1");
        assertThat(rows.indexOf("X1")).isEqualTo(2 + 4);
    }

    // D05: an empty block adds no rows, so the next block keeps its template position
    @Test
    void blockAfterEmptyBlockKeepsItsPosition() throws Exception {
        byte[] template = template("{{items.name}}", "Between", "{{others.code}}");

        DocumentContext context = context(items(0), new TableData("others", List.of(Map.of("code", "X1"))));

        assertThat(firstColumn(renderer.renderBytes(template, context)))
                .containsExactly("", "Between", "X1");
    }

    // D04: runs without an explicit font size (inherited) used to NPE when cloned
    @Test
    void clonesRowWhoseRunHasInheritedFontSize() throws Exception {
        byte[] template = template("{{items.name}}"); // runs created without setFontSize

        assertThat(firstColumn(renderer.renderBytes(template, context(items(2)))))
                .containsExactly("n0", "n1");
    }

    private static TableData items(int count) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(Map.of("name", "n" + i, "qty", "q" + i));
        }
        return new TableData("items", rows);
    }

    private static DocumentContext context(TableData... tables) {
        return new DocumentContext("DOC-1", "TYPE", "Type", "PROCESSING", "V1.0", null, Map.of(),
                List.of(tables), Map.of());
    }

    private static byte[] template(String... rowTexts) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFTable table = doc.createTable(rowTexts.length, 1);
            for (int r = 0; r < rowTexts.length; r++) {
                var paragraph = table.getRow(r).getCell(0).getParagraphs().get(0);
                paragraph.createRun().setText(rowTexts[r]);
            }
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static List<String> firstColumn(byte[] docx) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx))) {
            List<String> texts = new ArrayList<>();
            for (XWPFTableRow row : doc.getTables().get(0).getRows()) {
                texts.add(row.getCell(0).getText());
            }
            return texts;
        }
    }
}
