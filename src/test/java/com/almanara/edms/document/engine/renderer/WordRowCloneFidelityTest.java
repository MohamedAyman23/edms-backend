package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.apache.poi.util.Units;
import org.apache.poi.xwpf.usermodel.Document;
import org.apache.poi.xwpf.usermodel.UnderlinePatterns;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFHyperlinkRun;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.xmlbeans.XmlCursor;
import org.junit.jupiter.api.Test;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBookmark;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTcPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBorder;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STMerge;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STTblWidth;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STVerticalJc;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.file.service.FileStorageService;

/**
 * E9.1: a repeating Word row is cloned from its own XML, so everything the template designer put in it survives for
 * every record: nested tables (filled for the record's own data), cell/row/paragraph/run formatting, merges, pictures,
 * hyperlinks and relationships.
 */
class WordRowCloneFidelityTest {

    private final WordFileTemplateRenderer renderer = new WordFileTemplateRenderer(mock(FileStorageService.class));

    // ------------------------------------------------------------ fixtures

    private static byte[] png() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    /**
     * Header row + a 2-row repeating block using what Word templates really contain: a vertically merged cell, a hyperlink,
     * a styled cell (width, shading, border, vertical alignment, spacing) holding a formatted run, a picture and a
     * bookmark, a nested table bound to the same table, a horizontally merged cell and row properties.
     */
    private byte[] blockTemplate() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(3, 3);
        table.getRow(0).getCell(0).setText("Header");

        XWPFTableRow first = table.getRow(1);
        first.getCtRow().addNewTrPr().addNewCantSplit();
        XWPFTableCell c0 = first.getCell(0);
        c0.getCTTc().addNewTcPr().addNewVMerge().setVal(STMerge.RESTART);
        c0.getParagraphs().get(0).createRun().setText("{{items.name}}");
        XWPFHyperlinkRun link = c0.addParagraph().createHyperlinkRun("https://example.com/doc");
        link.setText("details");

        XWPFTableCell c1 = first.getCell(1);
        CTTcPr pr = c1.getCTTc().addNewTcPr();
        pr.addNewTcW().setW(BigInteger.valueOf(3000));
        pr.getTcW().setType(STTblWidth.DXA);
        pr.addNewShd().setFill("FFFF00");
        pr.addNewTcBorders().addNewTop().setVal(STBorder.DOUBLE);
        pr.addNewVAlign().setVal(STVerticalJc.CENTER);
        XWPFParagraph styledParagraph = c1.getParagraphs().get(0);
        styledParagraph.getCTP().addNewPPr().addNewSpacing().setBefore(BigInteger.valueOf(240));
        XWPFRun styled = styledParagraph.createRun();
        styled.setText("{{items.qty}}");
        styled.setBold(true);
        styled.setUnderline(UnderlinePatterns.DOUBLE);
        styled.setColor("FF0000");
        styled.setFontFamily("Courier New");
        styledParagraph.createRun().addPicture(new ByteArrayInputStream(png()), Document.PICTURE_TYPE_PNG, "p.png",
                Units.toEMU(20), Units.toEMU(20));
        CTBookmark bookmark = styledParagraph.getCTP().addNewBookmarkStart();
        bookmark.setId(BigInteger.valueOf(7));
        bookmark.setName("mark1");
        styledParagraph.getCTP().addNewBookmarkEnd().setId(BigInteger.valueOf(7));

        XWPFTableCell c2 = first.getCell(2);
        addNestedTable(c2, "Qty {{items.qty}}");

