package com.almanara.edms.document.engine.renderer;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.token.TokenReference;
import com.almanara.edms.document.engine.token.TokenResolver;
import com.almanara.edms.document.engine.token.TokenResolver.Scope;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBookmark;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTMarkupRange;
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
import java.util.function.Function;
import java.util.function.ToIntFunction;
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
 * <li>Only tables returned by {@code XWPFDocument.getTables()} are scanned for
 * repeating blocks. A table nested inside a cell of a repeating row is cloned with
 * the row and its tokens are filled for that row's record, but a nested table
 * cannot hold a repeating block of its own (that would need child records per
 * parent record, which the document context does not model).</li>
 * <li>A repeating row is cloned from its own XML, so cell, row, paragraph and
 * run formatting, merged cells, pictures, hyperlinks and nested tables are all
 * kept for every record. A vertical merge that extends beyond the repeating
 * rows is not repeated, since only the block rows are cloned.</li>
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

    private static final String WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String DRAWING_NS = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing";

    /** The relations a token may name ({@code orders.items}); the allowlist of the data layer. */
    private final RelationRegistry relationRegistry = RelationRegistry.standard();

    /** {@code {{table.field}}} and {@code {{table.relation.field}}} for a registered relation (groups 1, 2, 3). */
    private final Pattern tokenPattern = relationRegistry.tokenPattern();

    /**
     * Renders a Word template with the provided document context.
     * @param storageKey The key of the template file in storage.
     * @param context The document context containing the data to fill the template with.
     * @return The rendered Word document as a byte array.
     * @throws IOException If there is an error reading the Word file.
     */
    public byte[] render(String storageKey, DocumentContext context) {
        FileDownloadResponse template = fileStorageService.downloadFile(storageKey);
        if (template == null || template.content() == null) {
            throw new IllegalArgumentException("Word template not found: " + storageKey);
        }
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
        if (templateBytes == null || templateBytes.length == 0) {
            throw new IllegalArgumentException("Word template is empty.");
        }
        if (context == null) {
            throw new IllegalArgumentException("Document context cannot be null.");
        }
        try {
            return renderDocument(templateBytes, context);
        } catch (StackOverflowError | OutOfMemoryError e) {
            // A template that is too deeply nested or too large for this JVM fails the same way every time.
            throw new TemplateResourceLimitException("Word template is too large or too complex to render.", e);
        }
    }

    private byte[] renderDocument(byte[] templateBytes, DocumentContext context) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(templateBytes));
            try {
                Map<String, TableData> tableMap = new HashMap<>();
                if (context.tables() != null) {
                    for (TableData t : context.tables()) {
                        if (t != null && t.tableName() != null && !t.tableName().isBlank()) {
                            tableMap.put(t.tableName().toLowerCase(), t);
                        }
                    }
                }

                TokenResolver resolver = new TokenResolver(context.tables(), relationRegistry);

                // 1) Expand repeating table blocks BEFORE filling values — row
                // counts change row indices, same two-pass approach as
                // ExcelTemplateRenderer. The blocks are kept per top-level table, by index.
                List<List<RenderedBlock>> blocksByTable = new ArrayList<>();
                for (XWPFTable table : doc.getTables()) {
                    blocksByTable.add(expandRepeatingBlocks(table, tableMap));
                }
                boolean cloned = blocksByTable.stream().flatMap(List::stream).anyMatch(RenderedBlock::grew);
                if (cloned) {
                    // A cloned row is a copy of the template row's XML; POI's wrapper for it does not know its
                    // cells yet. Writing and reopening rebuilds every wrapper from the XML before values are filled.
                    doc = reopen(doc);
                    ensureUniqueIds(doc);
                }

                // 1b) Child blocks: a nested table of a parent block row whose rows name a relation of that
                // parent's table ({{orders.items.productName}}) repeats once per child of THAT parent row.
                Map<NestedKey, List<RenderedBlock>> childBlocks = new HashMap<>();
                if (expandChildBlocks(doc, blocksByTable, tableMap, childBlocks)) {
                    doc = reopen(doc);
                    ensureUniqueIds(doc);
                }

                // Every paragraph filled by steps 2 and 3, so step 4 fills only the places they do not reach.
                Set<XWPFParagraph> filled = java.util.Collections.newSetFromMap(new IdentityHashMap<>());

                // 2) Fill body-level paragraphs (outside any table) — single
                // value, always row 0.
                for (IBodyElement element : doc.getBodyElements()) {
                    if (element instanceof XWPFParagraph paragraph) {
                        fillParagraph(paragraph, context, resolver, Scope.DOCUMENT);
                        filled.add(paragraph);
                    }
                }

                // 3) Fill table cells using the final block coordinates recorded
                // in step 1 to know which data record each physical row holds.
                List<XWPFTable> tables = doc.getTables();
                for (int i = 0; i < tables.size(); i++) {
                    fillTable(i, tables.get(i), context, resolver, blocksByTable.get(i), childBlocks, filled);
                }

                // 4) Everything else a token can live in: nested tables outside repeating rows, headers and
                // footers, text boxes and block content controls. No repeating blocks there, so single value,
                // row 0 semantics.
                WordParagraphs.forEach(doc, paragraph -> {
                    if (!filled.contains(paragraph)) {
                        fillParagraph(paragraph, context, resolver, Scope.DOCUMENT);
                    }
                });

                doc.write(out);
                return out.toByteArray();
            } finally {
                doc.close();
            }
        } catch (IOException e) {
            if (PoiResourceLimits.isLimitViolation(e)) {
                throw new TemplateResourceLimitException("Word template exceeds the allowed size limits.", e);
            }
            throw new RuntimeException("Failed to render Word template", e);
        }
    }

    /** The same document, read back from its own written form (the argument is closed). */
    private XWPFDocument reopen(XWPFDocument doc) throws IOException {
        ByteArrayOutputStream written = new ByteArrayOutputStream();
        doc.write(written);
        XWPFDocument reopened = new XWPFDocument(new ByteArrayInputStream(written.toByteArray()));
        doc.close();
        return reopened;
    }

    // ---------- Block expansion (repeating rows) ----------

    /**
     * Expands repeating blocks in the given top-level Word table: rows bound to a data table repeat once per row of it.
     * @param table The Word table to expand.
     * @param tableMap The map of table names to their data.
     */
    private List<RenderedBlock> expandRepeatingBlocks(XWPFTable table, Map<String, TableData> tableMap) {
        return expandBlocks(table, this::soleDataTableNameInRow, name -> {
            TableData data = tableMap.get(name.toLowerCase());
            return (data == null || data.rows() == null) ? 0 : data.rows().size();
        }, true);
    }

    /**
     * Expands the blocks of a table: a block is a run of rows with the same binding (see {@link #detectBlocks}) and
     * becomes {@code max(records, 1)} copies of its rows.
     *
     * @param binding        the binding of a row (a data table, or a relation), or null for a row outside any block
     * @param recordCount    how many records the binding has
     * @param blankWhenEmpty whether a block with no records has its tokens blanked (top-level blocks); a child block
     *                       keeps its tokens and resolves them to empty, so parent fields in its row still show
     */
    private List<RenderedBlock> expandBlocks(XWPFTable table, Function<XWPFTableRow, String> binding,
            ToIntFunction<String> recordCount, boolean blankWhenEmpty) {
        List<int[]> blocks = detectBlocks(table, binding); // {startRow, endRow}, 0-based inclusive
        blocks.sort((a, b) -> Integer.compare(a[0], b[0]));

        // Processed top-down: rows inserted for one block push every later
        // block down by the same amount, tracked in shift. The returned
        // coordinates are final, so the fill pass never re-derives them.
        List<RenderedBlock> rendered = new ArrayList<>();
        int shift = 0;
        for (int[] block : blocks) {
            int startRow = block[0] + shift;
            int endRow = block[1] + shift;
            String bound = binding.apply(table.getRow(startRow));
            if (bound == null) {
                continue;
            }

            int rowCount = recordCount.applyAsInt(bound);
            int height = endRow - startRow + 1;

            if (rowCount == 0) {
                if (blankWhenEmpty) {
                    blankBlockCells(table, startRow, endRow);
                }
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
            rendered.add(new RenderedBlock(startRow, startRow + records * height - 1, height, bound));
            shift += (records - 1) * height;
        }
        return rendered;
    }

    /**
     * A repeating block after expansion: final row range, the template block height and what it is bound to (the data
     * table of a top-level block, the relation of a child block).
     */
    private record RenderedBlock(int startRow, int endRow, int height, String binding) {
        boolean grew() {
            return endRow - startRow + 1 > height;
        }
    }

    /** Where a child block lives: the top-level table, the row, the cell in that row and the nested table in that cell. */
    private record NestedKey(int table, int row, int cell, int nested) {
    }

    /**
     * Expands the child blocks of every parent block record. For the parent record a row holds, each table nested in
     * one of its cells is scanned for rows that name a relation of the parent's table; such a block becomes one row per
     * child of THAT parent ({@code max(children, 1)}). A child block outside a parent block is never expanded.
     *
     * @return true when rows were cloned (the caller must then reopen the document)
     */
    private boolean expandChildBlocks(XWPFDocument doc, List<List<RenderedBlock>> blocksByTable,
            Map<String, TableData> tableMap, Map<NestedKey, List<RenderedBlock>> childBlocks) {
        boolean cloned = false;
        List<XWPFTable> tables = doc.getTables();
        for (int t = 0; t < tables.size(); t++) {
            XWPFTable table = tables.get(t);
            for (RenderedBlock parentBlock : blocksByTable.get(t)) {
                TableData parentData = tableMap.get(parentBlock.binding().toLowerCase());
                for (int r = parentBlock.startRow(); r <= parentBlock.endRow(); r++) {
                    int parentIndex = (r - parentBlock.startRow()) / parentBlock.height();
                    Map<String, Object> parentRow = parentData != null && parentData.rows() != null
                            && parentIndex < parentData.rows().size() ? parentData.rows().get(parentIndex) : null;
                    List<XWPFTableCell> cells = table.getRow(r).getTableCells();
                    for (int c = 0; c < cells.size(); c++) {
                        List<XWPFTable> nestedTables = cells.get(c).getTables();
                        for (int n = 0; n < nestedTables.size(); n++) {
                            List<RenderedBlock> blocks = expandBlocks(nestedTables.get(n),
                                    row -> soleRelationInRow(row, parentBlock.binding()),
                                    relation -> ChildRows.of(parentRow, relation).size(), false);
                            if (!blocks.isEmpty()) {
                                childBlocks.put(new NestedKey(t, r, c, n), blocks);
                                cloned |= blocks.stream().anyMatch(RenderedBlock::grew);
                            }
                        }
                    }
                }
            }
        }
        return cloned;
    }

    /**
     * A "block" is a maximal run of contiguous rows with the same binding — for a top-level table, the single
     * non-"document" table the rows reference; for a nested table, the single relation they name. Mirrors
     * ExcelTemplateAnalyzer's grouping, simplified to a single linear pass.
     * @param table The Word table to analyze.
     * @param binding The binding of a row, or null when it has none (or an ambiguous one).
     * @return A list of int[] pairs representing the start and end row indices of each block.
     */
    private List<int[]> detectBlocks(XWPFTable table, Function<XWPFTableRow, String> binding) {
        List<int[]> blocks = new ArrayList<>();
        List<XWPFTableRow> rows = table.getRows();
        int blockStart = -1;
        String currentTableName = null;

        for (int r = 0; r < rows.size(); r++) {
            String rowTableName = binding.apply(rows.get(r));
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
            collectDataTableNames(cell, names);
        }
        return names.size() == 1 ? names.iterator().next() : null;
    }

    /** The non-"document" table names in a cell's paragraphs and in every table nested in the cell. */
    private void collectDataTableNames(XWPFTableCell cell, Set<String> names) {
        for (XWPFParagraph p : cell.getParagraphs()) {
            String text = p.getText();
            if (text == null) {
                continue;
            }
            Matcher m = tokenPattern.matcher(text);
            while (m.find()) {
                if ("document".equals(m.group(1))) {
                    continue;
                }
                // a relation token binds its row to the relation's root table; one that is not a registered
                // relation of that table is plain text and binds nothing
                if (m.group(2) == null || relationRegistry.find(m.group(1), m.group(2)).isPresent()) {
                    names.add(m.group(1));
                }
            }
        }
        for (XWPFTable nested : cell.getTables()) {
            for (XWPFTableRow nestedRow : nested.getRows()) {
                for (XWPFTableCell nestedCell : nestedRow.getTableCells()) {
                    collectDataTableNames(nestedCell, names);
                }
            }
        }
    }

    /**
     * The single relation of {@code parentTable} that this nested-table row names ({@code {{orders.items.field}}}), or
     * null when it names none or more than one. Flat tokens of the parent table do not bind (they show the parent's
     * value in every child row); tokens of other tables or of relations of other tables bind nothing.
     */
    private String soleRelationInRow(XWPFTableRow row, String parentTable) {
        Set<String> relations = new LinkedHashSet<>();
        for (XWPFTableCell cell : row.getTableCells()) {
            for (XWPFParagraph p : cell.getParagraphs()) {
                String text = p.getText();
                if (text == null) {
                    continue;
                }
                Matcher m = tokenPattern.matcher(text);
                while (m.find()) {
                    if (m.group(2) != null && m.group(1).equalsIgnoreCase(parentTable)
                            && relationRegistry.find(m.group(1), m.group(2)).isPresent()) {
                        relations.add(m.group(2));
                    }
                }
            }
        }
        return relations.size() == 1 ? relations.iterator().next() : null;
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
                blankCell(cell);
            }
        }
    }

    /** Blanks the tokens of a cell and of every table nested in it. */
    private void blankCell(XWPFTableCell cell) {
        for (XWPFParagraph p : cell.getParagraphs()) {
            WordRunTextUtil.replaceAllTokens(p, tokenPattern, matcher -> "");
        }
        for (XWPFTable nested : cell.getTables()) {
            for (XWPFTableRow nestedRow : nested.getRows()) {
                for (XWPFTableCell nestedCell : nestedRow.getTableCells()) {
                    blankCell(nestedCell);
                }
            }
        }
    }

    /**
     * Clones the row at {@code sourceIndex} into a new row inserted at {@code insertPos}, from the source row's own
     * XML: everything the template designer put in the row (cell and row properties, merges, paragraphs, runs,
     * pictures, hyperlinks, nested tables) is kept exactly. {@code insertNewTableRow} keeps POI's row list in step
     * with the XML; the new row's wrapper does not know the copied cells, which is why the caller reopens the
     * document before filling.
     * @param table The Word table containing the row to clone.
     * @param sourceIndex The index of the row to clone.
     * @param insertPos The index at which to insert the cloned row.
     */
    private void cloneRow(XWPFTable table, int sourceIndex, int insertPos) {
        XWPFTableRow sourceRow = table.getRow(sourceIndex);
        XWPFTableRow shell = table.insertNewTableRow(insertPos);
        shell.getCtRow().set(sourceRow.getCtRow());
    }

    /**
     * After rows were cloned, makes the ids that must be unique in a document unique again: drawing ids
     * ({@code wp:docPr}) and bookmark ids (a copied bookmark also gets its own name). The first occurrence keeps its id.
     */
    private void ensureUniqueIds(XWPFDocument doc) {
        XmlObject body = doc.getDocument().getBody();

        long nextDrawingId = 1;
        List<XmlObject> drawings = new ArrayList<>();
        for (XmlObject docPr : body.selectPath("declare namespace wp='" + DRAWING_NS + "' .//wp:docPr")) {
            drawings.add(docPr);
            nextDrawingId = Math.max(nextDrawingId, attributeAsLong(docPr, "id") + 1);
        }
        Set<Long> usedDrawingIds = new HashSet<>();
        for (XmlObject docPr : drawings) {
            long id = attributeAsLong(docPr, "id");
            if (!usedDrawingIds.add(id)) {
                id = nextDrawingId++;
                usedDrawingIds.add(id);
                try (XmlCursor cursor = docPr.newCursor()) {
                    cursor.setAttributeText(new javax.xml.namespace.QName("id"), Long.toString(id));
                }
            }
        }

        Set<java.math.BigInteger> usedBookmarkIds = new HashSet<>();
        Set<String> usedBookmarkNames = new HashSet<>();
        java.math.BigInteger nextBookmarkId = java.math.BigInteger.ONE;
        List<CTBookmark> starts = new ArrayList<>();
        for (XmlObject start : body.selectPath("declare namespace w='" + WORD_NS + "' .//w:bookmarkStart")) {
            starts.add((CTBookmark) start);
            nextBookmarkId = nextBookmarkId.max(((CTBookmark) start).getId().add(java.math.BigInteger.ONE));
        }
        // a copy's end must follow its copy's start: pair them in document order per original id
        Map<java.math.BigInteger, java.util.ArrayDeque<java.math.BigInteger>> newIdsByOriginal = new HashMap<>();
        for (CTBookmark start : starts) {
            java.math.BigInteger original = start.getId();
            java.math.BigInteger id = original;
            if (!usedBookmarkIds.add(id)) {
                id = nextBookmarkId;
                nextBookmarkId = nextBookmarkId.add(java.math.BigInteger.ONE);
                usedBookmarkIds.add(id);
                start.setId(id);
            }
            if (!usedBookmarkNames.add(start.getName())) {
                String name = start.getName() + "_" + id;
                while (!usedBookmarkNames.add(name)) {
                    name = name + "_";
                }
                start.setName(name);
            }
            newIdsByOriginal.computeIfAbsent(original, k -> new java.util.ArrayDeque<>()).add(id);
        }
        for (XmlObject end : body.selectPath("declare namespace w='" + WORD_NS + "' .//w:bookmarkEnd")) {
            CTMarkupRange range = (CTMarkupRange) end;
            java.util.ArrayDeque<java.math.BigInteger> ids = newIdsByOriginal.get(range.getId());
            if (ids != null && !ids.isEmpty()) {
                range.setId(ids.poll());
            }
        }
    }

    private long attributeAsLong(XmlObject element, String attribute) {
        try (XmlCursor cursor = element.newCursor()) {
            String value = cursor.getAttributeText(new javax.xml.namespace.QName(attribute));
            return value == null ? 0 : Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---------- Value filling ----------

    /**
     * Fills the content of the given Word table with data from the document context.
     * @param tableIndex The index of the table among the document's top-level tables.
     * @param table The Word table to fill.
     * @param context The document context containing the data to fill the template with.
     * @param resolver Resolves a token against the context for a parent/child row scope.
     * @param blocks The final coordinates of the table's repeating blocks.
     * @param childBlocks The final coordinates of the child blocks of its nested tables.
     */
    private void fillTable(int tableIndex, XWPFTable table, DocumentContext context, TokenResolver resolver,
            List<RenderedBlock> blocks, Map<NestedKey, List<RenderedBlock>> childBlocks, Set<XWPFParagraph> filled) {
        List<XWPFTableRow> rows = table.getRows();

        for (RenderedBlock block : blocks) {
            for (int r = block.startRow(); r <= block.endRow(); r++) {
                // every record occupies `height` consecutive physical rows
                int dataRowIndex = (r - block.startRow()) / block.height();
                final int rowIndex = r;
                List<XWPFTableCell> cells = rows.get(r).getTableCells();
                for (int c = 0; c < cells.size(); c++) {
                    final int cellIndex = c;
                    fillBlockCell(cells.get(c), context, resolver, dataRowIndex,
                            nested -> childBlocks.getOrDefault(new NestedKey(tableIndex, rowIndex, cellIndex, nested),
                                    List.of()),
                            filled);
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
                    fillParagraph(p, context, resolver, Scope.DOCUMENT);
                    filled.add(p);
                }
            }
        }
    }

    /**
     * Fills a block row's cell for the parent record the row holds: its paragraphs, and every table nested in it. A
     * nested table's child-block rows are filled for their own child of that parent; its other rows show the parent.
     *
     * @param childBlocksOf the child blocks of the n-th nested table of this cell
     */
    private void fillBlockCell(XWPFTableCell cell, DocumentContext context, TokenResolver resolver, int parentIndex,
            java.util.function.IntFunction<List<RenderedBlock>> childBlocksOf, Set<XWPFParagraph> filled) {
        for (XWPFParagraph p : cell.getParagraphs()) {
            fillParagraph(p, context, resolver, Scope.parent(parentIndex));
            filled.add(p);
        }
        List<XWPFTable> nestedTables = cell.getTables();
        for (int n = 0; n < nestedTables.size(); n++) {
            List<RenderedBlock> blocks = childBlocksOf.apply(n);
            List<XWPFTableRow> nestedRows = nestedTables.get(n).getRows();
            for (int nr = 0; nr < nestedRows.size(); nr++) {
                Scope scope = Scope.parent(parentIndex);
                for (RenderedBlock block : blocks) {
                    if (nr >= block.startRow() && nr <= block.endRow()) {
                        scope = Scope.child(parentIndex, (nr - block.startRow()) / block.height());
                    }
                }
                for (XWPFTableCell nestedCell : nestedRows.get(nr).getTableCells()) {
                    fillCellContents(nestedCell, context, resolver, scope, filled);
                }
            }
        }
    }

    /** Fills a cell and every table nested in it with one scope (no blocks below this level). */
    private void fillCellContents(XWPFTableCell cell, DocumentContext context, TokenResolver resolver, Scope scope,
            Set<XWPFParagraph> filled) {
        for (XWPFParagraph p : cell.getParagraphs()) {
            fillParagraph(p, context, resolver, scope);
            filled.add(p);
        }
        for (XWPFTable nested : cell.getTables()) {
            for (XWPFTableRow nestedRow : nested.getRows()) {
                for (XWPFTableCell nestedCell : nestedRow.getTableCells()) {
                    fillCellContents(nestedCell, context, resolver, scope, filled);
                }
            }
        }
    }

    /**
     * Fills the content of the given Word paragraph with data from the document context.
     * <p>
     * A flat token resolves exactly as before. A relation token that is not a registered relation of its table, or is
     * written for the {@code document} namespace, is left as it is.
     * @param paragraph The Word paragraph to fill.
     * @param context The document context containing the data to fill the template with.
     * @param resolver Resolves a token for the parent/child row {@code scope}.
     * @param scope The row being rendered; {@link Scope#DOCUMENT} outside any block (row 0 semantics).
     */
    private void fillParagraph(XWPFParagraph paragraph, DocumentContext context, TokenResolver resolver,
            Scope scope) {
        String text = paragraph.getText();
        if (text == null || !text.contains("{{")) {
            return;
        }

        WordRunTextUtil.replaceAllTokens(paragraph, tokenPattern, matcher -> {
            String root = matcher.group(1);
            String relation = matcher.group(2);
            String field = matcher.group(3);
            if ("document".equals(root)) {
                return relation == null ? resolveDocumentField(field, context) : matcher.group();
            }
            String reference = relation == null ? root + "." + field : root + "." + relation + "." + field;
            TokenReference parsed = TokenReference.parse(reference).orElse(null);
            if (parsed == null || !resolver.supports(parsed)) {
                return matcher.group();
            }
            Object value = resolver.value(parsed, scope);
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