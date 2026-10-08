package com.almanara.edms.document.engine.service;

import static com.almanara.edms.document.engine.service.OoxmlLinkFixtures.R;
import static com.almanara.edms.document.engine.service.OoxmlLinkFixtures.entries;
import static com.almanara.edms.document.engine.service.OoxmlLinkFixtures.rel;
import static com.almanara.edms.document.engine.service.OoxmlLinkFixtures.rels;
import static com.almanara.edms.document.engine.service.OoxmlLinkFixtures.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.NodeList;

/** E8b: external (non-hyperlink) relationships never reach LibreOffice, and nothing else changes. */
class ExternalResourceStripperTest {

    // ------------------------------------------------------------ helpers

    private Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    /** Every relationship of every .rels part: [relsName, id, type, external?]. */
    private List<String[]> relationships(Map<String, byte[]> entries) throws Exception {
        List<String[]> all = new java.util.ArrayList<>();
        for (var e : entries.entrySet()) {
            if (!e.getKey().endsWith(".rels")) {
                continue;
            }
            NodeList list = parse(e.getValue()).getElementsByTagNameNS("*", "Relationship");
            for (int i = 0; i < list.getLength(); i++) {
                Element rel = (Element) list.item(i);
                all.add(new String[] { e.getKey(), rel.getAttribute("Id"), rel.getAttribute("Type"),
                        String.valueOf("External".equalsIgnoreCase(rel.getAttribute("TargetMode"))) });
            }
        }
        return all;
    }

