package com.almanara.edms.document.engine.renderer;

import java.util.ArrayList;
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
 * <b>Layout</b> (template only, no data): a template row of a repeating block whose scalar tokens name a relation of
 * the block's table ({@code {{orders.items.productName}}} in an {@code orders} block) is a <i>detail row</i> of that
 * relation; every other row of the block is a <i>master row</i>. A run of contiguous detail rows of one relation repeats
 * once per child of its record ({@code max(children, 1)}: a record without children keeps one detail row, whose child
 * tokens resolve blank); master rows appear once per record. One relation level is supported. Anything else a relation
 * token could mean is an explicit error, never a silent guess: a scalar relation token outside a detail row of its own
 * block, a row naming two relations, a nested path, a relation reference in a formula, a formula over a detail-row
 * field, a merge across a detail-row boundary. A path that is not a registered relation is not a relation token: it
 * stays literal text.
 * <p>
 * <b>Plan</b>: the final rows of one block, each with the template row it copies and the row it shows (its
 * {@link Scope}). The row count is computed first, so the row limits are checked before the plan is built.
 */
final class ExcelBlockPlanner {

    private ExcelBlockPlanner() {
    }

    /**
     * The layout of a template: per block, the relation each template row is a detail row of (null for a master row;
     * absent for a block without detail rows), and every problem found.
     */
    record Layout(Map<ExcelTemplateBlock, String[]> detailRelations, List<LayoutIssue> issues) {

        /** The detail relation per template row of a block with detail rows, else null. */
        String[] detailRelations(ExcelTemplateBlock block) {
            return detailRelations.get(block);
        }
    }

