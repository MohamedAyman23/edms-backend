package com.almanara.edms.document.engine.parser;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Service;

import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.template.dto.DetectedText;
import com.almanara.edms.document.template.dto.TemplateTokenIssue;
import com.almanara.edms.document.template.dto.TemplateValidationResult;
import com.almanara.edms.document.template.dto.WordLayoutInfo;
import com.almanara.edms.document.template.dto.WordTableInfo;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Analyzes a Word (.docx) template for placeholders like {{table.field}}.
 * Extracts all detected texts and validates them against the field registry.
 *
 * Also supports the UI Mapper flow (see TemplateMappingService):
 * {@link #extractAllTexts} detects STATIC (non-placeholder) text as
 * pre-filled hints, {@link #analyzeLayout} describes the document's full
 * grid (body paragraph count + every table's dimensions) so the UI can
 * offer ANY cell — blank or not — for mapping, and
 * {@link #resolveParagraph} resolves a location string back to the exact
 * paragraph so the mapped placeholder can be written into it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WordTemplateAnalyzer {

    /** {@code {{table.field}}} and {@code {{table.relation.field}}} for a registered relation (groups 1, 2, 3). */
    private static final Pattern TOKEN_PATTERN = RelationRegistry.standard().tokenPattern();
    private final DataFetcherService dataFetcherService;

    /**
     * Extracts all placeholder tokens from the DOCX file.
     * @param docxBytes The byte array of the DOCX file.
     * @return A list of detected placeholder tokens with their locations.
     * @throws IOException If there is an error reading the DOCX file.
     */
    public List<DetectedText> extractPlaceholders(byte[] docxBytes) throws IOException {
        List<DetectedText> detected = new ArrayList<>();
        int id = 0;
        try (ByteArrayInputStream bais = new ByteArrayInputStream(docxBytes);
                XWPFDocument doc = new XWPFDocument(bais)) {
            List<XWPFParagraph> paragraphs = doc.getParagraphs();
            for (int i = 0; i < paragraphs.size(); i++) {
                XWPFParagraph paragraph = paragraphs.get(i);
                String text = paragraph.getText();
                if (text == null || text.isEmpty())
                    continue;
                Matcher m = TOKEN_PATTERN.matcher(text);
                while (m.find()) {
                    String fullToken = m.group();
                    String location = "Paragraph " + (i + 1);
                    detected.add(new DetectedText("token" + (id++), fullToken, location));
                }
            }
        }
        return detected;
    }

    /**
     * Validates all placeholders in the DOCX against the field registry.
     * Returns a TemplateValidationResult similar to Excel/PDF analyzers.
     * @param docxBytes The byte array of the DOCX file.
     * @return The validation result containing issues and token count.
     * @throws IOException If there is an error reading the DOCX file.
     */
    public TemplateValidationResult validate(byte[] docxBytes) throws IOException {
        List<TemplateTokenIssue> issues = new ArrayList<>();
        int tokenCount = 0;
        try (ByteArrayInputStream bais = new ByteArrayInputStream(docxBytes);
                XWPFDocument doc = new XWPFDocument(bais)) {
            List<XWPFParagraph> paragraphs = doc.getParagraphs();
            for (int i = 0; i < paragraphs.size(); i++) {
                XWPFParagraph paragraph = paragraphs.get(i);
                String text = paragraph.getText();
                if (text == null || text.isEmpty())
                    continue;
                Matcher m = TOKEN_PATTERN.matcher(text);
                while (m.find()) {
                    String tableName = m.group(1);
                    // a relation token reads a field of the related table: "items.productName"
                    String fieldName = m.group(2) == null ? m.group(3) : m.group(2) + "." + m.group(3);
                    tokenCount++;
                    String location = "Paragraph " + (i + 1);
                    if (!dataFetcherService.isTableRegistered(tableName)) {
                        issues.add(new TemplateTokenIssue("DOCX", location, m.group(), tableName, fieldName, false,
                                "Table '" + tableName + "' is not registered."));
                        continue;
                    }
                    try {
                        dataFetcherService.validateFieldNames(tableName, List.of(fieldName));
                        issues.add(
                                new TemplateTokenIssue("DOCX", location, m.group(), tableName, fieldName, true, null));
                    } catch (IllegalArgumentException e) {
                        issues.add(new TemplateTokenIssue("DOCX", location, m.group(), tableName, fieldName, false,
                                e.getMessage()));
                    }
                }
            }
        }
        boolean allValid = issues.stream().allMatch(issue -> issue != null && issue.valid());
        return new TemplateValidationResult(allValid, tokenCount, issues, List.of());
    }

    /**
     * Extracts all STATIC (non-placeholder) text from the document — body
     * paragraphs and table-cell paragraphs — as pre-filled hints for the UI
     * Mapper. This is NOT the set of things the user may map; it's a
     * convenience list of cells that already hold something (a sample
     * label/value) worth surfacing first. {@link #analyzeLayout} describes
     * the full grid, including blank cells, which is what the UI should
     * actually render for click-to-map.
     *
     * A paragraph that already contains a {{table.field}} token is skipped
     * entirely, since it's already a placeholder, not something to map.
     *
     * The location string encodes exactly where the text came from so
     * {@link #resolveParagraph} can find it again after the user maps it:
     * <ul>
     * <li>Body paragraph: {@code "P:<bodyElementIndex>"}</li>
     * <li>Table cell paragraph: {@code "TBL:<tableIndex>:R:<rowIndex>:C:<cellIndex>:P:<paragraphIndexInCell>"}</li>
     * </ul>
     * Only one level of table nesting is scanned — a table nested inside a
     * cell is not walked into.
     * @param docxBytes The byte array of the DOCX file.
     * @return A list of detected static text values with their locations.
     * @throws IOException If there is an error reading the DOCX file.
     */
    public List<DetectedText> extractAllTexts(byte[] docxBytes) throws IOException {
        List<DetectedText> texts = new ArrayList<>();
        int[] counter = { 0 };
        try (ByteArrayInputStream bais = new ByteArrayInputStream(docxBytes);
                XWPFDocument doc = new XWPFDocument(bais)) {

            List<IBodyElement> elements = doc.getBodyElements();
            for (int i = 0; i < elements.size(); i++) {
                if (elements.get(i) instanceof XWPFParagraph p) {
                    collectParagraphText(p, "P:" + i, texts, counter);
                }
            }

            List<XWPFTable> tables = doc.getTables();
            for (int t = 0; t < tables.size(); t++) {
                collectTableTexts(tables.get(t), t, texts, counter);
            }
        }
        return texts;
    }

    /**
     * Describes the document's full grid for the UI Mapper: how many body
     * paragraphs exist (so it can offer {@code "P:0"} through
     * {@code "P:<paragraphCount-1>"} as clickable targets even for ones
     * with no text yet) and every table's row/column dimensions (so it can
     * offer every {@code "TBL:i:R:r:C:c:P:0"} cell, blank or not).
     *
     * Unlike Excel, a Word table's cells always exist as real objects for
     * its defined row/column count — there's no "cell doesn't exist yet"
     * case to pad for the way an Excel sheet needs grid padding beyond its
     * used range, so no extra padding is added here.
     * @param docxBytes The byte array of the DOCX file.
     * @return The layout information of the Word document.
     * @throws IOException If there is an error reading the DOCX file.
     */
    public WordLayoutInfo analyzeLayout(byte[] docxBytes) throws IOException {
        try (ByteArrayInputStream bais = new ByteArrayInputStream(docxBytes);
                XWPFDocument doc = new XWPFDocument(bais)) {

            int paragraphCount = 0;
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph) {
                    paragraphCount++;
                }
            }

            List<XWPFTable> allTables = doc.getTables();
            List<WordTableInfo> tableInfos = new ArrayList<>();
            for (int t = 0; t < allTables.size(); t++) {
                List<XWPFTableRow> rows = allTables.get(t).getRows();
                int columnCount = 0;
                for (XWPFTableRow row : rows) {
                    columnCount = Math.max(columnCount, row.getTableCells().size());
                }
                tableInfos.add(new WordTableInfo(t, rows.size(), columnCount));
            }

            return new WordLayoutInfo(paragraphCount, tableInfos);
        }
    }

    /**
     * Collects all text from a Word table.
     * @param table The Word table to collect text from.
     * @param tableIndex The index of the table.
     * @param texts The list to add the collected text to.
     * @param counter The counter for generating unique IDs.
     * @throws IOException If there is an error reading the DOCX file.
     */
    private void collectTableTexts(XWPFTable table, int tableIndex, List<DetectedText> texts, int[] counter) {
        List<XWPFTableRow> rows = table.getRows();
        for (int r = 0; r < rows.size(); r++) {
            List<XWPFTableCell> cells = rows.get(r).getTableCells();
            for (int c = 0; c < cells.size(); c++) {
                List<XWPFParagraph> paras = cells.get(c).getParagraphs();
                for (int p = 0; p < paras.size(); p++) {
                    String loc = "TBL:" + tableIndex + ":R:" + r + ":C:" + c + ":P:" + p;
                    collectParagraphText(paras.get(p), loc, texts, counter);
                }
            }
        }
    }

    /**
     * Collects text from a Word paragraph.
     * @param paragraph The Word paragraph to collect text from.
     * @param location The location of the paragraph.
     * @param texts The list to add the collected text to.
     * @param counter The counter for generating unique IDs.
     * @throws IOException If there is an error reading the DOCX file.
     */
    private void collectParagraphText(XWPFParagraph paragraph, String location, List<DetectedText> texts,
            int[] counter) {
        String text = paragraph.getText();
        if (text == null || text.isBlank()) {
            return;
        }
        if (TOKEN_PATTERN.matcher(text).find()) {
            return; // already a placeholder — not something to map
        }
        texts.add(new DetectedText("wtext" + (counter[0]++), text, location));
    }

    /**
     * Resolves a location string produced by {@link #extractAllTexts} (or
     * built directly by the UI for a blank cell/paragraph, using the same
     * scheme against the dimensions from {@link #analyzeLayout}) back to
     * the exact {@link XWPFParagraph}. Returns null if the location can't
     * be resolved (e.g. the document changed shape between analyze and
     * create-from-mapping calls).
     * @param doc The Word document to resolve the paragraph in.
     * @param location The location string to resolve.
     * @return The resolved paragraph, or null if not found.
     * @throws IOException If there is an error reading the DOCX file.
     */
    public XWPFParagraph resolveParagraph(XWPFDocument doc, String location) {
        if (location == null) {
            return null;
        }
        String[] parts = location.split(":");
        try {
            if ("P".equals(parts[0])) {
                int idx = Integer.parseInt(parts[1]);
                List<IBodyElement> elements = doc.getBodyElements();
                if (idx >= 0 && idx < elements.size() && elements.get(idx) instanceof XWPFParagraph p) {
                    return p;
                }
                return null;
            }
            if ("TBL".equals(parts[0])) {
                int tblIdx = Integer.parseInt(parts[1]);
                int rowIdx = Integer.parseInt(parts[3]);
                int colIdx = Integer.parseInt(parts[5]);
                int paraIdx = Integer.parseInt(parts[7]);

                List<XWPFTable> tables = doc.getTables();
                if (tblIdx < 0 || tblIdx >= tables.size())
                    return null;
                XWPFTable table = tables.get(tblIdx);

                if (rowIdx < 0 || rowIdx >= table.getRows().size())
                    return null;
                XWPFTableRow row = table.getRow(rowIdx);

                List<XWPFTableCell> cells = row.getTableCells();
                if (colIdx < 0 || colIdx >= cells.size())
                    return null;
                XWPFTableCell cell = cells.get(colIdx);

                List<XWPFParagraph> paras = cell.getParagraphs();
                if (paraIdx < 0 || paraIdx >= paras.size())
                    return null;
                return paras.get(paraIdx);
            }
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            log.warn("Malformed Word location '{}': {}", location, e.getMessage());
        }
        return null;
    }
}