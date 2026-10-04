package com.almanara.edms.document.engine.renderer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;

import com.almanara.edms.document.engine.dto.ChildRows;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer.LayoutIssue;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateBlock;
import com.almanara.edms.document.engine.token.TokenReference;
import com.almanara.edms.document.engine.token.TokenResolver.Scope;

/**
 * Plans the rows of Excel master/detail blocks, before any row of the workbook is touched.
 * <p>
 * <b>Layout</b> (template only, no data): a template row of a repeating block whose scalar tokens name relation paths
 * of the block's table ({@code {{orders.items.productName}}} in an {@code orders} block) is a <i>detail row</i>; its
 * <i>path</i> is the deepest path it names ({@code items}, or {@code items.lines} for a row that also names
 * {@code {{orders.items.lines.text}}}), and every other path it names must lead to it (an ancestor's fields show that
 * ancestor). Every other row of the block is a <i>master row</i>. Paths are registered relation chains, so they are at
 * most {@code RelationRegistry.MAX_DEPTH} deep.
 * <p>
 * Contiguous rows whose paths share the relation at a depth form a <i>run</i> that repeats once per child of the row
 * above it ({@code max(children, 1)}: a row without children keeps one copy, whose tokens of that level and below
 * resolve blank); inside a run, rows of a deeper relation form nested runs the same way, and rows ending at the run's
 * depth show once per child. Master rows appear once per record. Anything else a relation token could mean is an
 * explicit error, never a silent guess: a scalar relation token outside a block of its table, a row naming paths of two
 * branches, a relation reference in a formula, a formula over a detail-row field, a merge across rows of different
 * paths. A path that is not a registered relation is not a relation token: it stays literal text.
 * <p>
 * <b>Plan</b>: the final rows of one block, each with the template row it copies and the row it shows (its
 * {@link Scope}: the record, then the child at each level of its path). The row count is computed first, from the
 * fetched child rows alone, so the row limits are checked before the plan is built.
 */
final class ExcelBlockPlanner {

    private ExcelBlockPlanner() {
    }

    /** The layout of a template: the detail layout of every block that has detail rows, and every problem found. */
    record Layout(Map<ExcelTemplateBlock, Detail> details, List<LayoutIssue> issues) {

        /** The detail layout of a block with detail rows, else null. */
        Detail detail(ExcelTemplateBlock block) {
            return details.get(block);
        }
    }

    /**
     * The detail layout of one block: the relation path of each template row (empty for a master row) and the rows as
     * {@link Segment}s, built once per template so counting and planning never rescan the template rows.
     */
    record Detail(List<List<String>> paths, List<Segment> segments) {

        static Detail of(List<List<String>> paths) {
            return new Detail(paths, ExcelBlockPlanner.segments(paths, 0, paths.size() - 1, 0));
        }
    }

    /** A template row of a block, or a run of rows that repeats once per child along one relation. */
    sealed interface Segment permits RowSegment, RunSegment {
    }

    /** A template row shown once per row of the level it belongs to. */
    record RowSegment(int offset) implements Segment {
    }

    /**
     * {@code rows} contiguous template rows repeating once per child along {@code relation}; {@code flat} when none of
     * them goes deeper, so the run's size is known from the child count alone.
     */
    record RunSegment(String relation, int rows, boolean flat, List<Segment> segments) implements Segment {
    }

    /** The segments of template rows {@code from..to}, whose paths all share their first {@code depth} relations. */
    private static List<Segment> segments(List<List<String>> paths, int from, int to, int depth) {
        List<Segment> segments = new ArrayList<>();
        int offset = from;
        while (offset <= to) {
            List<String> path = paths.get(offset);
            if (path.size() == depth) {
                segments.add(new RowSegment(offset));
                offset++;
                continue;
            }
            String relation = path.get(depth);
            int end = offset;
            while (end + 1 <= to && paths.get(end + 1).size() > depth && relation.equals(paths.get(end + 1).get(depth))) {
                end++;
            }
            List<Segment> inner = segments(paths, offset, end, depth + 1);
            segments.add(new RunSegment(relation, end - offset + 1,
                    inner.stream().allMatch(RowSegment.class::isInstance), List.copyOf(inner)));
            offset = end + 1;
        }
        return segments;
    }

