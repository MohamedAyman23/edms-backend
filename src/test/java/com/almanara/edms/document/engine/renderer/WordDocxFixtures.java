package com.almanara.edms.document.engine.renderer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.xmlbeans.XmlCursor;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtBlock;

/** Small docx building blocks for the Word renderer and stamper tests: the places a token can live. */
public final class WordDocxFixtures {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String V = "urn:schemas-microsoft-com:vml";

    private WordDocxFixtures() {
    }

    public static byte[] write(XWPFDocument doc) throws Exception {
        try (doc; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.write(out);
            return out.toByteArray();
        }
    }

    /** The raw XML of one part of the package, e.g. {@code word/document.xml}. */
    public static String part(byte[] docx, String name) throws Exception {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                if (e.getName().equals(name)) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IllegalArgumentException("No part " + name);
    }

    /** A paragraph with a text box (VML shape) whose content paragraph holds {@code text}. */
    public static void addTextBox(XWPFParagraph paragraph, String text) throws Exception {
        CTR run = CTR.Factory.parse("<w:r xmlns:w=\"" + W + "\" xmlns:v=\"" + V + "\"><w:pict>"
                + "<v:shape id=\"s1\" type=\"#_x0000_t202\"><v:textbox><w:txbxContent><w:p><w:r><w:t>" + text
                + "</w:t></w:r></w:p></w:txbxContent></v:textbox></v:shape></w:pict></w:r>");
        paragraph.getCTP().addNewR().set(run);
    }

    /** A block-level content control (w:sdt) in the body whose content paragraph holds {@code text}. */
    public static void addContentControl(XWPFDocument doc, String text) {
        CTSdtBlock sdt = doc.getDocument().getBody().addNewSdt();
        CTP paragraph = sdt.addNewSdtContent().addNewP();
        paragraph.addNewR().addNewT().setStringValue(text);
    }

    /** A table nested in the first cell of {@code outer}, with one cell holding {@code text}. */
    public static XWPFTable addNestedTable(XWPFTable outer, String text) {
        XWPFTableCell cell = outer.getRow(0).getCell(0);
        XmlCursor cursor = cell.getParagraphs().get(0).getCTP().newCursor();
        XWPFTable nested = cell.insertNewTbl(cursor);
        cursor.dispose();
        // insertNewTbl gives an empty table: add its single row and cell through the XML
        nested.getCTTbl().addNewTr().addNewTc().addNewP().addNewR().addNewT().setStringValue(text);
        return nested;
    }
}
