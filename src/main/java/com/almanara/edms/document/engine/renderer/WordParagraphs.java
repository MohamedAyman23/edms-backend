package com.almanara.edms.document.engine.renderer;

import java.util.List;
import java.util.function.Consumer;

import org.apache.poi.xwpf.usermodel.IBody;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.xmlbeans.XmlObject;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;

/**
 * Visits every paragraph of a Word document, once each, wherever it lives: the body, tables (including nested ones),
 * headers and footers, text boxes ({@code w:txbxContent}) and block-level content controls ({@code w:sdtContent}).
 * The Word renderer and the signature stamper both walk the document through this, so a token is found in the same
 * places by both. Paragraphs of the POI model are the model's own instances (stable across calls).
 * <p>
 * A paragraph in a text box sits in XML that POI types as "any", so it is edited as a copy that is written back into
 * the document right after the visitor returns; the visitor must finish with the paragraph in that call.
 * <p>
 * Not covered: run-level (inline) content controls, whose runs are not paragraphs, and tables inside a text box or
 * content control.
 */
public final class WordParagraphs {

    private static final String W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final List<String> EMBEDDED_PARAGRAPHS = List.of(".//w:txbxContent/w:p", ".//w:sdtContent/w:p");

    private WordParagraphs() {
    }

    public static void forEach(XWPFDocument doc, Consumer<XWPFParagraph> visitor) {
        visitContainer(doc, visitor);
        visitEmbedded(doc.getDocument().getBody(), doc, visitor);
        for (XWPFHeader header : doc.getHeaderList()) {
            visitContainer(header, visitor);
            visitEmbedded(header._getHdrFtr(), header, visitor);
        }
        for (XWPFFooter footer : doc.getFooterList()) {
            visitContainer(footer, visitor);
            visitEmbedded(footer._getHdrFtr(), footer, visitor);
        }
    }

    /** The paragraphs of a body, header, footer or table cell, and those of every table inside it. */
    private static void visitContainer(IBody container, Consumer<XWPFParagraph> visitor) {
        // copy: a visitor may add or remove paragraphs
        for (XWPFParagraph paragraph : List.copyOf(container.getParagraphs())) {
            visitor.accept(paragraph);
        }
        for (XWPFTable table : container.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    visitContainer(cell, visitor);
                }
            }
        }
    }

    private static void visitEmbedded(XmlObject root, IBody owner, Consumer<XWPFParagraph> visitor) {
        for (String path : EMBEDDED_PARAGRAPHS) {
            for (XmlObject found : root.selectPath("declare namespace w='" + W_NS + "' " + path)) {
                if (found instanceof CTP paragraph) {
                    visitor.accept(new XWPFParagraph(paragraph, owner));
                    continue;
                }
                try {
                    CTP copy = CTP.Factory.parse(found.xmlText());
                    visitor.accept(new XWPFParagraph(copy, owner));
                    found.set(copy);
                } catch (org.apache.xmlbeans.XmlException e) {
                    throw new IllegalStateException("Could not read a text box paragraph.", e);
                }
            }
        }
    }
}