    /** Reads the layout of every block of the workbook (template coordinates, before any expansion). */
    static Layout analyze(Workbook workbook, List<ExcelTemplateBlock> blocks, RelationRegistry registry) {
        List<LayoutIssue> issues = new ArrayList<>();
        Map<ExcelTemplateBlock, Detail> details = new HashMap<>();
        for (Sheet sheet : workbook) {
            String sheetName = sheet.getSheetName();
            List<ExcelTemplateBlock> sheetBlocks = blocks.stream().filter(b -> sheetName.equals(b.sheet())).toList();
            Map<ExcelTemplateBlock, BlockRows> rowsByBlock = new HashMap<>();
            sheetBlocks.forEach(block -> rowsByBlock.put(block, new BlockRows(block)));
            List<FormulaField> formulaFields = new ArrayList<>();

            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (cell.getCellType() != CellType.STRING) {
                        continue;
                    }
                    String text = cell.getStringCellValue();
                    if (text == null || !text.contains("{{")) {
                        continue;
                    }
                    String location = sheetName + "!" + cell.getAddress();
                    ExcelTemplateBlock block = blockAt(sheetBlocks, cell.getRowIndex());
                    String expression = ExcelTokenGrammar.formulaExpression(text);
                    if (expression != null) {
                        for (String reference : ExcelTokenGrammar.formulaReferences(expression)) {
                            Optional<TokenReference> parsed = TokenReference.parse(reference);
                            if (parsed.isPresent() && !parsed.get().isFlat()) {
                                issues.add(new LayoutIssue(sheetName, location, "@" + reference,
                                        "Relation references in formulas are not supported yet: @" + reference
                                                + " at " + location + "."));
                            } else if (parsed.isPresent()) {
                                formulaFields.add(new FormulaField(location, reference, parsed.get()));
                            }
                        }
                        continue;
                    }
                    for (ExcelTokenGrammar.Token token : ExcelTokenGrammar.scan(text)) {
                        if (token.kind() == ExcelTokenGrammar.Kind.RUNTIME) {
                            continue;
                        }
                        TokenReference reference = TokenReference.parse(token.reference()).orElse(null);
                        if (reference == null) {
                            continue;
                        }
                        boolean ownTable = block != null && normalize(block.table()).equals(reference.root());
                        if (reference.isFlat()) {
                            if (token.kind() == ExcelTokenGrammar.Kind.SCALAR && ownTable) {
                                rowsByBlock.get(block).flatFields(cell.getRowIndex()).add(reference.field());
                            }
                            continue;
                        }
                        if ("document".equals(reference.root())
                                || registry.resolvePath(reference.root(), reference.relationPath()).isEmpty()) {
                            continue; // not a relation: literal text (the analyzer reports it)
                        }
                        if (token.kind() != ExcelTokenGrammar.Kind.SCALAR) {
                            continue; // sum:/collection: of a relation may appear anywhere
                        }
                        if (block == null) {
                            issues.add(new LayoutIssue(sheetName, location, token.raw(),
                                    "Relation field " + token.raw() + " at " + location
                                            + " must be in a detail row of a repeating block of table '"
                                            + reference.root() + "'."));
                        } else if (!ownTable) {
                            issues.add(new LayoutIssue(sheetName, location, token.raw(),
                                    "Relation field " + token.raw() + " at " + location + " belongs to table '"
                                            + reference.root() + "' but its row is in a repeating block of table '"
                                            + block.table() + "'."));
                        } else {
                            rowsByBlock.get(block).paths(cell.getRowIndex()).add(reference.relationPath());
                        }
                    }
                }
            }

