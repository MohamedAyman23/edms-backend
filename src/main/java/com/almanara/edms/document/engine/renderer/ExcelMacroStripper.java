package com.almanara.edms.document.engine.renderer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.PackagingURIHelper;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFName;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbookType;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheets;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;

/**
 * Makes a rendered workbook a plain XLSX with no executable or control content. A macro-enabled template
 * (.xlsm/.xltm) is still accepted, but nothing the template author embedded may reach the recipients:
 * <ul>
 * <li>the VBA project, its signatures and its data part,</li>
 * <li>Excel 4.0 (XLM) macro sheets and dialog sheets,</li>
 * <li>ActiveX controls (with their binary data) and form-control properties.</li>
 * </ul>
 * Carriers are recognised by relationship type or content type, never by part name, because Excel follows the
 * relationship and a renamed part would otherwise slip through. The relationships (including package-root ones),
 * the parts and the XML that referenced them (sheet entries, defined names, worksheet controls) are removed
 * together so the result has no dangling references. Parts that were only reachable through a removed carrier
 * are removed with it; nothing else is touched.
 */
final class ExcelMacroStripper {

    private static final String ROOT = "/";
    private static final String MARKUP_COMPATIBILITY_NS = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final Pattern CONTROL_ELEMENT = Pattern.compile("<(?:[\\w.-]+:)?controls?[\\s/>]");

    private ExcelMacroStripper() {
    }

    /** One internal relationship: {@code source --id/type--> target}. The root of the package is {@link #ROOT}. */
    private record Edge(String source, String id, String type, String target) {
    }

    static void strip(XSSFWorkbook workbook) throws IOException {
        try {
            OPCPackage pkg = workbook.getPackagePart().getPackage();
            Map<String, PackagePart> parts = new HashMap<>();
            for (PackagePart part : pkg.getParts()) {
                if (!part.isRelationshipPart()) {
                    parts.put(part.getPartName().getName(), part);
                }
            }
            List<Edge> edges = readEdges(pkg, parts);

            Set<String> carriers = findCarriers(parts, edges);
            if (!carriers.isEmpty()) {
                Set<String> doomed = withOrphans(carriers, parts.keySet(), edges);
                removeMacroSheets(workbook, carriers, edges);
                dropControls(workbook);
                removeRelationshipsTo(pkg, parts, doomed, edges);
                for (String name : doomed) {
                    pkg.removePart(parts.get(name));
                }
            }
        } catch (InvalidFormatException e) {
            throw new IOException("Failed to remove macros from the workbook.", e);
        }
        workbook.setWorkbookType(XSSFWorkbookType.XLSX);
    }

    // ------------------------------------------------------------ detection

    private static boolean isCarrierContentType(String contentType) {
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        return type.contains("vbaproject") || type.contains("vbadata") || type.contains("macrosheet")
                || type.contains("dialogsheet") || type.contains("activex") || type.contains("controlproperties");
    }

    private static boolean isCarrierRelationship(String relationshipType) {
        String type = relationshipType == null ? "" : relationshipType.toLowerCase(Locale.ROOT);
        return type.contains("vbaproject") || type.contains("vbadata") || type.endsWith("/xlmacrosheet")
                || type.endsWith("/xlintlmacrosheet") || type.endsWith("/dialogsheet") || type.endsWith("/control")
                || type.endsWith("/ctrlprop") || type.endsWith("/activexcontrolbinary");
    }

    private static List<Edge> readEdges(OPCPackage pkg, Map<String, PackagePart> parts) throws InvalidFormatException {
        List<Edge> edges = new ArrayList<>();
        var root = pkg.getRelationships();
        if (root != null) {
            for (PackageRelationship rel : root) {
                addEdge(edges, ROOT, PackagingURIHelper.PACKAGE_ROOT_URI, rel);
            }
        }
        for (PackagePart source : parts.values()) {
            for (PackageRelationship rel : source.getRelationships()) {
                addEdge(edges, source.getPartName().getName(), source.getPartName().getURI(), rel);
            }
        }
        return edges;
    }

    private static void addEdge(List<Edge> edges, String source, java.net.URI sourceUri, PackageRelationship rel) {
        if (rel.getTargetMode() != TargetMode.INTERNAL) {
            return;
        }
        try {
            String target = PackagingURIHelper
                    .createPartName(PackagingURIHelper.resolvePartUri(sourceUri, rel.getTargetURI())).getName();
            edges.add(new Edge(source, rel.getId(), rel.getRelationshipType(), target));
        } catch (InvalidFormatException | IllegalArgumentException e) {
            // an unresolvable target cannot be a part we would have to remove
        }
    }

    /** Names of every part that is a macro/control carrier by its content type or by how it is referenced. */
    private static Set<String> findCarriers(Map<String, PackagePart> parts, List<Edge> edges) {
        Set<String> carriers = new HashSet<>();
        parts.forEach((name, part) -> {
            if (isCarrierContentType(part.getContentType())) {
                carriers.add(name);
            }
        });
        for (Edge edge : edges) {
            if (parts.containsKey(edge.target()) && isCarrierRelationship(edge.type())) {
                carriers.add(edge.target());
            }
        }
        return carriers;
    }

