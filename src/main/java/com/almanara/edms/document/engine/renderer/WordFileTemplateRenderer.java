package com.almanara.edms.document.engine.renderer;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Renders a user-uploaded Word template ({{table.field}} tokens) against a
 * DocumentContext.
 *
 * Two placeholder contexts are supported, mirroring ExcelTemplateRenderer:
 * <ul>
 * <li><b>Body paragraphs</b> (outside any table) — single-value fields
 * only, e.g. {@code {{document.number}}}, {@code {{customer.name}}}. Always
 * resolved against row 0 of the referenced table, since a body paragraph has
 * no natural "repeat" semantics.</li>
 * <li><b>Table rows</b> — a contiguous run of rows in an {@link XWPFTable}
 * that reference a single non-"document" table is treated as a repeating
 * block and cloned once per data row, the same way ExcelTemplateRenderer
 * clones a contiguous run of sheet rows. This is the Word analog of Excel's
 * block detection: real-world Word templates put repeating content (invoice
 * line items, shipment containers, etc.) in a table, not free-standing
 * paragraphs.</li>
 * </ul>
 *
 * <b>Run-preserving replacement:</b> unlike a naive "merge all runs and
 * re-set text" approach (which drops any mixed formatting — bold, color, a
 * different font — within a paragraph), only the run(s) a given token
 * actually spans are merged; see {@link WordRunTextUtil}.
 *
 * <b>KNOWN LIMITATIONS</b> (spot-check unusual templates via the preview
 * endpoint before publishing):
 * <ul>
 * <li>Only tables returned by {@code XWPFDocument.getTables()} are scanned —
 * a table nested inside a cell (e.g. inside a repeating row) is not
 * expanded per-clone.</li>
 * <li>Row cloning copies each cell's paragraphs/runs and their basic
 * character formatting (bold, italic, font family, size, color) and
 * paragraph alignment — it does not preserve exotic run properties
 * (shading, character spacing, borders) or merged-cell regions.</li>
 * <li>A row may bind to only one repeating table, same rule as Excel; rows
 * mixing tokens from two different tables are treated as "no block" and
 * left as literal, unresolved text outside a detected block (their
 * {@code {{document.*}}} tokens, if any, are still filled).</li>
 * </ul>
 * @author Almanara EDMS Team
 * @param <T> The type of the document context.
 * @since 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WordFileTemplateRenderer {

    private final FileStorageService fileStorageService;

    private static final Pattern TOKEN_PATTERN = Pattern
            .compile("\\{\\{([a-zA-Z_][a-zA-Z0-9_]*)\\.([a-zA-Z_][a-zA-Z0-9_]*)\\}\\}");

    /**
     * Renders a Word template with the provided document context.
     * @param storageKey The key of the template file in storage.
     * @param context The document context containing the data to fill the template with.
     * @return The rendered Word document as a byte array.
     * @throws IOException If there is an error reading the Word file.
     */
    public byte[] render(String storageKey, DocumentContext context) {
        FileDownloadResponse template = fileStorageService.downloadFile(storageKey);
        return renderBytes(template.content(), context);
    }

    /** Renders directly from bytes — used for real generation and for preview. */
    /*
     * @param templateBytes The bytes of the template file.
     * @param context The document context containing the data to fill the template with.
     * @return The rendered Word document as a byte array.
     * @throws IOException If there is an error reading the Word file.
     */
    public byte[] renderBytes(byte[] templateBytes, DocumentContext context) {
        try {
            return renderDocument(templateBytes, context);
        } catch (StackOverflowError | OutOfMemoryError e) {
            // A template that is too deeply nested or too large for this JVM fails the same way every time.
            throw new TemplateResourceLimitException("Word template is too large or too complex to render.", e);
        }
    }

    private byte[] renderDocument(byte[] templateBytes, DocumentContext context) {
        try (ByteArrayInputStream bais = new ByteArrayInputStream(templateBytes);
                XWPFDocument doc = new XWPFDocument(bais);
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            Map<String, TableData> tableMap = new HashMap<>();
            for (TableData t : context.tables()) {
                if (t != null) {
                    tableMap.put(t.tableName().toLowerCase(), t);
                }
            }

            // 1) Expand repeating table blocks BEFORE filling values — row
            // counts change row indices, same two-pass approach as
            // ExcelTemplateRenderer.
            Map<XWPFTable, List<RenderedBlock>> renderedBlocks = new IdentityHashMap<>();
            for (XWPFTable table : doc.getTables()) {
                renderedBlocks.put(table, expandRepeatingBlocks(table, tableMap));
            }

            // 2) Fill body-level paragraphs (outside any table) — single
            // value, always row 0.
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    fillParagraph(paragraph, context, tableMap, null);
                }
            }

            // 3) Fill table cells using the final block coordinates recorded
            // in step 1 to know which data record each physical row holds.
            for (XWPFTable table : doc.getTables()) {
                fillTable(table, context, tableMap, renderedBlocks.getOrDefault(table, List.of()));
            }

            doc.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            if (PoiResourceLimits.isLimitViolation(e)) {
                throw new TemplateResourceLimitException("Word template exceeds the allowed size limits.", e);
            }
            throw new RuntimeException("Failed to render Word template", e);
        }
    }

    // ---------- Block expansion (repeating rows) ----------

    /**
     * Expands repeating blocks in the given Word table.
     * @param table The Word table to expand.
     * @param tableMap The map of table names to their data.
     */
    private List<RenderedBlock> expandRepeatingBlocks(XWPFTable table, Map<String, TableData> tableMap) {
        List<int[]> blocks = detectBlocks(table); // {startRow, endRow}, 0-based inclusive
        blocks.sort((a, b) -> Integer.compare(a[0], b[0]));

        // Processed top-down: rows inserted for one block push every later
        // block down by the same amount, tracked in shift. The returned
        // coordinates are final, so the fill pass never re-derives them.
        List<RenderedBlock> rendered = new ArrayList<>();
        int shift = 0;
        for (int[] block : blocks) {
            int startRow = block[0] + shift;
            int endRow = block[1] + shift;
            String tableName = soleDataTableNameInRow(table.getRow(startRow));
            if (tableName == null) {
                continue;
            }

            TableData data = tableMap.get(tableName.toLowerCase());
            int rowCount = (data == null) ? 0 : data.rows().size();
            int height = endRow - startRow + 1;

            if (rowCount == 0) {
                blankBlockCells(table, startRow, endRow);
            } else {
                // the template rows already represent the first data record
                for (int copy = 1; copy < rowCount; copy++) {
                    for (int offset = 0; offset < height; offset++) {
                        int sourceIdx = startRow + offset;
                        int insertAt = startRow + copy * height + offset;
                        cloneRow(table, sourceIdx, insertAt);
                    }
                }
            }

            int records = Math.max(rowCount, 1);
            rendered.add(new RenderedBlock(startRow, startRow + records * height - 1, height));
            shift += (records - 1) * height;
        }
        return rendered;
    }

    /** A repeating block after expansion: final row range plus the template block height. */
    private record RenderedBlock(int startRow, int endRow, int height) {
    }

    /**
     * A "block" is a maximal run of contiguous rows whose cells reference
     * exactly one non-"document" table — mirrors ExcelTemplateAnalyzer's
     * grouping, simplified to a single linear pass since a Word table
     * normally holds at most one repeating section.
     * @param table The Word table to analyze.
     * @return A list of int[] pairs representing the start and end row indices of each block.
     */
    private List<int[]> detectBlocks(XWPFTable table) {
        List<int[]> blocks = new ArrayList<>();
        List<XWPFTableRow> rows = table.getRows();
        int blockStart = -1;
        String currentTableName = null;

        for (int r = 0; r < rows.size(); r++) {
            String rowTableName = soleDataTableNameInRow(rows.get(r));
            if (rowTableName != null) {
                if (blockStart == -1) {
                    blockStart = r;
                    currentTableName = rowTableName;
                } else if (!rowTableName.equalsIgnoreCase(currentTableName)) {
                    blocks.add(new int[] { blockStart, r - 1 });
                    blockStart = r;
                    currentTableName = rowTableName;
                }
            } else if (blockStart != -1) {
                blocks.add(new int[] { blockStart, r - 1 });
                blockStart = -1;
                currentTableName = null;
            }
        }
        if (blockStart != -1) {
            blocks.add(new int[] { blockStart, rows.size() - 1 });
        }
        return blocks;
    }

    /**
     * Returns the single non-"document" table name referenced anywhere in
     * this row, or null if the row references none or mixes more than one
     * table (a row may bind to only one repeating table).
     * @param row The row to analyze.
     * @return The name of the single non-"document" table referenced in the row, or null if none or multiple are referenced.
     * @throws IllegalArgumentException If the row is null.
     */
    private String soleDataTableNameInRow(XWPFTableRow row) {
        Set<String> names = new LinkedHashSet<>();
        for (XWPFTableCell cell : row.getTableCells()) {
            for (XWPFParagraph p : cell.getParagraphs()) {
                String text = p.getText();
                if (text == null) {
                    continue;
                }
                Matcher m = TOKEN_PATTERN.matcher(text);
                while (m.find()) {
                    if (!"document".equals(m.group(1))) {
                        names.add(m.group(1));
                    }
                }
            }
        }
        return names.size() == 1 ? names.iterator().next() : null;
    }

    /**
     * Clears the content of all cells in the specified range of rows in the given table.
     * @param table The Word table to clear.
     * @param startRow The index of the first row to clear.
     * @param endRow The index of the last row to clear.
     * @throws IllegalArgumentException If the table is null or the row indices are invalid.
     */
    private void blankBlockCells(XWPFTable table, int startRow, int endRow) {
        for (int r = startRow; r <= endRow; r++) {
            for (XWPFTableCell cell : table.getRow(r).getTableCells()) {
                for (XWPFParagraph p : cell.getParagraphs()) {
                    WordRunTextUtil.replaceAllTokens(p, TOKEN_PATTERN, matcher -> "");
                }
            }
        }
    }

    /**
     * Clones the row at {@code sourceIndex} into a new row inserted at
     * {@code insertPos}. Uses {@code XWPFTable.insertNewTableRow}, the
     * public POI API that keeps both the underlying XML and XWPFTable's own
     * row list in sync (unlike hand-editing the CTTbl XML tree directly,
     * which desyncs POI's higher-level row accessors), then copies the
     * source row's cell content across — see the class-level "KNOWN
     * LIMITATIONS" note on what formatting does and doesn't survive.
     * @param table The Word table containing the row to clone.
     * @param sourceIndex The index of the row to clone.
     * @param insertPos The index at which to insert the cloned row.
     * @throws IllegalArgumentException If the table is null or the row indices are invalid.
     */
    private void cloneRow(XWPFTable table, int sourceIndex, int insertPos) {
        XWPFTableRow sourceRow = table.getRow(sourceIndex);
        XWPFTableRow newRow = table.insertNewTableRow(insertPos);

        List<XWPFTableCell> sourceCells = sourceRow.getTableCells();
        for (int c = 0; c < sourceCells.size(); c++) {
            XWPFTableCell targetCell = (c < newRow.getTableCells().size())
                    ? newRow.getCell(c)
                    : newRow.createCell();
            copyCellContent(sourceCells.get(c), targetCell);
        }
    }

    /**
     * Copies the content and basic formatting of the source cell into the target cell.
     * @param source The source cell to copy from.
     * @param target The target cell to copy to.
     * @throws IllegalArgumentException If either cell is null.
     */
    private void copyCellContent(XWPFTableCell source, XWPFTableCell target) {
        while (!target.getParagraphs().isEmpty()) {
            target.removeParagraph(0);
        }
        for (XWPFParagraph sourcePara : source.getParagraphs()) {
            XWPFParagraph targetPara = target.addParagraph();
            targetPara.setAlignment(sourcePara.getAlignment());
            for (XWPFRun sourceRun : sourcePara.getRuns()) {
                XWPFRun targetRun = targetPara.createRun();
                String text = sourceRun.getText(0);
                targetRun.setText(text == null ? "" : text, 0);
                targetRun.setBold(sourceRun.isBold());
                targetRun.setItalic(sourceRun.isItalic());
                if (sourceRun.getFontFamily() != null) {
                    targetRun.setFontFamily(sourceRun.getFontFamily());
                }
                // null when the size is inherited from a style — must not be unboxed
                Double fontSize = sourceRun.getFontSizeAsDouble();
                if (fontSize != null && fontSize > 0) {
                    targetRun.setFontSize(fontSize); // accepts double
                }
                if (sourceRun.getColor() != null) {
                    targetRun.setColor(sourceRun.getColor());
                }
            }
        }
    }

    // ---------- Value filling ----------

    /**
     * Fills the content of the given Word table with data from the document context.
     * @param table The Word table to fill.
     * @param context The document context containing the data to fill the template with.
     * @param tableMap A map of table names to their corresponding TableData.
     * @throws IllegalArgumentException If any of the parameters are null or invalid.
     */
    private void fillTable(XWPFTable table, DocumentContext context, Map<String, TableData> tableMap,
            List<RenderedBlock> blocks) {
        List<XWPFTableRow> rows = table.getRows();

        for (RenderedBlock block : blocks) {
            for (int r = block.startRow(); r <= block.endRow(); r++) {
                // every record occupies `height` consecutive physical rows
                int dataRowIndex = (r - block.startRow()) / block.height();
                for (XWPFTableCell cell : rows.get(r).getTableCells()) {
                    for (XWPFParagraph p : cell.getParagraphs()) {
                        fillParagraph(p, context, tableMap, dataRowIndex);
                    }
                }
            }
        }

        // Rows outside any block (headers, labels) may still hold
        // {{document.*}} tokens — fill those too, row 0 semantics.
        Set<Integer> blockRows = new HashSet<>();
        for (RenderedBlock b : blocks) {
            for (int r = b.startRow(); r <= b.endRow(); r++) {
                blockRows.add(r);
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            if (blockRows.contains(r)) {
                continue;
            }
            for (XWPFTableCell cell : rows.get(r).getTableCells()) {
                for (XWPFParagraph p : cell.getParagraphs()) {
                    fillParagraph(p, context, tableMap, null);
                }
            }
        }
    }

    /**
     * Fills the content of the given Word paragraph with data from the document context.
     * @param paragraph The Word paragraph to fill.
     * @param context The document context containing the data to fill the template with.
     * @param tableMap A map of table names to their corresponding TableData.
     * @param dataRowIndex The index of the data row to use for filling, or null if not applicable.
     * @throws IllegalArgumentException If any of the parameters are null or invalid.
     */
    private void fillParagraph(XWPFParagraph paragraph, DocumentContext context,
            Map<String, TableData> tableMap, Integer dataRowIndex) {
        String text = paragraph.getText();
        if (text == null || !text.contains("{{")) {
            return;
        }

        WordRunTextUtil.replaceAllTokens(paragraph, TOKEN_PATTERN, matcher -> {
            String tableName = matcher.group(1);
            String fieldName = matcher.group(2);
            if ("document".equals(tableName)) {
                return resolveDocumentField(fieldName, context);
            }
            TableData data = tableMap.get(tableName.toLowerCase());
            if (data == null || data.rows().isEmpty()) {
                return "";
            }
            int idx = (dataRowIndex == null) ? 0 : Math.min(dataRowIndex, data.rows().size() - 1);
            Object value = data.rows().get(idx).get(fieldName);
            return value == null ? "" : String.valueOf(value);
        });
    }

    /**
     * Resolves a document field to its corresponding value from the document context.
     * @param field The field to resolve.
     * @param context The document context containing the data.
     * @return The resolved field value, or an empty string if not found.
     * @throws IllegalArgumentException If any of the parameters are null or invalid.
     */
    private String resolveDocumentField(String field, DocumentContext context) {
        return switch (field) {
            case "number" -> context.documentNumber();
            case "typeCode" -> context.documentTypeCode();
            case "typeName" -> context.documentTypeName();
            case "version" -> context.documentVersion();
            default -> "";
        };
    }
}