    /** Reads the layout of every block of the workbook (template coordinates, before any expansion). */
    static Layout analyze(Workbook workbook, List<ExcelTemplateBlock> blocks, RelationRegistry registry) {
        List<LayoutIssue> issues = new ArrayList<>();
        Map<ExcelTemplateBlock, String[]> detailRelations = new HashMap<>();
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
                        if (reference.relationPath().size() > 1) {
                            issues.add(new LayoutIssue(sheetName, location, token.raw(),
                                    "Nested detail rows are not supported in Excel templates yet: " + token.raw()
                                            + " at " + location + " names the relation path '"
                                            + String.join(".", reference.relationPath()) + "'."));
                            continue;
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
                            rowsByBlock.get(block).relations(cell.getRowIndex()).add(reference.relationName());
                        }
                    }
                }
            }

            for (ExcelTemplateBlock block : sheetBlocks) {
                String[] detail = rowsByBlock.get(block).detailRelations(sheetName, issues);
                if (detail != null) {
                    detailRelations.put(block, detail);
                    checkMerges(sheet, block, detail, issues);
                }
            }
            for (FormulaField formulaField : formulaFields) {
                checkFormulaField(sheetName, formulaField, sheetBlocks, rowsByBlock, detailRelations, issues);
            }
        }
        return new Layout(detailRelations, List.copyOf(issues));
    }

    /** The scalar tokens of one block's template rows: relation names and flat fields of the block's table. */
    private static final class BlockRows {
        private final ExcelTemplateBlock block;
        // by template row; only rows holding such tokens have an entry
        private final Map<Integer, Set<String>> relations = new HashMap<>();
        private final Map<Integer, Set<String>> flatFields = new HashMap<>();

        BlockRows(ExcelTemplateBlock block) {
            this.block = block;
        }

        Set<String> relations(int row) {
            return relations.computeIfAbsent(row, r -> new LinkedHashSet<>());
        }

        Set<String> flatFields(int row) {
            return flatFields.computeIfAbsent(row, r -> new LinkedHashSet<>());
        }

        boolean hasFlatField(int row, String field) {
            Set<String> fields = flatFields.get(row);
            return fields != null && fields.contains(field);
        }

        /** The detail relation per row, or null when the block has no detail row. Reports rows naming two. */
        String[] detailRelations(String sheetName, List<LayoutIssue> issues) {
            if (relations.isEmpty()) {
                return null;
            }
            String[] detail = new String[block.endRow() - block.startRow() + 1];
            boolean any = false;
            for (Map.Entry<Integer, Set<String>> row : relations.entrySet()) {
                Set<String> named = row.getValue();
                if (named.size() > 1) {
                    String location = sheetName + "!" + (row.getKey() + 1);
                    issues.add(new LayoutIssue(sheetName, location, null, "Row " + location + " of the repeating"
                            + " block of table '" + block.table() + "' names more than one relation " + named
                            + "; a detail row repeats for exactly one relation."));
                } else if (named.size() == 1) {
                    detail[row.getKey() - block.startRow()] = named.iterator().next();
                    any = true;
                }
            }
            return any ? detail : null;
        }
    }

    /** A flat {@code @table.field} reference of a formula token. */
    private record FormulaField(String location, String raw, TokenReference reference) {
    }

    /**
     * A merge inside a block with detail rows must lie within master rows only, or within the rows of one detail run:
     * repeated, it then stays one rectangle per copy. A merge across that boundary would have to stretch over a
     * varying number of rows, which is not supported yet.
     */
    private static void checkMerges(Sheet sheet, ExcelTemplateBlock block, String[] detail, List<LayoutIssue> issues) {
        for (CellRangeAddress merge : sheet.getMergedRegions()) {
            if (merge.getFirstRow() < block.startRow() || merge.getLastRow() > block.endRow()
                    || merge.getFirstRow() == merge.getLastRow()) {
                continue;
            }
            String first = detail[merge.getFirstRow() - block.startRow()];
            for (int r = merge.getFirstRow() + 1; r <= merge.getLastRow(); r++) {
                String relation = detail[r - block.startRow()];
                if (first == null ? relation != null : !first.equals(relation)) {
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
            Map<ExcelTemplateBlock, String[]> detailRelations, List<LayoutIssue> issues) {
        List<ExcelTemplateBlock> matches = sheetBlocks.stream()
                .filter(b -> normalize(b.table()).equals(formulaField.reference().root())).toList();
        if (matches.size() != 1) {
            return;
        }
        ExcelTemplateBlock block = matches.get(0);
        String[] detail = detailRelations.get(block);
        if (detail == null) {
            return;
        }
        BlockRows rows = rowsByBlock.get(block);
        for (int offset = 0; offset < detail.length; offset++) {
            if (detail[offset] != null && rows.hasFlatField(block.startRow() + offset, formulaField.reference().field())) {
                issues.add(new LayoutIssue(sheetName, formulaField.location(), "@" + formulaField.raw(),
                        "Formula reference @" + formulaField.raw() + " at " + formulaField.location()
                                + " refers to a field in a detail row of table '" + block.table()
                                + "', which repeats once per " + detail[offset] + " row and would be counted as"
                                + " often; refer to a master-row field instead."));
                return;
            }
        }
    }

    // ---------------------------------------------------------------- plan

    /**
     * The rows a block with detail rows expands to: per record, each master row once and each detail run
     * {@code max(children, 1)} times. Computed without building anything, so the row limits are checked first.
     */
    static long countRows(String[] detail, List<Map<String, Object>> records) {
        long total = 0;
        for (Map<String, Object> record : records) {
            int offset = 0;
            while (offset < detail.length) {
                if (detail[offset] == null) {
                    total++;
                    offset++;
                    continue;
                }
                int end = runEnd(detail, offset);
                total += (long) Math.max(ChildRows.of(record, detail[offset]).size(), 1) * (end - offset + 1);
                offset = end + 1;
            }
        }
        return total;
    }

    /** The plan of {@code rows} (from {@link #countRows}) rows, in final order. */
    static Plan plan(String[] detail, List<Map<String, Object>> records, int rows) {
        int[] sources = new int[rows];
        int[] parents = new int[rows];
        int[] children = new int[rows];
        int i = 0;
        for (int record = 0; record < records.size(); record++) {
            int offset = 0;
            while (offset < detail.length) {
                if (detail[offset] == null) {
                    sources[i] = offset;
                    parents[i] = record;
                    children[i++] = -1;
                    offset++;
                    continue;
                }
                int end = runEnd(detail, offset);
                // no children: one copy whose child index points at no row, so child tokens resolve blank
                int copies = Math.max(ChildRows.of(records.get(record), detail[offset]).size(), 1);
                for (int child = 0; child < copies; child++) {
                    for (int o = offset; o <= end; o++) {
                        sources[i] = o;
                        parents[i] = record;
                        children[i++] = child;
                    }
                }
                offset = end + 1;
            }
        }
        if (i != rows) {
            throw new IllegalStateException("Planned " + i + " rows, expected " + rows + ".");
        }
        return new Plan(records.size(), sources, parents, children);
    }

    /**
     * The final rows of a block: for row {@code i} of the block, the template row offset it copies, the record it
     * shows and, in a detail row, the child (-1 in a master row).
     */
    record Plan(int records, int[] sources, int[] parents, int[] children) {

        int size() {
            return sources.length;
        }

        Scope scope(int i) {
            return children[i] < 0 ? Scope.parent(parents[i]) : Scope.child(parents[i], children[i]);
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

    private static int runEnd(String[] detail, int start) {
        int end = start;
        while (end + 1 < detail.length && detail[start].equals(detail[end + 1])) {
            end++;
        }
        return end;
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
