package com.almanara.edms.document.engine.service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Removes external relationships from an OOXML package (docx/xlsx) before LibreOffice converts it to PDF.
 * LibreOffice follows external image relationships (http:// and file://) while converting, so a template could make the
 * converter fetch internal URLs or embed local image files into the PDF. Only the copy handed to the converter is
 * stripped; stored templates and the native generated file are never touched.
 * <p>
 * Every external relationship is removed except hyperlinks and external workbook link paths. The XML that referenced a removed relationship is fixed so
 * no id dangles: the {@code r:*} attribute is dropped (e.g. {@code a:blip r:link}), and elements that exist only to
 * point at an external target ({@code w:attachedTemplate}, {@code w:subDoc}, {@code w:altChunk}) are removed whole.
 * Internal relationships and everything else in the package are kept byte for byte. Input that is not a ZIP package is
 * returned unchanged (the application only ever converts OOXML it rendered itself).
 */
public final class ExternalResourceStripper {

    private static final String RELATIONSHIPS_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final Set<String> TARGET_ONLY_ELEMENTS = Set.of("attachedTemplate", "subDoc", "altChunk");

    private ExternalResourceStripper() {
    }

    /**
     * @return the package without its non-hyperlink external relationships, or {@code ooxml} itself when it has none
     * @throws IllegalStateException when the package cannot be parsed safely (fail closed: never convert it unchecked)
     */
    public static byte[] strip(byte[] ooxml) {
        Map<String, byte[]> entries = readEntries(ooxml);
        if (entries == null) {
            return ooxml;
        }

        Map<String, Set<String>> removedIdsByPart = new HashMap<>();
        for (String name : new ArrayList<>(entries.keySet())) {
            if (!name.endsWith(".rels") || !new String(entries.get(name), StandardCharsets.UTF_8).contains("External")) {
                continue;
            }
            Document rels = parse(entries.get(name));
            Set<String> removed = removeExternalRelationships(rels);
            if (!removed.isEmpty()) {
                entries.put(name, serialize(rels));
                removedIdsByPart.put(sourcePart(name), removed);
            }
        }
        if (removedIdsByPart.isEmpty()) {
            return ooxml;
        }

        for (Map.Entry<String, Set<String>> removed : removedIdsByPart.entrySet()) {
            String part = removed.getKey();
            if (entries.containsKey(part) && (part.endsWith(".xml") || part.endsWith(".vml"))) {
                entries.put(part, removeReferences(part, entries.get(part), removed.getValue()));
            }
        }
        return writeEntries(entries);
    }

    // ------------------------------------------------------------ relationships

    private static Set<String> removeExternalRelationships(Document rels) {
        Set<String> removed = new LinkedHashSet<>();
        NodeList nodes = rels.getElementsByTagNameNS("*", "Relationship");
        List<Element> candidates = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            candidates.add((Element) nodes.item(i));
        }
        for (Element rel : candidates) {
            boolean external = "External".equalsIgnoreCase(rel.getAttribute("TargetMode"));
            if (external && !isKept(rel.getAttribute("Type"))) {
                removed.add(rel.getAttribute("Id"));
                rel.getParentNode().removeChild(rel);
            }
        }
        return removed;
    }

    /**
     * External relationships that stay: hyperlinks, and the path of an external workbook link. LibreOffice does not
     * follow the latter (verified in the application image), and without it the cached values of the linked formulas
     * would render as #NAME?.
     */
    private static boolean isKept(String relationshipType) {
        return relationshipType.endsWith("/hyperlink") || relationshipType.endsWith("/externalLinkPath");
    }

    /** {@code word/_rels/document.xml.rels} belongs to {@code word/document.xml}; the package root has no part. */
    private static String sourcePart(String relsName) {
        int slash = relsName.lastIndexOf('/');
        String dir = slash < 0 ? "" : relsName.substring(0, slash);
        String file = relsName.substring(slash + 1);
        if (!dir.endsWith("_rels") && !dir.equals("_rels")) {
            return relsName;
        }
        String parent = dir.equals("_rels") ? "" : dir.substring(0, dir.length() - "_rels".length());
        return parent + file.substring(0, file.length() - ".rels".length());
    }

    // ------------------------------------------------------------ references in the part XML

    private static byte[] removeReferences(String partName, byte[] xml, Set<String> ids) {
        Document document;
        try {
            document = parse(xml);
        } catch (IllegalStateException e) {
            if (partName.endsWith(".vml")) {
                return xml; // legacy VML is not always well-formed XML; the relationship is gone, nothing is fetched
            }
            throw e;
        }

        List<Element> wholeElements = new ArrayList<>();
        List<Attr> attributes = new ArrayList<>();
        collect(document.getDocumentElement(), ids, wholeElements, attributes);
        for (Attr attribute : attributes) {
            attribute.getOwnerElement().removeAttributeNode(attribute);
        }
        for (Element element : wholeElements) {
            element.getParentNode().removeChild(element);
        }
        return serialize(document);
    }

    private static void collect(Element element, Set<String> ids, List<Element> wholeElements, List<Attr> attributes) {
        List<Attr> referencing = new ArrayList<>();
        NamedNodeMap attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Attr attr = (Attr) attrs.item(i);
            if (RELATIONSHIPS_NS.equals(attr.getNamespaceURI()) && ids.contains(attr.getValue())) {
                referencing.add(attr);
            }
        }
        if (!referencing.isEmpty() && element.getParentNode() instanceof Element
                && TARGET_ONLY_ELEMENTS.contains(element.getLocalName())) {
            wholeElements.add(element);
            return;
        }
        attributes.addAll(referencing);
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element childElement) {
                collect(childElement, ids, wholeElements, attributes);
            }
        }
    }

    // ------------------------------------------------------------ XML / ZIP plumbing

    private static Document parse(byte[] xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            return builder.parse(new ByteArrayInputStream(xml));
        } catch (Exception e) {
            throw new IllegalStateException("Document package could not be checked for external resources.", e);
        }
    }

    private static byte[] serialize(Document document) {
        try {
            TransformerFactory factory = TransformerFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            Transformer transformer = factory.newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            transformer.transform(new DOMSource(document), new StreamResult(out));
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Document package could not be rewritten.", e);
        }
    }

    /** All entries in order, or null when the bytes are not a ZIP package. */
    private static Map<String, byte[]> readEntries(byte[] bytes) {
        if (bytes == null || bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K') {
            return null;
        }
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                entries.put(entry.getName(), in.readAllBytes());
            }
        } catch (IOException e) {
            throw new IllegalStateException("Document package could not be read.", e);
        }
        return entries;
    }

    private static byte[] writeEntries(Map<String, byte[]> entries) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new IllegalStateException("Document package could not be written.", e);
        }
        return out.toByteArray();
    }
}
