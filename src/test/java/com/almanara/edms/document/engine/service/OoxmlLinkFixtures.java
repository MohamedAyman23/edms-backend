package com.almanara.edms.document.engine.service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Hand-built minimal docx/xlsx packages whose relationships point at external resources. */
final class OoxmlLinkFixtures {

    static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    static final String MS_R = "http://schemas.microsoft.com/office/2006/relationships";
    private static final String PKG_REL = "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final String XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>";

    private OoxmlLinkFixtures() {
    }

    // ------------------------------------------------------------ plumbing

    static String rels(String... relationships) {
        return XML + "<Relationships xmlns=\"" + PKG_REL + "\">" + String.join("", relationships) + "</Relationships>";
    }

    static String rel(String id, String type, String target, boolean external) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + type + "\" Target=\"" + target + "\""
                + (external ? " TargetMode=\"External\"" : "") + "/>";
    }

    static byte[] zip(Map<String, byte[]> entries) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (var e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    static Map<String, byte[]> entries(byte[] zip) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                entries.put(e.getName(), in.readAllBytes());
            }
        }
        return entries;
    }

    static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static String text(Map<String, byte[]> entries, String name) {
        return new String(entries.get(name), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------ DOCX

    private static final String DOCX_TYPES = XML
            + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
            + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"png\" ContentType=\"image/png\"/>"
            + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
            + "<Override PartName=\"/word/settings.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml\"/></Types>";

    private static final String WORD_NS = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"" + R
            + "\" xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\""
            + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
            + " xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"";

    private static String inlinePicture(String blipAttributes) {
        return "<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"1905000\" cy=\"1905000\"/>"
                + "<wp:docPr id=\"1\" name=\"p\"/><a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">"
                + "<pic:pic><pic:nvPicPr><pic:cNvPr id=\"1\" name=\"p\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip " + blipAttributes
                + "/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"1905000\" cy=\"1905000\"/></a:xfrm>"
                + "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>";
    }

    /** The case verified in the LibreOffice container: a paragraph with a picture linked to {@code imageUrl}. */
    static byte[] docxLinkedImage(String imageUrl) throws Exception {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", bytes(DOCX_TYPES));
        parts.put("_rels/.rels", bytes(rels(rel("rId1", R + "/officeDocument", "word/document.xml", false))));
        parts.put("word/document.xml", bytes(XML + "<w:document " + WORD_NS + "><w:body><w:p><w:r><w:t>Hello</w:t></w:r></w:p>"
                + inlinePicture("r:link=\"rIdExt\"") + "</w:body></w:document>"));
        parts.put("word/_rels/document.xml.rels", bytes(rels(rel("rIdExt", R + "/image", imageUrl, true))));
        return zip(parts);
    }

    /**
     * Every kind of external relationship the stripper must handle, next to ones it must keep: a linked picture
     * (that also has an embedded fallback), an external hyperlink, an internal image, a sub-document, an altChunk,
     * and an attached template in settings.xml.
     */
    static byte[] richDocx() throws Exception {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", bytes(DOCX_TYPES));
        parts.put("_rels/.rels", bytes(rels(rel("rId1", R + "/officeDocument", "word/document.xml", false))));
        parts.put("word/document.xml", bytes(XML + "<w:document " + WORD_NS + "><w:body>"
                + "<w:p><w:r><w:t>Hello</w:t></w:r></w:p>"
                + inlinePicture("r:embed=\"rIdImg\" r:link=\"rIdExt\"")
                + "<w:p><w:hyperlink r:id=\"rIdLink\"><w:r><w:t>site</w:t></w:r></w:hyperlink></w:p>"
                + "<w:p><w:subDoc r:id=\"rIdSub\"/></w:p><w:altChunk r:id=\"rIdAlt\"/>"
                + "</w:body></w:document>"));
        parts.put("word/_rels/document.xml.rels", bytes(rels(
                rel("rIdExt", R + "/image", "http://internal.example:8080/linked.png", true),
                rel("rIdImg", R + "/image", "media/image1.png", false),
                rel("rIdLink", R + "/hyperlink", "https://example.com/page", true),
                rel("rIdSub", R + "/subDocument", "file:///srv/other.docx", true),
                rel("rIdAlt", R + "/aFChunk", "http://internal.example:8080/chunk.html", true),
                rel("rIdSet", R + "/settings", "settings.xml", false))));
        parts.put("word/settings.xml", bytes(XML + "<w:settings " + WORD_NS + "><w:attachedTemplate r:id=\"rIdTpl\"/></w:settings>"));
        parts.put("word/_rels/settings.xml.rels", bytes(rels(rel("rIdTpl", R + "/attachedTemplate", "file:///srv/tpl.dotm", true))));
        parts.put("word/media/image1.png", new byte[] { (byte) 0x89, 'P', 'N', 'G', 1, 2, 3 });
        return zip(parts);
    }

    // ------------------------------------------------------------ XLSX

    private static final String XLSX_TYPES = XML
            + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
            + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"png\" ContentType=\"image/png\"/>"
            + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
            + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
            + "<Override PartName=\"/xl/drawings/drawing1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.drawing+xml\"/>"
            + "<Override PartName=\"/xl/externalLinks/externalLink1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.externalLink+xml\"/></Types>";

    private static String drawing(String blipAttributes) {
        return XML + "<xdr:wsDr xmlns:xdr=\"http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing\""
                + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"" + R + "\"><xdr:twoCellAnchor>"
                + "<xdr:from><xdr:col>1</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>2</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from>"
                + "<xdr:to><xdr:col>6</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>12</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to>"
                + "<xdr:pic><xdr:nvPicPr><xdr:cNvPr id=\"2\" name=\"p\"/><xdr:cNvPicPr/></xdr:nvPicPr><xdr:blipFill><a:blip " + blipAttributes
                + "/><a:stretch><a:fillRect/></a:stretch></xdr:blipFill><xdr:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"1905000\" cy=\"1905000\"/></a:xfrm>"
                + "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></xdr:spPr></xdr:pic><xdr:clientData/></xdr:twoCellAnchor></xdr:wsDr>";
    }

    private static String sheet(String extraElements) {
        return XML + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"" + R
                + "\"><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>Hello</t></is></c></row></sheetData>" + extraElements
                + "</worksheet>";
    }

    /** The case verified in the LibreOffice container: a sheet drawing with a picture linked to {@code imageUrl}. */
    static byte[] xlsxLinkedImage(String imageUrl) throws Exception {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", bytes(XLSX_TYPES));
        parts.put("_rels/.rels", bytes(rels(rel("rId1", R + "/officeDocument", "xl/workbook.xml", false))));
        parts.put("xl/workbook.xml", bytes(XML + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"" + R
                + "\"><sheets><sheet name=\"Sheet1\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>"));
        parts.put("xl/_rels/workbook.xml.rels", bytes(rels(rel("rId1", R + "/worksheet", "worksheets/sheet1.xml", false))));
        parts.put("xl/worksheets/sheet1.xml", bytes(sheet("<drawing r:id=\"rIdD\"/>")));
        parts.put("xl/worksheets/_rels/sheet1.xml.rels", bytes(rels(rel("rIdD", R + "/drawing", "../drawings/drawing1.xml", false))));
        parts.put("xl/drawings/drawing1.xml", bytes(drawing("r:link=\"rIdE\"")));
        parts.put("xl/drawings/_rels/drawing1.xml.rels", bytes(rels(rel("rIdE", R + "/image", imageUrl, true))));
        return zip(parts);
    }

    /** A formula cell reading {@code [1]Sheet1!$A$1}: the cached value is CACHED, the linked workbook is at {@code target}. */
    static byte[] xlsxExternalWorkbookFormula(String target) throws Exception {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", bytes(XLSX_TYPES));
        parts.put("_rels/.rels", bytes(rels(rel("rId1", R + "/officeDocument", "xl/workbook.xml", false))));
        parts.put("xl/workbook.xml", bytes(XML + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"" + R
                + "\"><sheets><sheet name=\"Sheet1\" sheetId=\"1\" r:id=\"rId1\"/></sheets>"
                + "<externalReferences><externalReference r:id=\"rIdXl\"/></externalReferences></workbook>"));
        parts.put("xl/_rels/workbook.xml.rels", bytes(rels(
                rel("rId1", R + "/worksheet", "worksheets/sheet1.xml", false),
                rel("rIdXl", R + "/externalLink", "externalLinks/externalLink1.xml", false))));
        parts.put("xl/worksheets/sheet1.xml", bytes(XML + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                + "<sheetData><row r=\"1\"><c r=\"A1\" t=\"str\"><f>[1]Sheet1!$A$1</f><v>CACHED</v></c></row></sheetData></worksheet>"));
        parts.put("xl/externalLinks/externalLink1.xml", bytes(XML + "<externalLink xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\""
                + " xmlns:r=\"" + R + "\"><externalBook r:id=\"rId1\"><sheetNames><sheetName val=\"Sheet1\"/></sheetNames><sheetDataSet>"
                + "<sheetData sheetId=\"0\"><row r=\"1\"><cell r=\"A1\" t=\"str\"><v>CACHED</v></cell></row></sheetData></sheetDataSet></externalBook></externalLink>"));
        parts.put("xl/externalLinks/_rels/externalLink1.xml.rels", bytes(rels(rel("rId1", R + "/externalLinkPath", target, true))));
        return zip(parts);
    }

    /**
     * A linked drawing picture (with an embedded fallback), an external sheet hyperlink, an internal drawing
     * relationship, and an external workbook link.
     */
    static byte[] richXlsx() throws Exception {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", bytes(XLSX_TYPES));
        parts.put("_rels/.rels", bytes(rels(rel("rId1", R + "/officeDocument", "xl/workbook.xml", false))));
        parts.put("xl/workbook.xml", bytes(XML + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"" + R
                + "\"><sheets><sheet name=\"Sheet1\" sheetId=\"1\" r:id=\"rId1\"/></sheets>"
                + "<externalReferences><externalReference r:id=\"rIdXl\"/></externalReferences></workbook>"));
        parts.put("xl/_rels/workbook.xml.rels", bytes(rels(
                rel("rId1", R + "/worksheet", "worksheets/sheet1.xml", false),
                rel("rIdXl", R + "/externalLink", "externalLinks/externalLink1.xml", false))));
        parts.put("xl/worksheets/sheet1.xml", bytes(sheet("<hyperlinks><hyperlink ref=\"A1\" r:id=\"rIdH\"/></hyperlinks><drawing r:id=\"rIdD\"/>")));
        parts.put("xl/worksheets/_rels/sheet1.xml.rels", bytes(rels(
                rel("rIdH", R + "/hyperlink", "https://example.com/page", true),
                rel("rIdD", R + "/drawing", "../drawings/drawing1.xml", false))));
        parts.put("xl/drawings/drawing1.xml", bytes(drawing("r:embed=\"rIdI\" r:link=\"rIdE\"")));
        parts.put("xl/drawings/_rels/drawing1.xml.rels", bytes(rels(
                rel("rIdE", R + "/image", "http://internal.example:8080/linked.png", true),
                rel("rIdI", R + "/image", "../media/image1.png", false))));
        parts.put("xl/media/image1.png", new byte[] { (byte) 0x89, 'P', 'N', 'G', 1, 2, 3 });
        parts.put("xl/externalLinks/externalLink1.xml", bytes(XML + "<externalLink xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\""
                + " xmlns:r=\"" + R + "\"><externalBook r:id=\"rId1\"><sheetNames><sheetName val=\"Sheet1\"/></sheetNames></externalBook></externalLink>"));
        parts.put("xl/externalLinks/_rels/externalLink1.xml.rels",
                bytes(rels(rel("rId1", R + "/externalLinkPath", "file:///srv/other.xlsx", true))));
        return zip(parts);
    }
}