        XWPFTableRow second = table.getRow(2);
        second.getCell(0).getCTTc().addNewTcPr().addNewVMerge().setVal(STMerge.CONTINUE);
        second.getCell(1).getCTTc().addNewTcPr().addNewGridSpan().setVal(BigInteger.valueOf(2));
        second.getCell(1).getParagraphs().get(0).createRun().setText("{{items.name}} note");
        second.getCtRow().removeTc(2);
        return WordDocxFixtures.write(doc);
    }

    private static XWPFTable addNestedTable(XWPFTableCell cell, String text) {
        XmlCursor cursor = cell.getParagraphs().get(0).getCTP().newCursor();
        XWPFTable nested = cell.insertNewTbl(cursor);
        cursor.dispose();
        nested.getCTTbl().addNewTr().addNewTc().addNewP().addNewR().addNewT().setStringValue(text);
        return nested;
    }

    private DocumentContext context(Object... namesAndQtys) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < namesAndQtys.length; i += 2) {
            rows.add(Map.of("name", namesAndQtys[i], "qty", namesAndQtys[i + 1]));
        }
        return new DocumentContext("DOC-1", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(), Map.of(),
                List.of(new TableData("items", rows), new TableData("others", List.of(Map.of("code", "X1")))), Map.of());
    }

    private XWPFDocument open(byte[] docx) throws Exception {
        return new XWPFDocument(new ByteArrayInputStream(docx));
    }

    private String cellText(XWPFTableCell cell) {
        return cell.getParagraphs().stream().map(XWPFParagraph::getText).reduce("", String::concat);
    }

    private String nestedText(XWPFTableCell cell) {
        return cell.getTables().isEmpty() ? null : cell.getTables().get(0).getRow(0).getCell(0).getText();
    }

    private List<String> all(String xml, String regex) {
        List<String> found = new ArrayList<>();
        Matcher m = Pattern.compile(regex).matcher(xml);
        while (m.find()) {
            found.add(m.group(1));
        }
        return found;
    }

    // ------------------------------------------------------------ nested tables

    @Test
    void theNestedTableIsRetainedInEveryRecordAndFilledWithThatRecordsData() throws Exception {
        byte[] rendered = renderer.renderBytes(blockTemplate(), context("n0", "q0", "n1", "q1", "n2", "q2"));

        try (XWPFDocument doc = open(rendered)) {
            XWPFTable table = doc.getTables().get(0);
            assertThat(table.getRows()).hasSize(1 + 2 * 3);
            for (int k = 0; k < 3; k++) {
                XWPFTableRow row = table.getRow(1 + 2 * k);
                assertThat(row.getCell(0).getParagraphs().get(0).getText()).isEqualTo("n" + k);
                assertThat(row.getCell(1).getParagraphs().get(0).getText()).isEqualTo("q" + k);
                assertThat(nestedText(row.getCell(2))).isEqualTo("Qty q" + k);
                assertThat(cellText(table.getRow(2 + 2 * k).getCell(1))).isEqualTo("n" + k + " note");
            }
        }
    }

    @Test
    void aRowWhoseOnlyTokenIsInsideANestedTableIsStillARepeatingRow() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(2, 1);
        table.getRow(0).getCell(0).setText("Header");
        addNestedTable(table.getRow(1).getCell(0), "{{items.name}}");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context("n0", "q0", "n1", "q1", "n2", "q2"));

        try (XWPFDocument out = open(rendered)) {
            XWPFTable t = out.getTables().get(0);
            assertThat(t.getRows()).hasSize(4);
            assertThat(List.of(nestedText(t.getRow(1).getCell(0)), nestedText(t.getRow(2).getCell(0)),
                    nestedText(t.getRow(3).getCell(0)))).containsExactly("n0", "n1", "n2");
        }
    }

    @Test
    void aRowMixingATokenOfOneTableWithANestedTokenOfAnotherIsNotARepeatingRow() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(1, 2);
        table.getRow(0).getCell(0).setText("{{items.name}}");
        addNestedTable(table.getRow(0).getCell(1), "{{others.code}}");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context("n0", "q0", "n1", "q1"));

        try (XWPFDocument out = open(rendered)) {
            XWPFTable t = out.getTables().get(0);
            assertThat(t.getRows()).hasSize(1); // not expanded, as for a row that mixes two tables directly
        }
    }

    @Test
    void nestedValuesContainingTokensAreNotExpandedASecondTime() throws Exception {
        byte[] rendered = renderer.renderBytes(blockTemplate(),
                context("{{document.number}}", "{{items.name}}", "n1", "{{document.number}}"));

        try (XWPFDocument doc = open(rendered)) {
            XWPFTable table = doc.getTables().get(0);
            assertThat(nestedText(table.getRow(1).getCell(2))).isEqualTo("Qty {{items.name}}");
            assertThat(nestedText(table.getRow(3).getCell(2))).isEqualTo("Qty {{document.number}}");
            assertThat(table.getRow(1).getCell(0).getParagraphs().get(0).getText()).isEqualTo("{{document.number}}");
        }
    }

    // ------------------------------------------------------------ formatting parity

    @Test
    void everyCloneKeepsTheCellRowParagraphAndRunFormattingOfTheTemplate() throws Exception {
        byte[] rendered = renderer.renderBytes(blockTemplate(), context("n0", "q0", "n1", "q1", "n2", "q2"));

        try (XWPFDocument doc = open(rendered)) {
            XWPFTable t = doc.getTables().get(0);
            String tcPr = t.getRow(1).getCell(1).getCTTc().getTcPr().xmlText();
            assertThat(tcPr).contains("FFFF00").contains("double").contains("3000");
            for (int row : new int[] { 3, 5 }) {
                XWPFTableRow clone = t.getRow(row);
                assertThat(clone.getCell(1).getCTTc().getTcPr().xmlText()).isEqualTo(tcPr);
                assertThat(clone.getCtRow().getTrPr().sizeOfCantSplitArray()).isEqualTo(1);
                assertThat(clone.getCell(1).getParagraphs().get(0).getCTP().getPPr().xmlText())
                        .isEqualTo(t.getRow(1).getCell(1).getParagraphs().get(0).getCTP().getPPr().xmlText());
                XWPFRun run = clone.getCell(1).getParagraphs().get(0).getRuns().get(0);
                assertThat(run.isBold()).isTrue();
                assertThat(run.getUnderline()).isEqualTo(UnderlinePatterns.DOUBLE);
                assertThat(run.getColor()).isEqualTo("FF0000");
                assertThat(run.getFontFamily()).isEqualTo("Courier New");
            }
        }
    }

    @Test
    void verticalAndHorizontalMergesAreRepeatedPerRecord() throws Exception {
        byte[] rendered = renderer.renderBytes(blockTemplate(), context("n0", "q0", "n1", "q1", "n2", "q2"));

        try (XWPFDocument doc = open(rendered)) {
            XWPFTable t = doc.getTables().get(0);
            for (int k = 0; k < 3; k++) {
                assertThat(t.getRow(1 + 2 * k).getCell(0).getCTTc().getTcPr().getVMerge().getVal())
                        .isEqualTo(STMerge.RESTART);
                assertThat(t.getRow(2 + 2 * k).getCell(0).getCTTc().getTcPr().getVMerge().getVal())
                        .isEqualTo(STMerge.CONTINUE);
                XWPFTableRow second = t.getRow(2 + 2 * k);
                assertThat(second.getTableCells()).hasSize(2);
                assertThat(second.getCell(1).getCTTc().getTcPr().getGridSpan().getVal()).isEqualTo(BigInteger.TWO);
            }
        }
    }

    // ------------------------------------------------------------ pictures, hyperlinks, relationships

    @Test
    void picturesAndHyperlinksSurviveInEveryRecordWithoutNewRelationships() throws Exception {
        byte[] template = blockTemplate();
        byte[] rendered = renderer.renderBytes(template, context("n0", "q0", "n1", "q1", "n2", "q2"));

        String xml = WordDocxFixtures.part(rendered, "word/document.xml");
        assertThat(all(xml, "(<w:drawing>)")).hasSize(3);
        assertThat(all(xml, "<w:hyperlink r:id=\"(\\w+)\"")).hasSize(3);

        String templateRels = WordDocxFixtures.part(template, "word/_rels/document.xml.rels");
        String renderedRels = WordDocxFixtures.part(rendered, "word/_rels/document.xml.rels");
        assertThat(all(renderedRels, "Id=\"(\\w+)\"")).containsExactlyInAnyOrderElementsOf(all(templateRels, "Id=\"(\\w+)\""));
        for (String id : all(xml, "<w:hyperlink r:id=\"(\\w+)\"")) {
            assertThat(renderedRels).contains("Id=\"" + id + "\"");
        }
        for (String id : all(xml, "r:embed=\"(\\w+)\"")) {
            assertThat(renderedRels).contains("Id=\"" + id + "\"");
        }
        try (XWPFDocument doc = open(rendered)) {
            assertThat(doc.getAllPictures()).isNotEmpty();
        }
    }

    // ------------------------------------------------------------ independence, record counts

    @Test
    void clonesAreIndependentAndEachRecordCarriesOnlyItsOwnValues() throws Exception {
        byte[] rendered = renderer.renderBytes(blockTemplate(), context("alpha", "1", "beta", "2", "gamma", "3"));

        try (XWPFDocument doc = open(rendered)) {
            XWPFTable t = doc.getTables().get(0);
            List<String> names = List.of("alpha", "beta", "gamma");
            for (int k = 0; k < 3; k++) {
                String record = cellText(t.getRow(1 + 2 * k).getCell(0)) + cellText(t.getRow(1 + 2 * k).getCell(1))
                        + nestedText(t.getRow(1 + 2 * k).getCell(2)) + cellText(t.getRow(2 + 2 * k).getCell(1));
                for (int other = 0; other < 3; other++) {
                    if (other != k) {
                        assertThat(record).doesNotContain(names.get(other));
                    }
                }
                assertThat(record).contains(names.get(k)).doesNotContain("{{");
            }
        }
    }

    @Test
    void zeroRecordsBlankTheBlockIncludingItsNestedTable() throws Exception {
        byte[] rendered = renderer.renderBytes(blockTemplate(), context());

        try (XWPFDocument doc = open(rendered)) {
            XWPFTable t = doc.getTables().get(0);
            assertThat(t.getRows()).hasSize(3); // header + the one block kept, blank
            assertThat(cellText(t.getRow(1).getCell(1))).isEmpty();
            assertThat(nestedText(t.getRow(1).getCell(2))).isEqualTo("Qty ");
            assertThat(cellText(t.getRow(2).getCell(1))).isEqualTo(" note");
        }
    }

    @Test
    void oneRecordDoesNotCloneAnythingAndFillsTheNestedTable() throws Exception {
        byte[] rendered = renderer.renderBytes(blockTemplate(), context("only", "1"));

        try (XWPFDocument doc = open(rendered)) {
            XWPFTable t = doc.getTables().get(0);
            assertThat(t.getRows()).hasSize(3);
            assertThat(nestedText(t.getRow(1).getCell(2))).isEqualTo("Qty 1");
        }
        assertThat(all(WordDocxFixtures.part(rendered, "word/document.xml"), "(<w:drawing>)")).hasSize(1);
    }

    // ------------------------------------------------------------ two blocks with shifting

    @Test
    void aSecondBlockBelowAnExpandedBlockWithNestedTablesIsShiftedAndFilled() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable table = doc.createTable(4, 2);
        table.getRow(0).getCell(0).setText("Header");
        table.getRow(1).getCell(0).setText("{{items.name}}");
        addNestedTable(table.getRow(1).getCell(1), "Qty {{items.qty}}");
        table.getRow(2).getCell(0).setText("Between {{document.number}}");
        table.getRow(3).getCell(0).setText("{{others.code}}");

        byte[] rendered = renderer.renderBytes(WordDocxFixtures.write(doc), context("n0", "q0", "n1", "q1", "n2", "q2"));

        try (XWPFDocument out = open(rendered)) {
            XWPFTable t = out.getTables().get(0);
            assertThat(t.getRows()).hasSize(1 + 3 + 1 + 1);
            assertThat(nestedText(t.getRow(1).getCell(1))).isEqualTo("Qty q0");
            assertThat(nestedText(t.getRow(2).getCell(1))).isEqualTo("Qty q1");
            assertThat(nestedText(t.getRow(3).getCell(1))).isEqualTo("Qty q2");
            assertThat(t.getRow(4).getCell(0).getText()).isEqualTo("Between DOC-1");
            assertThat(t.getRow(5).getCell(0).getText()).isEqualTo("X1");
        }
    }

    // ------------------------------------------------------------ reopen validity and unique ids

    @Test
    void theRenderedDocumentReopensAndClonedIdsAreUnique() throws Exception {
        byte[] rendered = renderer.renderBytes(blockTemplate(), context("n0", "q0", "n1", "q1", "n2", "q2"));

        try (XWPFDocument doc = open(rendered)) {
            assertThat(doc.getTables().get(0).getRows()).hasSize(7);
        }
        String xml = WordDocxFixtures.part(rendered, "word/document.xml");
        List<String> drawingIds = all(xml, "<wp:docPr id=\"(\\d+)\"");
        List<String> bookmarkIds = all(xml, "<w:bookmarkStart w:id=\"(\\d+)\"");
        List<String> bookmarkEnds = all(xml, "<w:bookmarkEnd w:id=\"(\\d+)\"");
        List<String> bookmarkNames = all(xml, "<w:bookmarkStart w:id=\"\\d+\" w:name=\"([^\"]+)\"");
        assertThat(drawingIds).hasSize(3).doesNotHaveDuplicates();
        assertThat(bookmarkIds).hasSize(3).doesNotHaveDuplicates();
        assertThat(bookmarkNames).hasSize(3).doesNotHaveDuplicates().contains("mark1");
        assertThat(new HashSet<>(bookmarkEnds)).isEqualTo(new HashSet<>(bookmarkIds)); // every end matches its start
        Set<String> names = new HashSet<>(bookmarkNames);
        assertThat(names).hasSize(3);
    }
}
