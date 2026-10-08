package com.almanara.edms.document.engine.renderer;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.MissingTemplateDataException;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.token.TokenReference;
import com.almanara.edms.document.engine.token.SelectedDataGuard;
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
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTDecimalNumber;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTc;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTVMerge;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STMerge;
import org.springframework.beans.factory.annotation.Value;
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
 * <li>A row of a repeating block whose own paragraphs name a relation of the block's table
 * ({@code {{orders.items.productName}}}), and no other relation, is a detail row: each contiguous run of detail
 * rows of one relation repeats once per child of the record it belongs to ({@code max(children, 1)}), the block's
 * other rows once per record. A table nested in a detail row is filled for that child but not expanded.</li>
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
    private RelationRegistry relationRegistry = RelationRegistry.standard();

    /**
     * {@code {{table.field}}} and {@code {{table.relation(.relation)*.field}}} for registered relations (groups 1, 2 =
     * the dotted relation path, 3).
     */
    private Pattern tokenPattern = relationRegistry.tokenPattern();

    /** Replaces the relation allowlist (tests); the token pattern follows it. */
    void useRelationRegistry(RelationRegistry registry) {
        this.relationRegistry = registry;
        this.tokenPattern = registry.tokenPattern();
    }

    /** Default for {@code app.document.max-rendered-rows}. */
    public static final int DEFAULT_MAX_RENDERED_ROWS = RenderedRowBudget.DEFAULT_MAX_RENDERED_ROWS;

    /** Most table rows the repeating blocks of one document (flat, master/detail, nested) may expand into. */
    @Value("${app.document.max-rendered-rows:50000}")
    private int maxRenderedRows = DEFAULT_MAX_RENDERED_ROWS;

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
        return renderBytes(template.content(), context, true);
    }

    /** Renders directly from bytes — used for real generation and for preview. */
    /*
     * @param templateBytes The bytes of the template file.
     * @param context The document context containing the data to fill the template with.
     * @return The rendered Word document as a byte array.
     * @throws IOException If there is an error reading the Word file.
     */
    public byte[] renderBytes(byte[] templateBytes, DocumentContext context) {
        return renderBytes(templateBytes, context, false);
    }

    /**
     * @param strict generation: a token of a selected table must read a field or relation its selection includes
     *               ({@link SelectedDataGuard}), else {@link MissingTemplateDataException}; previews render leniently
     */
    private byte[] renderBytes(byte[] templateBytes, DocumentContext context, boolean strict) {
        if (templateBytes == null || templateBytes.length == 0) {
            throw new IllegalArgumentException("Word template is empty.");
        }
        if (context == null) {
            throw new IllegalArgumentException("Document context cannot be null.");
        }
        try {
            return renderDocument(templateBytes, context, strict);
        } catch (StackOverflowError | OutOfMemoryError e) {
            // A template that is too deeply nested or too large for this JVM fails the same way every time.
            throw new TemplateResourceLimitException("Word template is too large or too complex to render.", e);
        }
    }

    private byte[] renderDocument(byte[] templateBytes, DocumentContext context, boolean strict) {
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
                if (strict) {
                    requireSelectedData(doc, context, resolver);
                }

                // 1) Expand repeating table blocks BEFORE filling values — row
                // counts change row indices, same two-pass approach as
                // ExcelTemplateRenderer. The blocks are kept per top-level table, by index.
                List<List<RenderedBlock>> blocksByTable = new ArrayList<>();
                // every row any block expands to counts against one cap, reserved before it is cloned
                RenderedRowBudget budget = new RenderedRowBudget(maxRenderedRows,
                        "Word template expands to too many table rows");
                for (XWPFTable table : doc.getTables()) {
                    blocksByTable.add(expandRepeatingBlocks(table, tableMap, budget));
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
                if (expandChildBlocks(doc, blocksByTable, tableMap, childBlocks, budget)) {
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
     * @param budget The rows this document's blocks may still expand to (updated).
     */
    private List<RenderedBlock> expandRepeatingBlocks(XWPFTable table, Map<String, TableData> tableMap,
            RenderedRowBudget budget) {
        Function<String, List<Map<String, Object>>> rowsOf = name -> {
            TableData data = tableMap.get(name.toLowerCase());
            return (data == null || data.rows() == null) ? List.of() : data.rows();
        };
        return expandBlocks(table, this::soleDataTableNameInRow, name -> rowsOf.apply(name).size(), true, rowsOf,
                budget);
    }

    /**
     * Expands the blocks of a table: a block is a run of rows with the same binding (see {@link #detectBlocks}) and
     * becomes {@code max(records, 1)} copies of its rows.
     *
     * @param binding        the binding of a row (a data table, or a relation), or null for a row outside any block
     * @param recordCount    how many records the binding has
     * @param blankWhenEmpty whether a block with no records has its tokens blanked (top-level blocks); a child block
     *                       keeps its tokens and resolves them to empty, so parent fields in its row still show
     * @param recordRows     the records of a binding, for a top-level table whose blocks may hold detail rows; null for
     *                       a nested table (child blocks have no detail rows)
     * @param budget         the rows this document's blocks may still expand to (updated)
     */
    private List<RenderedBlock> expandBlocks(XWPFTable table, Function<XWPFTableRow, String> binding,
            ToIntFunction<String> recordCount, boolean blankWhenEmpty,
            Function<String, List<Map<String, Object>>> recordRows, RenderedRowBudget budget) {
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

            int height = endRow - startRow + 1;

            if (recordRows != null) {
                List<List<String>> detailPaths = new ArrayList<>(height);
                for (int r = startRow; r <= endRow; r++) {
                    detailPaths.add(detailPathOf(table.getRow(r), bound));
                }
                List<Map<String, Object>> records = recordRows.apply(bound);
                if (!records.isEmpty() && detailPaths.stream().anyMatch(path -> !path.isEmpty())) {
                    List<RowSlot> slots = expandMasterDetail(table, startRow, detailPaths, records,
                            budget);
                    rendered.add(new RenderedBlock(startRow, height, bound, slots));
                    shift += slots.size() - height;
                    continue;
                }
            }

            int rowCount = recordCount.applyAsInt(bound);
            budget.reserve((long) Math.max(rowCount, 1) * height); // before any row of the block is cloned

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
            List<RowSlot> slots = new ArrayList<>(records * height);
            for (int i = 0; i < records * height; i++) {
                slots.add(RowSlot.of(i / height));
            }
            rendered.add(new RenderedBlock(startRow, height, bound, slots));
            shift += (records - 1) * height;
        }
        return rendered;
    }

    /**
     * Expands a top-level block that holds detail rows: for each record, its rows in template order, each run of
     * contiguous detail rows of one relation repeated {@code max(children of that record, 1)} times, and inside a run,
     * each run of rows of a deeper relation of that child repeated once per grandchild, and so on down the path. The
     * planned rows are counted against {@code app.document.max-rendered-rows} while planning, before anything is
     * cloned.
     * <p>
     * The block is rebuilt from copies of its template rows taken before any change, inserted after the template rows,
     * which are then removed. A plan equal to the template (one record, at most one child per run) changes nothing.
     *
     * @param detailPaths per template row, its detail relation path (empty for a master row)
     * @return the final row slots of the block
     */
    private List<RowSlot> expandMasterDetail(XWPFTable table, int startRow, List<List<String>> detailPaths,
            List<Map<String, Object>> records, RenderedRowBudget budget) {
        int height = detailPaths.size();
        List<PlannedRow> plan = new ArrayList<>();
        for (int record = 0; record < records.size(); record++) {
            planRows(detailPaths, 0, height - 1, 0, records.get(record), List.of(record), -1, plan, budget);
        }
        List<RowSlot> slots = plan.stream().map(PlannedRow::slot).toList();
        if (plan.size() == height) {
            return slots; // one record, no run repeated: the template rows are the rendered rows
        }

        CTRow[] templateRows = new CTRow[height];
        List<Map<Integer, CTTc>> templateCells = new ArrayList<>(height);
        for (int offset = 0; offset < height; offset++) {
            templateRows[offset] = (CTRow) table.getRow(startRow + offset).getCtRow().copy();
            templateCells.add(cellsByGridColumn(templateRows[offset]));
        }
        XWPFTableRow next = table.getRow(startRow + height);
        Map<Integer, CTTc> afterCells = next == null ? Map.of() : cellsByGridColumn(next.getCtRow());
        for (int i = 0; i < plan.size(); i++) {
            table.insertNewTableRow(startRow + height + i).getCtRow().set(templateRows[plan.get(i).source()]);
        }
        for (int offset = 0; offset < height; offset++) {
            table.removeRow(startRow);
        }
        repairVerticalMerges(table, startRow, plan, templateCells, afterCells);
        return slots;
    }

    /**
     * One rendered row of a master/detail block: the template row it copies, what it shows, and, when it is the first
     * row of a further copy of a run (the second child onward), the template offset of that run's last row (else -1).
     */
    private record PlannedRow(int source, RowSlot slot, int repeatedRunEnd) {
    }

    /**
     * Plans the template rows {@code from..to}, whose detail paths all start with the {@code depth} relations leading
     * to {@code row}: a row whose path is exactly that long shows {@code row}; a run of rows going one relation deeper
     * repeats once per child of {@code row} along that relation ({@code max(children, 1)}), each copy planned the same
     * way one level down.
     *
     * @param indices        the row's index at each level (record, child, grandchild...)
     * @param repeatedRunEnd the marker of the first planned row (see {@link PlannedRow})
     */
    private void planRows(List<List<String>> paths, int from, int to, int depth, Map<String, Object> row,
            List<Integer> indices, int repeatedRunEnd, List<PlannedRow> plan, RenderedRowBudget budget) {
        int pending = repeatedRunEnd;
        int offset = from;
        while (offset <= to) {
            List<String> path = paths.get(offset);
            if (path.size() == depth) {
                budget.reserve(1);
                plan.add(new PlannedRow(offset, new RowSlot(indices), pending));
                pending = -1;
                offset++;
                continue;
            }
            String relation = path.get(depth);
            int runEnd = offset;
            while (runEnd + 1 <= to && paths.get(runEnd + 1).size() > depth
                    && relation.equals(paths.get(runEnd + 1).get(depth))) {
                runEnd++;
            }
            List<Map<String, Object>> children = ChildRows.of(row, relation).rows();
            int copies = Math.max(children.size(), 1);
            for (int child = 0; child < copies; child++) {
                List<Integer> childIndices = new ArrayList<>(indices);
                childIndices.add(child);
                planRows(paths, offset, runEnd, depth + 1, children.isEmpty() ? null : children.get(child),
                        childIndices, child == 0 ? pending : runEnd, plan, budget);
            }
            pending = -1;
            offset = runEnd + 1;
        }
    }

    /**
     * Keeps vertical merges consistent where expansion put a row next to one it did not follow in the template (the
     * first row of a further copy of a run at any level, the first row of a further record). Rows that keep their
     * template neighbour are left as they are, so a merge inside a run or inside the master rows repeats per copy.
     * <ul>
     * <li>A continue cell under a row without a merge in its column would continue nothing: it restarts.</li>
     * <li>A restart cell in a further copy of a run, whose template merge runs through the rest of the run and past
     * it, continues: the merge spans every copy, as it spans the single template run.</li>
     * </ul>
     * A merge that starts inside a run after its first row and continues past it still joins the last copy only.
     *
     * @param templateCells the cells of each template row by grid column
     * @param afterCells    the cells of the row that followed the block in the template, by grid column
     */
    private static void repairVerticalMerges(XWPFTable table, int startRow, List<PlannedRow> plan,
            List<Map<Integer, CTTc>> templateCells, Map<Integer, CTTc> afterCells) {
        for (int i = 1; i < plan.size(); i++) {
            int offset = plan.get(i).source();
            if (offset == plan.get(i - 1).source() + 1) {
                continue; // the same neighbour as in the template
            }
            int runEnd = plan.get(i).repeatedRunEnd();
            Map<Integer, CTTc> above = cellsByGridColumn(table.getRow(startRow + i - 1).getCtRow());
            for (Map.Entry<Integer, CTTc> cell : cellsByGridColumn(table.getRow(startRow + i).getCtRow()).entrySet()) {
                STMerge.Enum merge = verticalMerge(cell.getValue());
                if (merge == STMerge.CONTINUE && verticalMerge(above.get(cell.getKey())) == null) {
                    cell.getValue().getTcPr().getVMerge().setVal(STMerge.RESTART);
                } else if (merge == STMerge.RESTART && runEnd >= 0
                        && mergeContinuesPastRun(offset, runEnd, cell.getKey(), templateCells, afterCells)) {
                    cell.getValue().getTcPr().getVMerge().setVal(STMerge.CONTINUE);
                }
            }
        }
    }

    /** True when the template rows after {@code offset} up to {@code runEnd}, and the row after the run, continue. */
    private static boolean mergeContinuesPastRun(int offset, int runEnd, int column,
            List<Map<Integer, CTTc>> templateCells, Map<Integer, CTTc> afterCells) {
        for (int o = offset + 1; o <= runEnd; o++) {
            if (verticalMerge(templateCells.get(o).get(column)) != STMerge.CONTINUE) {
                return false;
            }
        }
        Map<Integer, CTTc> following = runEnd + 1 < templateCells.size() ? templateCells.get(runEnd + 1) : afterCells;
        return verticalMerge(following.get(column)) == STMerge.CONTINUE;
    }

    /** The cells of a row by the grid column they start at (after any {@code w:gridBefore}, spans counted). */
    private static Map<Integer, CTTc> cellsByGridColumn(CTRow row) {
        Map<Integer, CTTc> cells = new HashMap<>();
        int column = 0;
        if (row.isSetTrPr()) {
            for (CTDecimalNumber before : row.getTrPr().getGridBeforeList()) {
                column += before.getVal().intValue();
            }
        }
        for (CTTc cell : row.getTcList()) {
            cells.put(column, cell);
            column += cell.isSetTcPr() && cell.getTcPr().isSetGridSpan()
                    ? Math.max(cell.getTcPr().getGridSpan().getVal().intValue(), 1) : 1;
        }
        return cells;
    }

    /** RESTART, CONTINUE (also a {@code w:vMerge} without a value), or null when the cell is not merged. */
    private static STMerge.Enum verticalMerge(CTTc cell) {
        if (cell == null || !cell.isSetTcPr() || !cell.getTcPr().isSetVMerge()) {
            return null;
        }
        CTVMerge merge = cell.getTcPr().getVMerge();
        return merge.isSetVal() ? merge.getVal() : STMerge.CONTINUE;
    }

    /**
     * What a physical row of a block shows, as an index per level: the record, then in a detail row of a top-level
     * block the child of that record, and so on down its relation path. In a child block the record is the child.
     */
    private record RowSlot(List<Integer> indices) {
        RowSlot {
            indices = List.copyOf(indices);
        }

        static RowSlot of(int record) {
            return new RowSlot(List.of(record));
        }

        int record() {
            return indices.get(0);
        }

        /** True for a detail row of a top-level block: it shows a child (or deeper) row of its record. */
        boolean isDetail() {
            return indices.size() > 1;
        }

        Scope scope() {
            return new Scope(indices);
        }
    }

    /**
     * A repeating block after expansion: final start row, the template block height, what it is bound to (the data
     * table of a top-level block, the relation of a child block) and one slot per final row.
     */
    private record RenderedBlock(int startRow, int height, String binding, List<RowSlot> slots) {
        int endRow() {
            return startRow + slots.size() - 1;
        }

        boolean grew() {
            return slots.size() > height;
        }

        RowSlot slot(int row) {
            return slots.get(row - startRow);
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
            Map<String, TableData> tableMap, Map<NestedKey, List<RenderedBlock>> childBlocks,
            RenderedRowBudget budget) {
        boolean cloned = false;
        List<XWPFTable> tables = doc.getTables();
        for (int t = 0; t < tables.size(); t++) {
            XWPFTable table = tables.get(t);
            for (RenderedBlock parentBlock : blocksByTable.get(t)) {
                TableData parentData = tableMap.get(parentBlock.binding().toLowerCase());
                for (int r = parentBlock.startRow(); r <= parentBlock.endRow(); r++) {
                    RowSlot slot = parentBlock.slot(r);
                    if (slot.isDetail()) {
                        continue; // a table nested in a detail row is filled for that child, never expanded
                    }
                    int parentIndex = slot.record();
                    Map<String, Object> parentRow = parentData != null && parentData.rows() != null
                            && parentIndex < parentData.rows().size() ? parentData.rows().get(parentIndex) : null;
                    List<XWPFTableCell> cells = table.getRow(r).getTableCells();
                    for (int c = 0; c < cells.size(); c++) {
                        List<XWPFTable> nestedTables = cells.get(c).getTables();
                        for (int n = 0; n < nestedTables.size(); n++) {
                            List<RenderedBlock> blocks = expandBlocks(nestedTables.get(n),
                                    row -> soleRelationInRow(row, parentBlock.binding()),
                                    relation -> ChildRows.of(parentRow, relation).size(), false, null, budget);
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
                // a relation token binds its row to the relation path's root table; one whose path is not a chain of
                // registered relations from that table is plain text and binds nothing
                if (m.group(2) == null || relationPath(m.group(1), m.group(2)) != null) {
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
     * value in every child row); tokens of other tables or of relations of other tables bind nothing. A child block
     * expands one level only: a deeper path ({@code {{orders.items.lines.field}}}) binds its row to its first relation,
     * and resolves within the child row.
     */
    private String soleRelationInRow(XWPFTableRow row, String parentTable) {
        Set<String> relations = new LinkedHashSet<>();
        for (XWPFTableCell cell : row.getTableCells()) {
            Set<List<String>> paths = new LinkedHashSet<>();
            collectRelationPaths(cell.getParagraphs(), parentTable, paths);
            paths.forEach(path -> relations.add(path.get(0)));
        }
        return relations.size() == 1 ? relations.iterator().next() : null;
    }

    /**
     * The relation path of {@code table} that makes this row of a top-level block a detail row, or an empty list for a
     * master row. The path is the deepest one its own cell paragraphs name; every path named anywhere in the row,
     * nested tables included, must lie on it (one chain: {@code items} and {@code items.lines}, never {@code items}
     * and {@code notes}). A row whose relation tokens are only in a nested table (an M1b parent row), or that names
     * paths off one chain, is a master row.
     */
    private List<String> detailPathOf(XWPFTableRow row, String table) {
        Set<List<String>> direct = new LinkedHashSet<>();
        Set<List<String>> all = new LinkedHashSet<>();
        for (XWPFTableCell cell : row.getTableCells()) {
            collectRelationPaths(cell.getParagraphs(), table, direct);
            collectAllRelationPaths(cell, table, all);
        }
        if (direct.isEmpty()) {
            return List.of();
        }
        List<String> deepest = all.stream().max(java.util.Comparator.comparingInt(List::size)).orElseThrow();
        for (List<String> path : all) {
            if (!deepest.subList(0, path.size()).equals(path)) {
                return List.of(); // two branches of the relation tree: ambiguous
            }
        }
        return direct.stream().max(java.util.Comparator.comparingInt(List::size)).orElseThrow();
    }

    private void collectAllRelationPaths(XWPFTableCell cell, String table, Set<List<String>> paths) {
        collectRelationPaths(cell.getParagraphs(), table, paths);
        for (XWPFTable nested : cell.getTables()) {
            for (XWPFTableRow nestedRow : nested.getRows()) {
                for (XWPFTableCell nestedCell : nestedRow.getTableCells()) {
                    collectAllRelationPaths(nestedCell, table, paths);
                }
            }
        }
    }

    /** The relation paths of {@code table} named in the paragraphs ({@code {{table.relation(.relation)*.field}}}). */
    private void collectRelationPaths(List<XWPFParagraph> paragraphs, String table, Set<List<String>> paths) {
        for (XWPFParagraph p : paragraphs) {
            String text = p.getText();
            if (text == null) {
                continue;
            }
            Matcher m = tokenPattern.matcher(text);
            while (m.find()) {
                if (m.group(2) != null && m.group(1).equalsIgnoreCase(table)) {
                    List<String> path = relationPath(m.group(1), m.group(2));
                    if (path != null) {
                        paths.add(path);
                    }
                }
            }
        }
    }

    /** The relation names of a dotted path, when they are a registered chain from {@code root}; else null. */
    private List<String> relationPath(String root, String dottedPath) {
        List<String> path = List.of(dottedPath.split("\\."));
        return relationRegistry.resolvePath(root, path).isPresent() ? path : null;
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
                RowSlot slot = block.slot(r);
                final int rowIndex = r;
                List<XWPFTableCell> cells = rows.get(r).getTableCells();
                for (int c = 0; c < cells.size(); c++) {
                    final int cellIndex = c;
                    fillBlockCell(cells.get(c), context, resolver, slot,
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
     * A detail row's cell, nested tables included, is filled for the row's child.
     *
     * @param childBlocksOf the child blocks of the n-th nested table of this cell
     */
    private void fillBlockCell(XWPFTableCell cell, DocumentContext context, TokenResolver resolver, RowSlot slot,
            java.util.function.IntFunction<List<RenderedBlock>> childBlocksOf, Set<XWPFParagraph> filled) {
        if (slot.isDetail()) {
            fillCellContents(cell, context, resolver, slot.scope(), filled);
            return;
        }
        int parentIndex = slot.record();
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
                        scope = Scope.child(parentIndex, block.slot(nr).record());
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
     * Generation: every token of a selected table in the template, wherever it is, must read a field or relation its
     * selection includes. Checked on the template before any row is expanded (copies repeat the same tokens); the
     * tokens and the registered-relation test are those of {@link #fillParagraph}.
     */
    private void requireSelectedData(XWPFDocument doc, DocumentContext context, TokenResolver resolver) {
        SelectedDataGuard guard = new SelectedDataGuard(context.tables());
        WordParagraphs.forEach(doc, paragraph -> {
            String text = paragraph.getText();
            if (text == null || !text.contains("{{")) {
                return;
            }
            Matcher m = tokenPattern.matcher(text);
            while (m.find()) {
                if ("document".equals(m.group(1))) {
                    continue;
                }
                String reference = m.group(2) == null ? m.group(1) + "." + m.group(3)
                        : m.group(1) + "." + m.group(2) + "." + m.group(3);
                TokenReference parsed = TokenReference.parse(reference).orElse(null);
                if (parsed != null && resolver.supports(parsed)) {
                    guard.require(parsed, m.group(), "the Word template");
                }
            }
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