            for (ExcelTemplateBlock block : sheetBlocks) {
                Detail detail = rowsByBlock.get(block).detail(sheetName, issues);
                if (detail != null) {
                    details.put(block, detail);
                    checkMerges(sheet, block, detail.paths(), issues);
                }
            }
            for (FormulaField formulaField : formulaFields) {
                checkFormulaField(sheetName, formulaField, sheetBlocks, rowsByBlock, details, issues);
            }
        }
        return new Layout(details, List.copyOf(issues));
    }

    /** The scalar tokens of one block's template rows: relation paths and flat fields of the block's table. */
    private static final class BlockRows {
        private final ExcelTemplateBlock block;
        // by template row; only rows holding such tokens have an entry
        private final Map<Integer, Set<List<String>>> paths = new HashMap<>();
        private final Map<Integer, Set<String>> flatFields = new HashMap<>();

        BlockRows(ExcelTemplateBlock block) {
            this.block = block;
        }

        Set<List<String>> paths(int row) {
            return paths.computeIfAbsent(row, r -> new LinkedHashSet<>());
        }

        Set<String> flatFields(int row) {
            return flatFields.computeIfAbsent(row, r -> new LinkedHashSet<>());
        }

        boolean hasFlatField(int row, String field) {
            Set<String> fields = flatFields.get(row);
            return fields != null && fields.contains(field);
        }

        /**
         * The detail layout, or null when the block has no detail row. A row's path is the deepest path it names;
         * a row naming a path that does not lead to it (two branches) is reported.
         */
        Detail detail(String sheetName, List<LayoutIssue> issues) {
            if (paths.isEmpty()) {
                return null;
            }
            List<List<String>> rowPaths = new ArrayList<>(
                    Collections.nCopies(block.endRow() - block.startRow() + 1, List.<String>of()));
            Map<List<String>, List<String>> canonical = new HashMap<>(); // one instance per distinct path
            for (Map.Entry<Integer, Set<List<String>>> row : paths.entrySet()) {
                Set<List<String>> named = row.getValue();
                List<String> deepest = named.stream().max(Comparator.comparingInt(List::size)).orElseThrow();
                if (named.stream().anyMatch(path -> !deepest.subList(0, path.size()).equals(path))) {
                    String location = sheetName + "!" + (row.getKey() + 1);
                    issues.add(new LayoutIssue(sheetName, location, null, "Row " + location + " of the repeating"
                            + " block of table '" + block.table() + "' names more than one relation "
                            + named.stream().map(path -> String.join(".", path)).toList()
                            + "; a detail row repeats for exactly one relation path."));
                    continue;
                }
                rowPaths.set(row.getKey() - block.startRow(), canonical.computeIfAbsent(deepest, path -> path));
            }
            return rowPaths.stream().allMatch(List::isEmpty) ? null : Detail.of(List.copyOf(rowPaths));
        }
    }

    /** A flat {@code @table.field} reference of a formula token. */
    private record FormulaField(String location, String raw, TokenReference reference) {
    }

    /**
     * The rows of a merge inside a block with detail rows must all have the same path (master rows, or the rows of one
     * run at its own depth): repeated, it then stays one rectangle per copy. A merge across rows of different paths
     * would have to stretch over a varying number of rows, which is not supported yet.
     */
    private static void checkMerges(Sheet sheet, ExcelTemplateBlock block, List<List<String>> paths,
            List<LayoutIssue> issues) {
        for (CellRangeAddress merge : sheet.getMergedRegions()) {
            if (merge.getFirstRow() < block.startRow() || merge.getLastRow() > block.endRow()
                    || merge.getFirstRow() == merge.getLastRow()) {
                continue;
            }
            List<String> first = paths.get(merge.getFirstRow() - block.startRow());
            for (int r = merge.getFirstRow() + 1; r <= merge.getLastRow(); r++) {
                if (!first.equals(paths.get(r - block.startRow()))) {
                    String location = sheet.getSheetName() + "!" + merge.formatAsString();
                    issues.add(new LayoutIssue(sheet.getSheetName(), location, null, "Merged region " + location
                            + " crosses the boundary between master and detail rows of the repeating block of"
                            + " table '" + block.table() + "'; merges stretching over detail rows are not"
                            + " supported yet."));
                    break;
                }
            }
        }
    }

    /**
     * A flat {@code @table.field} over a field that sits in a detail row would repeat the record's value once per
     * child and count it as often: refused. (The other formula reference rules are the renderer's, unchanged.)
     */
    private static void checkFormulaField(String sheetName, FormulaField formulaField,
            List<ExcelTemplateBlock> sheetBlocks, Map<ExcelTemplateBlock, BlockRows> rowsByBlock,
            Map<ExcelTemplateBlock, Detail> details, List<LayoutIssue> issues) {
        List<ExcelTemplateBlock> matches = sheetBlocks.stream()
                .filter(b -> normalize(b.table()).equals(formulaField.reference().root())).toList();
        if (matches.size() != 1) {
            return;
        }
        ExcelTemplateBlock block = matches.get(0);
        Detail detail = details.get(block);
        if (detail == null) {
            return;
        }
        BlockRows rows = rowsByBlock.get(block);
        for (int offset = 0; offset < detail.paths().size(); offset++) {
            List<String> path = detail.paths().get(offset);
            if (!path.isEmpty() && rows.hasFlatField(block.startRow() + offset, formulaField.reference().field())) {
                issues.add(new LayoutIssue(sheetName, formulaField.location(), "@" + formulaField.raw(),
                        "Formula reference @" + formulaField.raw() + " at " + formulaField.location()
                                + " refers to a field in a detail row of table '" + block.table()
                                + "', which repeats once per " + String.join(".", path) + " row and would be counted as"
                                + " often; refer to a master-row field instead."));
                return;
            }
        }
    }

    // ---------------------------------------------------------------- plan

    /**
     * The rows a block with detail rows expands to: per record, each master row once and each run
     * {@code max(children, 1)} times, recursively. Computed from the fetched child rows without building anything,
     * so the row limits are checked first; a run that goes no deeper is counted from its child count alone.
     */
    static long countRows(Detail detail, List<Map<String, Object>> records) {
        long total = 0;
        for (Map<String, Object> record : records) {
            total += count(detail.segments(), record);
        }
        return total;
    }

    private static long count(List<Segment> segments, Map<String, Object> row) {
        long total = 0;
        for (Segment segment : segments) {
            if (segment instanceof RunSegment run) {
                List<Map<String, Object>> children = ChildRows.of(row, run.relation()).rows();
                if (run.flat()) {
                    total += (long) Math.max(children.size(), 1) * run.rows();
                } else if (children.isEmpty()) {
                    total += count(run.segments(), null); // one blank copy, blank below it too
                } else {
                    for (Map<String, Object> child : children) {
                        total += count(run.segments(), child);
                    }
                }
            } else {
                total++;
            }
        }
        return total;
    }

    /** The plan of {@code rows} (from {@link #countRows}) rows, in final order. */
    static Plan plan(Detail detail, List<Map<String, Object>> records, int rows) {
        Plan plan = new Plan(records.size(), rows);
        int[] indices = new int[Plan.STRIDE];
        for (int record = 0; record < records.size(); record++) {
            indices[0] = record;
            fill(plan, detail.segments(), records.get(record), indices, 0);
        }
        if (plan.filled != rows) {
            throw new IllegalStateException("Planned " + plan.filled + " rows, expected " + rows + ".");
        }
        return plan;
    }

    /** Adds the rows of {@code segments} for {@code row}, the row at {@code indices[0..depth]} (null: none). */
    private static void fill(Plan plan, List<Segment> segments, Map<String, Object> row, int[] indices, int depth) {
        for (Segment segment : segments) {
            if (segment instanceof RunSegment run) {
                List<Map<String, Object>> children = ChildRows.of(row, run.relation()).rows();
                // no children: one copy whose index points at no row, so its tokens (and deeper ones) resolve blank
                int copies = Math.max(children.size(), 1);
                for (int child = 0; child < copies; child++) {
                    indices[depth + 1] = child;
                    fill(plan, run.segments(), children.isEmpty() ? null : children.get(child), indices, depth + 1);
                }
            } else {
                plan.add(((RowSegment) segment).offset(), indices, depth);
            }
        }
    }

    /**
     * The final rows of a block: for row {@code i} of the block, the template row offset it copies and the row it
     * shows, as one index per level (the record, then the child at each level of its path).
     */
    static final class Plan {

        /** Index slots per row: the record and one per relation level. */
        static final int STRIDE = RelationRegistry.MAX_DEPTH + 1;

        private final int records;
        private final int[] sources;
        private final int[] depths;
        private final int[] indices;
        private final Scope[] scopes; // built on first use, one per row
        private int filled;

        private Plan(int records, int rows) {
            this.records = records;
            this.sources = new int[rows];
            this.depths = new int[rows];
            this.indices = new int[rows * STRIDE];
            this.scopes = new Scope[rows];
        }

        private void add(int source, int[] rowIndices, int depth) {
            sources[filled] = source;
            depths[filled] = depth;
            System.arraycopy(rowIndices, 0, indices, filled * STRIDE, depth + 1);
            filled++;
        }

        int records() {
            return records;
        }

        int size() {
            return sources.length;
        }

        int source(int i) {
            return sources[i];
        }

        /** The record row {@code i} shows. */
        int parent(int i) {
            return indices[i * STRIDE];
        }

        Scope scope(int i) {
            Scope scope = scopes[i];
            if (scope == null) {
                List<Integer> levels = new ArrayList<>(depths[i] + 1);
                for (int level = 0; level <= depths[i]; level++) {
                    levels.add(indices[i * STRIDE + level]);
                }
                scope = new Scope(levels);
                scopes[i] = scope;
            }
            return scope;
        }

        /** True when the plan is the template rows themselves (one record, no run repeated). */
        boolean isTemplate() {
            for (int i = 0; i < sources.length; i++) {
                if (sources[i] != i) {
                    return false;
                }
            }
            return true;
        }
    }

    private static ExcelTemplateBlock blockAt(List<ExcelTemplateBlock> sheetBlocks, int row) {
        for (ExcelTemplateBlock block : sheetBlocks) {
            if (row >= block.startRow() && row <= block.endRow()) {
                return block;
            }
        }
        return null;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