    /**
     * The carriers plus every part that was reachable only through them (e.g. a data part referenced just by the
     * VBA project). A part that something outside the removed set still references is kept; so is any part that
     * was never related to a carrier.
     */
    private static Set<String> withOrphans(Set<String> carriers, Set<String> partNames, List<Edge> edges) {
        Set<String> doomed = new LinkedHashSet<>(carriers);
        boolean changed;
        do {
            changed = false;
            Set<String> candidates = new LinkedHashSet<>();
            for (Edge edge : edges) {
                if (doomed.contains(edge.source()) && partNames.contains(edge.target())
                        && !doomed.contains(edge.target())) {
                    candidates.add(edge.target());
                }
            }
            for (String candidate : candidates) {
                boolean referencedFromOutside = edges.stream().anyMatch(
                        e -> e.target().equals(candidate) && !doomed.contains(e.source()));
                if (!referencedFromOutside) {
                    doomed.add(candidate);
                    changed = true;
                }
            }
        } while (changed);
        return doomed;
    }

    // ------------------------------------------------------------ removal

    /**
     * Macro and dialog sheets are listed in workbook.xml but POI does not load them as sheets, so their entries
     * (and the defined names that point at them, e.g. Auto_Open) are dropped here and the remaining sheet
     * positions are renumbered.
     */
    private static void removeMacroSheets(XSSFWorkbook workbook, Set<String> carriers, List<Edge> edges) {
        CTSheets sheets = workbook.getCTWorkbook().getSheets();
        if (sheets == null) {
            return;
        }
        String workbookPart = workbook.getPackagePart().getPartName().getName();
        Set<String> macroSheetIds = new HashSet<>();
        for (Edge edge : edges) {
            if (edge.source().equals(workbookPart) && carriers.contains(edge.target())) {
                macroSheetIds.add(edge.id());
            }
        }
        List<Integer> removedPositions = new ArrayList<>();
        List<String> removedNames = new ArrayList<>();
        for (int i = sheets.sizeOfSheetArray() - 1; i >= 0; i--) {
            CTSheet sheet = sheets.getSheetArray(i);
            if (sheet.getId() != null && macroSheetIds.contains(sheet.getId())) {
                removedPositions.add(i);
                removedNames.add(sheet.getName());
                sheets.removeSheet(i);
            }
        }
        if (removedPositions.isEmpty()) {
            return;
        }
        fixDefinedNames(workbook, removedPositions, removedNames);
        if (workbook.getNumberOfSheets() > 0) {
            workbook.setActiveSheet(0);
            workbook.setFirstVisibleTab(0);
        }
    }

    private static void fixDefinedNames(XSSFWorkbook workbook, List<Integer> removedPositions,
            List<String> removedNames) {
        List<Pattern> references = new ArrayList<>();
        for (String sheetName : removedNames) {
            references.add(Pattern.compile("(?<![\\p{L}\\p{N}_.'])" + Pattern.quote(sheetName) + "!",
                    Pattern.CASE_INSENSITIVE));
            references.add(Pattern.compile("'" + Pattern.quote(sheetName.replace("'", "''")) + "'!",
                    Pattern.CASE_INSENSITIVE));
        }
        // Through POI's own name objects: editing the underlying XML would leave them disconnected.
        for (XSSFName name : new ArrayList<>(workbook.getAllNames())) {
            int scope = name.getSheetIndex();
            String formula = name.getRefersToFormula() == null ? "" : name.getRefersToFormula();
            if (removedPositions.contains(scope) || references.stream().anyMatch(p -> p.matcher(formula).find())) {
                workbook.removeName(name);
            } else if (scope >= 0) {
                name.setSheetIndex(scope - (int) removedPositions.stream().filter(p -> p < scope).count());
            }
        }
    }

    /**
     * Worksheet controls are listed in the sheet XML, usually inside {@code mc:AlternateContent} wrappers (Choice
     * and Fallback). Every top-level {@code controls} element and every wrapper that contains one is removed
     * whole, so no relationship id outlives the control parts.
     */
    private static void dropControls(XSSFWorkbook workbook) {
        for (Sheet sheet : workbook) {
            if (!(sheet instanceof XSSFSheet xssfSheet)) {
                continue;
            }
            CTWorksheet worksheet = xssfSheet.getCTWorksheet();
            if (worksheet.isSetControls()) {
                worksheet.unsetControls();
            }
            for (XmlObject wrapper : worksheet.selectPath(
                    "declare namespace mc='" + MARKUP_COMPATIBILITY_NS + "' $this/mc:AlternateContent")) {
                if (CONTROL_ELEMENT.matcher(wrapper.xmlText()).find()) {
                    try (XmlCursor cursor = wrapper.newCursor()) {
                        cursor.removeXml();
                    }
                }
            }
        }
    }

    private static void removeRelationshipsTo(OPCPackage pkg, Map<String, PackagePart> parts, Set<String> doomed,
            List<Edge> edges) {
        for (Edge edge : edges) {
            if (!doomed.contains(edge.target()) || doomed.contains(edge.source())) {
                continue;
            }
            if (edge.source().equals(ROOT)) {
                pkg.removeRelationship(edge.id());
            } else {
                parts.get(edge.source()).removeRelationship(edge.id());
            }
        }
    }
}