    private void collectReferences(org.w3c.dom.Node node, Set<String> into) {
        if (node instanceof Element element) {
            NamedNodeMap attrs = element.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Attr attr = (Attr) attrs.item(i);
                if (R.equals(attr.getNamespaceURI())) {
                    into.add(attr.getValue());
                }
            }
        }
        for (org.w3c.dom.Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            collectReferences(child, into);
        }
    }

    /** No {@code r:*} attribute in a part names a relationship id that the part's .rels no longer has. */
    private void assertNoDanglingIds(Map<String, byte[]> entries) throws Exception {
        for (var e : entries.entrySet()) {
            String name = e.getKey();
            if (!name.endsWith(".xml") || name.equals("[Content_Types].xml")) {
                continue;
            }
            int slash = name.lastIndexOf('/');
            String relsName = name.substring(0, slash + 1) + "_rels/" + name.substring(slash + 1) + ".rels";
            Set<String> references = new HashSet<>();
            collectReferences(parse(e.getValue()).getDocumentElement(), references);
            Set<String> ids = new HashSet<>();
            if (entries.containsKey(relsName)) {
                NodeList list = parse(entries.get(relsName)).getElementsByTagNameNS("*", "Relationship");
                for (int i = 0; i < list.getLength(); i++) {
                    ids.add(((Element) list.item(i)).getAttribute("Id"));
                }
            }
            assertThat(ids).as("relationship ids available to " + name).containsAll(references);
        }
    }

    private void assertOnlyHyperlinksAreExternal(Map<String, byte[]> entries) throws Exception {
        for (String[] rel : relationships(entries)) {
            if (Boolean.parseBoolean(rel[3])) {
                assertThat(rel[2]).as("external relationship " + rel[0] + "#" + rel[1])
                        .matches(".*/(hyperlink|externalLinkPath)");
            }
        }
    }

    // ------------------------------------------------------------ DOCX

    @Test
    void docxExternalImageSubDocAltChunkAndAttachedTemplateAreRemovedWhileHyperlinkAndInternalImageStay()
            throws Exception {
        byte[] source = OoxmlLinkFixtures.richDocx();

        Map<String, byte[]> out = entries(ExternalResourceStripper.strip(source));

        assertOnlyHyperlinksAreExternal(out);
        List<String[]> rels = relationships(out);
        assertThat(rels).extracting(r -> r[1]).contains("rIdLink", "rIdImg", "rIdSet")
                .doesNotContain("rIdExt", "rIdSub", "rIdAlt", "rIdTpl");

        String document = text(out, "word/document.xml");
        assertThat(document).doesNotContain("r:link").doesNotContain("subDoc").doesNotContain("altChunk");
        assertThat(document).contains("r:embed=\"rIdImg\"").contains("<w:hyperlink r:id=\"rIdLink\">")
                .contains("Hello").contains("site");
        assertThat(text(out, "word/settings.xml")).doesNotContain("attachedTemplate");

        assertNoDanglingIds(out);
    }

    @Test
    void theDocxLinkedImageCaseVerifiedInTheContainerIsStripped() throws Exception {
        byte[] source = OoxmlLinkFixtures.docxLinkedImage("http://host.docker.internal:8099/docx-linked.png");

        Map<String, byte[]> out = entries(ExternalResourceStripper.strip(source));

        assertThat(relationships(out)).noneMatch(r -> Boolean.parseBoolean(r[3]));
        assertThat(text(out, "word/document.xml")).doesNotContain("r:link").contains("Hello");
        assertNoDanglingIds(out);
    }

    // ------------------------------------------------------------ XLSX

    @Test
    void xlsxExternalDrawingImageAndWorkbookLinkAreRemovedWhileHyperlinkAndInternalRelationshipsStay()
            throws Exception {
        byte[] source = OoxmlLinkFixtures.richXlsx();

        Map<String, byte[]> out = entries(ExternalResourceStripper.strip(source));

        assertOnlyHyperlinksAreExternal(out);
        assertThat(relationships(out)).extracting(r -> r[1]).contains("rIdH", "rIdD", "rIdI", "rIdXl")
                .doesNotContain("rIdE");
        // the external workbook link is kept exactly as it was: LibreOffice does not follow it, and removing it would
        // turn the cached values of the linked formulas into #NAME?
        assertThat(out.get("xl/externalLinks/_rels/externalLink1.xml.rels"))
                .isEqualTo(entries(source).get("xl/externalLinks/_rels/externalLink1.xml.rels"));
        assertThat(out.get("xl/externalLinks/externalLink1.xml"))
                .isEqualTo(entries(source).get("xl/externalLinks/externalLink1.xml"));

        assertThat(text(out, "xl/drawings/drawing1.xml")).doesNotContain("r:link").contains("r:embed=\"rIdI\"");
        assertThat(text(out, "xl/externalLinks/externalLink1.xml")).contains("<externalBook r:id=\"rId1\">");
        assertThat(text(out, "xl/worksheets/sheet1.xml")).contains("<hyperlink ref=\"A1\" r:id=\"rIdH\"/>")
                .contains("<drawing r:id=\"rIdD\"/>").contains("Hello");

        assertNoDanglingIds(out);
    }

    @Test
    void theXlsxLinkedImageCaseVerifiedInTheContainerIsStripped() throws Exception {
        byte[] source = OoxmlLinkFixtures.xlsxLinkedImage("file:///work/linked.png");

        Map<String, byte[]> out = entries(ExternalResourceStripper.strip(source));

        assertThat(relationships(out)).noneMatch(r -> Boolean.parseBoolean(r[3]));
        assertThat(text(out, "xl/drawings/drawing1.xml")).doesNotContain("r:link");
        assertNoDanglingIds(out);
    }

    // ------------------------------------------------------------ everything else is preserved

    @Test
    void untouchedPartsAndTheirOrderAreKeptByteForByte() throws Exception {
        byte[] source = OoxmlLinkFixtures.richDocx();
        Map<String, byte[]> before = entries(source);

        Map<String, byte[]> after = entries(ExternalResourceStripper.strip(source));

        assertThat(List.copyOf(after.keySet())).containsExactlyElementsOf(before.keySet());
        for (String untouched : List.of("[Content_Types].xml", "_rels/.rels", "word/media/image1.png")) {
            assertThat(after.get(untouched)).as(untouched).isEqualTo(before.get(untouched));
        }
    }

    @Test
    void thePackageWithoutExternalRelationshipsIsReturnedAsIs() throws Exception {
        byte[] plain = OoxmlLinkFixtures.zip(Map.of("[Content_Types].xml", OoxmlLinkFixtures.bytes("<Types/>"),
                "word/_rels/document.xml.rels", OoxmlLinkFixtures.bytes(rels(rel("rId1", R + "/styles", "styles.xml", false)))));

        assertThat(ExternalResourceStripper.strip(plain)).isSameAs(plain);
    }

    @Test
    void aPackageWithOnlyExternalHyperlinksIsReturnedAsIs() throws Exception {
        byte[] linked = OoxmlLinkFixtures.zip(Map.of("word/_rels/document.xml.rels", OoxmlLinkFixtures.bytes(
                rels(rel("rId1", R + "/hyperlink", "https://example.com", true)))));

        assertThat(ExternalResourceStripper.strip(linked)).isSameAs(linked);
    }

    @Test
    void theSourceBytesAreNeverModified() throws Exception {
        byte[] source = OoxmlLinkFixtures.richXlsx();
        byte[] copy = source.clone();

        byte[] stripped = ExternalResourceStripper.strip(source);

        assertThat(stripped).isNotSameAs(source);
        assertThat(source).isEqualTo(copy);
    }

    @Test
    void anInputThatIsNotAZipPackageIsReturnedUnchanged() {
        byte[] junk = { 1 };

        assertThat(ExternalResourceStripper.strip(junk)).isSameAs(junk);
        assertThat(ExternalResourceStripper.strip(null)).isNull();
    }

    // ------------------------------------------------------------ fail closed

    @Test
    void aRelationshipsPartWithADoctypeIsRejectedRatherThanConvertedUnchecked() throws Exception {
        String hostile = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><Relationships"
                + " xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\""
                + " Type=\"" + R + "/image\" Target=\"http://example.com/a.png\" TargetMode=\"External\"/></Relationships>";
        byte[] source = OoxmlLinkFixtures.zip(Map.of("word/_rels/document.xml.rels", OoxmlLinkFixtures.bytes(hostile)));

        assertThatThrownBy(() -> ExternalResourceStripper.strip(source)).isInstanceOf(IllegalStateException.class);
    }
}
