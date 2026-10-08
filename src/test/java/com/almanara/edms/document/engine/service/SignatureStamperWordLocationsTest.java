package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;

import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.renderer.WordDocxFixtures;
import com.almanara.edms.document.signature.service.SignatureImageTestSupport;

/** E9: a {{signature}} token is stamped wherever the renderer fills tokens: header, footer, nested table, text box. */
class SignatureStamperWordLocationsTest {

    private static final String TOKEN = SignatureStamper.SIGNATURE_TOKEN;

    private final SignatureStamper stamper = new SignatureStamper();

    private byte[] stamp(XWPFDocument doc) throws Exception {
        return stamper.stampWord(WordDocxFixtures.write(doc), SignatureImageTestSupport.png(120, 40));
    }

    @Test
    void aTokenInTheHeaderIsStamped() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("Body");
        doc.createHeader(HeaderFooterType.DEFAULT).createParagraph().createRun().setText("Signed: " + TOKEN);

        byte[] stamped = stamp(doc);

        try (XWPFDocument out = new XWPFDocument(new ByteArrayInputStream(stamped))) {
            assertThat(out.getHeaderList().get(0).getAllPictures()).hasSize(1);
            assertThat(out.getHeaderList().get(0).getParagraphs().get(0).getText()).doesNotContain(TOKEN);
        }
        assertThat(WordDocxFixtures.part(stamped, "word/header1.xml")).contains("drawing");
    }

    @Test
    void aTokenInTheFooterIsStamped() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("Body");
        doc.createFooter(HeaderFooterType.DEFAULT).createParagraph().createRun().setText(TOKEN);

        byte[] stamped = stamp(doc);

        assertThat(WordDocxFixtures.part(stamped, "word/footer1.xml")).contains("drawing").doesNotContain(TOKEN);
    }

    @Test
    void aTokenInANestedTableIsStamped() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        XWPFTable outer = doc.createTable(1, 1);
        WordDocxFixtures.addNestedTable(outer, TOKEN);

        byte[] stamped = stamp(doc);

        try (XWPFDocument out = new XWPFDocument(new ByteArrayInputStream(stamped))) {
            assertThat(out.getAllPictures()).hasSize(1);
            assertThat(out.getTables().get(0).getRow(0).getCell(0).getTables().get(0).getRow(0).getCell(0).getText())
                    .doesNotContain(TOKEN);
        }
    }

    @Test
    void aTokenInATextBoxIsStamped() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        WordDocxFixtures.addTextBox(doc.createParagraph(), TOKEN);

        byte[] stamped = stamp(doc);

        String xml = WordDocxFixtures.part(stamped, "word/document.xml");
        assertThat(xml).contains("txbxContent").contains("drawing").doesNotContain(TOKEN);
    }

    @Test
    void aTokenInTheBodyAndATopLevelTableIsStillStamped() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText(TOKEN);
        doc.createTable(1, 1).getRow(0).getCell(0).setText(TOKEN);

        byte[] stamped = stamp(doc);

        try (XWPFDocument out = new XWPFDocument(new ByteArrayInputStream(stamped))) {
            assertThat(out.getParagraphs().get(0).getText()).doesNotContain(TOKEN);
            assertThat(out.getTables().get(0).getRow(0).getCell(0).getText()).doesNotContain(TOKEN);
        }
    }

    @Test
    void aDocumentWithoutTheTokenIsReturnedUnchanged() throws Exception {
        XWPFDocument doc = new XWPFDocument();
        doc.createParagraph().createRun().setText("No signature here");
        doc.createHeader(HeaderFooterType.DEFAULT).createParagraph().createRun().setText("Header");
        byte[] source = WordDocxFixtures.write(doc);

        assertThat(stamper.stampWord(source, SignatureImageTestSupport.png(120, 40))).isSameAs(source);
    }
}
