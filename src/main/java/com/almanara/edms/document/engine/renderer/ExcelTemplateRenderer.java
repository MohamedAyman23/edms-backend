package com.almanara.edms.document.engine.renderer;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.poi.common.usermodel.HyperlinkType;
import org.apache.poi.hssf.usermodel.HSSFEvaluationWorkbook;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.formula.FormulaParseException;
import org.apache.poi.ss.formula.FormulaParser;
import org.apache.poi.ss.formula.FormulaParsingWorkbook;
import org.apache.poi.ss.formula.FormulaRenderer;
import org.apache.poi.ss.formula.FormulaRenderingWorkbook;
import org.apache.poi.ss.formula.FormulaShifter;
import org.apache.poi.ss.formula.FormulaType;
import org.apache.poi.ss.formula.ptg.Ptg;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Hyperlink;
import org.apache.poi.ss.usermodel.RichTextString;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFEvaluationWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STCellType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.MissingTemplateDataException;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.document.engine.token.SelectedDataGuard;
import com.almanara.edms.document.engine.token.TokenReference;
import com.almanara.edms.document.engine.token.TokenResolver;
import com.almanara.edms.document.engine.token.TokenResolver.Scope;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelTemplateRenderer {

    /**
     * An {@code @table.field} reference inside a formula token expression, as the template mapping validates it. The
     * renderer reads formula references with {@link ExcelTokenGrammar#FORMULA_REFERENCE}, which also sees relation
     * paths; for {@code table.field} the two agree.
     */
    public static final Pattern FORMULA_FIELD_REF = Pattern.compile(
            "@([a-zA-Z_][a-zA-Z0-9_]*)\\.([a-zA-Z_][a-zA-Z0-9_]*)");

    private static final int MAX_TEMPLATE_SIZE = 50 * 1024 * 1024; // 50 MB

    private final FileStorageService fileStorageService;
    private final ExcelWorkbookService workbookService;
    private final ExcelTemplateMetadataService metadataService;

    /** The relations a token may name ({@code orders.items}); the allowlist of the data layer. */
    private RelationRegistry relationRegistry = RelationRegistry.standard();

    /** Most rows the repeating blocks of one workbook may expand into (shared limit with Word). */
    @Value("${app.document.max-rendered-rows:50000}")
    private int maxRenderedRows = RenderedRowBudget.DEFAULT_MAX_RENDERED_ROWS;

    /** Replaces the relation allowlist (tests). */
    void useRelationRegistry(RelationRegistry registry) {
        this.relationRegistry = registry;
    }

    // ---------- Public API ----------

    /** A template layout the renderer refuses: where ({@code Sheet!A1}, or a row or merge), the token, and why. */
    public record LayoutIssue(String sheet, String location, String token, String message) {
    }

    /**
     * The master/detail layout problems of a template, found without any data: what rendering it would refuse (see
     * {@link ExcelBlockPlanner}). Empty when the layout can be rendered. The template analyzer reports these, so
     * validation, preview and generation apply the same rules.
     */
    public static List<LayoutIssue> layoutIssues(Workbook workbook,
            List<ExcelTemplateMetadataService.ExcelTemplateBlock> blocks, RelationRegistry registry) {
        return ExcelBlockPlanner.analyze(workbook, blocks, registry).issues();
    }

    public byte[] render(String storageKey, DocumentContext context) {
        if (storageKey == null || storageKey.isBlank()) {
            throw new IllegalArgumentException("Template storage key is required.");
        }
        FileDownloadResponse file = fileStorageService.downloadFile(storageKey);
        if (file == null || file.content() == null) {
            throw new IllegalArgumentException("Excel template not found: " + storageKey);
        }
        return renderBytes(file.content(), context, true);
    }

    /**
     * Renders template bytes leniently (previews, tests): a token reading data its selection does not include renders
     * blank. Document generation goes through {@link #render(String, DocumentContext)}, which refuses that instead.
     */
    public byte[] renderBytes(byte[] templateBytes, DocumentContext context) {
        return renderBytes(templateBytes, context, false);
    }

    /**
     * @param strict generation: a token of a selected table must read a field or relation its selection includes
     *               ({@link SelectedDataGuard}), else {@link MissingTemplateDataException}
     */
    private byte[] renderBytes(byte[] templateBytes, DocumentContext context, boolean strict) {
        validateArguments(templateBytes, context);
        try {
            return renderWorkbook(templateBytes, context, strict);
        } catch (StackOverflowError | OutOfMemoryError e) {
            // A template that is too deeply nested or too large for this JVM fails the same way every time.
            throw new TemplateResourceLimitException("Excel template is too large or too complex to render.", e);
        }
    }

    private byte[] renderWorkbook(byte[] templateBytes, DocumentContext context, boolean strict) {
        try (Workbook workbook = workbookService.open(templateBytes);
                ByteArrayOutputStream out = new ByteArrayOutputStream(
                        Math.max(templateBytes.length, 8192))) {

            // The generated workbook is always a plain XLSX: drop macros/controls before anything else touches it.
            if (workbook instanceof XSSFWorkbook xssf) {
                ExcelMacroStripper.strip(xssf);
            }

            // Before anything parses, evaluates or row-shifts a formula: over-long/deep formulas are rejected here.
            PoiResourceLimits.requireWorkbookFormulasWithinLimits(workbook);

            ExcelTemplateMetadataService.ExcelTemplateMetadata metadata = metadataService.readMetadata(workbook);
            Map<String, TableData> tables = buildTableIndex(context);
            // Token values (scalar, sum, collection; flat or one relation deep) come from the shared resolver, over
            // the same normalized table names Excel has always looked tables up by.
            List<TableData> normalizedTables = tables.entrySet().stream()
                    .map(entry -> new TableData(entry.getKey(), entry.getValue().rows())).toList();
            TokenResolver resolver = new TokenResolver(normalizedTables, relationRegistry);
            SelectedDataGuard guard = strict ? new SelectedDataGuard(normalizedTables) : null;
            // One formula-parsing view of the workbook for the whole render. It reads sheets and names from the
            // workbook as they are; its only cache (the workbook's Excel tables by name) cannot go stale, because
            // rendering never adds or removes a table.
            FormulaParsingWorkbook parsingWorkbook = parsingWorkbook(workbook);

            // Expand blocks top-to-bottom per sheet. Rows inserted for one block
            // push every later block on that sheet down by the same amount
            // (tracked in shiftBySheet), so each block's final coordinates are
            // known as it is expanded. The metadata coordinates are pre-expansion
            // and are never used after this loop.
            List<ExcelTemplateMetadataService.ExcelTemplateBlock> blocks = new ArrayList<>(metadata.blocks());
            blocks.sort((b1, b2) -> {
                int sheetCompare = b1.sheet().compareTo(b2.sheet());
                if (sheetCompare != 0)
                    return sheetCompare;
                return Integer.compare(b1.startRow(), b2.startRow());
            });
            validateBlocksDoNotOverlap(blocks);
            // Master/detail layout, from the template alone: any refused layout fails before a row is touched.
            ExcelBlockPlanner.Layout layout = ExcelBlockPlanner.analyze(workbook, blocks, relationRegistry);
            if (!layout.issues().isEmpty()) {
                throw new IllegalArgumentException(layout.issues().get(0).message());
            }
            // Field positions are read from the template rows before expansion:
            // a block with no records gets its tokens blanked during expansion.
            Map<String, FieldPosition> formulaFields = locateFormulaTokenFields(workbook, blocks);

            List<RenderedBlock> renderedBlocks = new ArrayList<>(blocks.size());
            RenderedRowBudget budget = new RenderedRowBudget(maxRenderedRows, "Excel template expands to too many rows");
            Map<String, Integer> shiftBySheet = new HashMap<>();
            for (ExcelTemplateMetadataService.ExcelTemplateBlock block : blocks) {
                TableData table = tables.get(normalize(block.table()));
                int rowCount = (table == null || table.rows() == null) ? 0 : table.rows().size();
                Sheet sheet = workbook.getSheet(block.sheet());
                if (sheet == null) {
                    throw new IllegalStateException("Repeating block sheet not found: " + block.sheet());
                }
                int shift = shiftBySheet.getOrDefault(block.sheet(), 0);
                int startRow = block.startRow() + shift;
                int endRow = block.endRow() + shift;
                ExcelBlockPlanner.Detail detail = layout.detail(block);
                if (detail != null && rowCount > 0) {
                    RenderedBlock rendered = expandDetailBlock(sheet, block, startRow, endRow, detail,
                            table.rows(), budget, parsingWorkbook);
                    renderedBlocks.add(rendered);
                    shiftBySheet.put(block.sheet(), shift + rendered.rows() - (endRow - startRow + 1));
                    continue;
                }
                expandBlock(sheet, startRow, endRow, rowCount, budget, parsingWorkbook);

                int height = endRow - startRow + 1;
                int records = Math.max(rowCount, 1);
                renderedBlocks.add(new RenderedBlock(block.sheet(), startRow,
                        startRow + records * height - 1, height, block.table(), null));
                shiftBySheet.put(block.sheet(), shift + (records - 1) * height);
            }

            applyFormulaTokens(workbook, renderedBlocks, formulaFields, parsingWorkbook);
            fillTokens(workbook, new FillState(context, tables, resolver, renderedBlocks, guard));
            recalculateFormulas(workbook);

            // The metadata sheet only drives rendering: it must not ship in the generated file.
            metadataService.removeMetadataSheet(workbook);

            workbook.write(out);
            byte[] result = out.toByteArray();
            validateGeneratedWorkbook(result);
            return result;

        } catch (IOException e) {
            if (PoiResourceLimits.isLimitViolation(e)) {
                throw new TemplateResourceLimitException("Excel template exceeds the allowed size limits.", e);
            }
            throw new IllegalStateException("Failed to render Excel template.", e);
        }
    }

    // ---------- Validation ----------

    private void validateArguments(byte[] bytes, DocumentContext context) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("Excel template is empty.");
        }
        if (bytes.length > MAX_TEMPLATE_SIZE) {
            throw new IllegalArgumentException("Excel template exceeds " + (MAX_TEMPLATE_SIZE / 1024 / 1024) + " MB.");
        }
        if (context == null) {
            throw new IllegalArgumentException("Document context cannot be null.");
        }
    }

    /**
     * Expansion assumes blocks on a sheet are disjoint; overlapping or
     * interleaved blocks would corrupt each other's rows. Expects blocks
     * sorted by (sheet, startRow).
     */
    private void validateBlocksDoNotOverlap(List<ExcelTemplateMetadataService.ExcelTemplateBlock> sortedBlocks) {
        for (int i = 1; i < sortedBlocks.size(); i++) {
            var previous = sortedBlocks.get(i - 1);
            var current = sortedBlocks.get(i);
            if (previous.sheet().equals(current.sheet()) && current.startRow() <= previous.endRow()) {
                throw new IllegalArgumentException("Repeating blocks overlap on sheet '" + current.sheet()
                        + "': " + previous.table() + " [" + previous.startRow() + "-" + previous.endRow() + "] and "
                        + current.table() + " [" + current.startRow() + "-" + current.endRow() + "]");
            }
        }
    }

    // ---------- Indexing ----------

    private Map<String, TableData> buildTableIndex(DocumentContext context) {
        Map<String, TableData> result = new HashMap<>();
        if (context.tables() == null)
            return result;
        for (TableData table : context.tables()) {
            if (table == null || table.tableName() == null || table.tableName().isBlank())
                continue;
            String key = normalize(table.tableName());
            if (result.putIfAbsent(key, table) != null) {
                throw new IllegalStateException("Duplicate table in document context: " + table.tableName());
            }
        }
        return result;
    }

    // ---------- Block Expansion ----------

    private void expandBlock(Sheet sheet, int startRow, int endRow, int rowCount, RenderedRowBudget budget,
            FormulaParsingWorkbook parsingWorkbook) {
        if (startRow < 0 || endRow < startRow) {
            throw new IllegalArgumentException("Invalid repeating block.");
        }

        int height = endRow - startRow + 1;
        if (rowCount <= 1) {
            budget.reserve(height); // the template rows themselves: one record, or blanked
            if (rowCount <= 0) {
                clearTokens(sheet, startRow, endRow);
            }
            return;
        }

        // Never expand past the sheet's hard row limit (checked before any row is moved or copied).
        long extraRowsLong = (long) (rowCount - 1) * height;
        long maxRowIndex = sheet.getWorkbook().getSpreadsheetVersion().getLastRowIndex();
        if (Math.max((long) sheet.getLastRowNum(), (long) endRow) + extraRowsLong > maxRowIndex) {
            throw new IllegalArgumentException("Sheet '" + sheet.getSheetName() + "' would exceed the Excel limit of "
                    + (maxRowIndex + 1) + " rows: " + rowCount + " records of " + height + " rows each.");
        }
        // The shared rendered-row limit, also before any row is moved or copied.
        budget.reserve((long) rowCount * height);
        int extraRows = (int) extraRowsLong;

        List<CellRangeAddress> blockMerges = sheet.getMergedRegions().stream()
                .filter(merge -> merge.getFirstRow() >= startRow && merge.getLastRow() <= endRow)
                .toList();
        removeMergedRegions(sheet, blockMerges);

        int lastRow = sheet.getLastRowNum();
        if (lastRow > endRow) {
            sheet.shiftRows(endRow + 1, lastRow, extraRows, true, true);
        }

        // Snapshot only AFTER shifting: the block rows themselves don't move,
        // but shiftRows rewrites their formulas that reference rows below the
        // block. A snapshot taken earlier would copy the stale references.
        List<RowSnapshot> sourceRows = new ArrayList<>(height);
        for (int r = startRow; r <= endRow; r++) {
            sourceRows.add(snapshotRow(sheet.getRow(r)));
        }

        for (int copy = 1; copy < rowCount; copy++) {
            int destStart = startRow + copy * height;
            for (int offset = 0; offset < height; offset++) {
                Row target = sheet.getRow(destStart + offset);
                if (target == null)
                    target = sheet.createRow(destStart + offset);
                copyRow(sourceRows.get(offset), target, sheet, startRow + offset, destStart + offset,
                        parsingWorkbook);
            }
        }

        for (int copy = 0; copy < rowCount; copy++) {
            int offset = copy * height;
            for (CellRangeAddress merge : blockMerges) {
                sheet.addMergedRegion(new CellRangeAddress(
                        merge.getFirstRow() + offset,
                        merge.getLastRow() + offset,
                        merge.getFirstColumn(),
                        merge.getLastColumn()));
            }
        }
    }

    /**
     * Expands a block with detail rows from its plan: every master row once per record, every run once per child of
     * the row above it, at every level (see {@link ExcelBlockPlanner}). The row count is checked against the sheet's row limit and
     * the rendered-row budget before the plan is built and before any row is moved. Rows below are shifted once; the
     * template rows are snapshotted and every planned row is written from its template row, re-anchoring formulas.
     */
    private RenderedBlock expandDetailBlock(Sheet sheet, ExcelTemplateMetadataService.ExcelTemplateBlock block,
            int startRow, int endRow, ExcelBlockPlanner.Detail detail, List<Map<String, Object>> records,
            RenderedRowBudget budget, FormulaParsingWorkbook parsingWorkbook) {
        if (startRow < 0 || endRow < startRow) {
            throw new IllegalArgumentException("Invalid repeating block.");
        }
        int height = endRow - startRow + 1;
        long total = ExcelBlockPlanner.countRows(detail, records);
        long maxRowIndex = sheet.getWorkbook().getSpreadsheetVersion().getLastRowIndex();
        if (Math.max((long) sheet.getLastRowNum(), (long) endRow) + (total - height) > maxRowIndex) {
            throw new IllegalArgumentException("Sheet '" + sheet.getSheetName() + "' would exceed the Excel limit of "
                    + (maxRowIndex + 1) + " rows: " + records.size() + " records of the block of table '"
                    + block.table() + "' expand to " + total + " rows.");
        }
        budget.reserve(total); // every planned row, a blank detail row for a record without children included
        ExcelBlockPlanner.Plan plan = ExcelBlockPlanner.plan(detail, records, (int) total);
        RenderedBlock rendered = new RenderedBlock(block.sheet(), startRow, startRow + plan.size() - 1, height,
                block.table(), plan);
        if (plan.isTemplate()) {
            return rendered; // one record, no run repeated: the template rows are the rendered rows
        }

        List<CellRangeAddress> blockMerges = sheet.getMergedRegions().stream()
                .filter(merge -> merge.getFirstRow() >= startRow && merge.getLastRow() <= endRow)
                .toList();
        removeMergedRegions(sheet, blockMerges);

        int lastRow = sheet.getLastRowNum();
        if (lastRow > endRow) {
            sheet.shiftRows(endRow + 1, lastRow, plan.size() - height, true, true);
        }

        // Snapshot after shifting, as for a flat block: formulas of the block rows referring below it are current.
        List<RowSnapshot> sourceRows = new ArrayList<>(height);
        for (int r = startRow; r <= endRow; r++) {
            sourceRows.add(snapshotRow(sheet.getRow(r)));
        }
        for (int i = 0; i < plan.size(); i++) {
            int source = plan.source(i);
            if (i < height && source == i) {
                continue; // a template row that keeps its place
            }
            Row target = sheet.getRow(startRow + i);
            if (target == null) {
                target = sheet.createRow(startRow + i);
            } else if (i < height) {
                clearRow(target); // a template row that now shows another template row
            }
            copyRow(sourceRows.get(source), target, sheet, startRow + source, startRow + i, parsingWorkbook);
        }

        // A merge lies within master rows or within one detail run (checked by the layout), so it is one rectangle
        // per planned occurrence of its first row.
        for (int i = 0; i < plan.size(); i++) {
            int source = plan.source(i);
            for (CellRangeAddress merge : blockMerges) {
                if (merge.getFirstRow() - startRow == source) {
                    sheet.addMergedRegion(new CellRangeAddress(startRow + i,
                            startRow + i + merge.getLastRow() - merge.getFirstRow(),
                            merge.getFirstColumn(), merge.getLastColumn()));
                }
            }
        }
        return rendered;
    }

    /** Removes every cell of a row, with its hyperlink and comment, which the sheet keeps apart from the cell. */
    private static void clearRow(Row row) {
        List<Cell> cells = new ArrayList<>();
        row.forEach(cells::add); // copied first: removing while iterating the row would fail
        for (Cell cell : cells) {
            if (cell.getHyperlink() != null) {
                cell.removeHyperlink();
            }
            if (cell.getCellComment() != null) {
                cell.removeCellComment();
            }
            row.removeCell(cell);
        }
    }

    // ---------- Token Replacement ----------

    // write to the merged anchor cell, not the clicked cell
    private void fillTokens(Workbook workbook, FillState state) {

        // Scoped locally per render call — style indices are only meaningful within
        // this one workbook, and this service is a singleton bean handling many
        // different workbooks/requests, so this must NOT be a shared field.
        Map<Integer, CellStyle> wrapStyleCache = new HashMap<>();

        for (Sheet sheet : workbook) {
            MergedAnchors anchors = MergedAnchors.prepare(sheet);
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (!isTokenCell(cell))
                        continue;

                    String original = cell.getStringCellValue();

                    // ----- RESOLVE MERGED ANCHOR -----
                    CellAddress anchor = anchors.anchorOf(cell.getRowIndex(), cell.getColumnIndex());
                    Cell targetCell = sheet.getRow(anchor.getRow()).getCell(anchor.getColumn());
                    if (targetCell == null) {
                        targetCell = sheet.getRow(anchor.getRow()).createCell(anchor.getColumn());
                    }

                    CompiledCell compiled = state.compiled.get(original);
                    if (compiled == null) {
                        compiled = CompiledCell.compile(original, state.resolver::supports);
                        state.compiled.put(original, compiled);
                        // once per distinct text: copies of a row repeat its texts and read the same selection
                        state.requireSelected(compiled, sheet.getSheetName() + "!" + cell.getAddress());
                    }
                    if (compiled.sole() != null && state.isLiteral(compiled.sole())) {
                        continue; // not a registered relation: the token stays as written
                    }
                    switch (compiled.kind()) {
                        // A cell that is exactly one {{sum:table.field}} token becomes a numeric total.
                        case SOLE_SUM -> setSoleTokenValue(targetCell, original,
                                sumOfField(compiled.sole(), sheet.getSheetName(), row.getRowNum(), state),
                                wrapStyleCache);
                        // A sole {{table.field}} token is filled from the typed value: a real Number becomes a
                        // numeric cell, text (identifiers, codes, phone numbers...) is never parsed into a number.
                        case SOLE_FIELD -> setSoleTokenValue(targetCell, original,
                                resolveSoleTokenValue(compiled.sole(), sheet.getSheetName(), row.getRowNum(), state),
                                wrapStyleCache);
                        case TEXT -> {
                            String replaced = replaceTokens(compiled, sheet.getSheetName(), row.getRowNum(), state);
                            if (!original.equals(replaced)) {
                                log.debug("Cell {} (anchor {}) : '{}' -> '{}'",
                                        cell.getAddress().formatAsString(),
                                        anchor.formatAsString(),
                                        original, replaced);
                                setSmartValue(targetCell, original, replaced, wrapStyleCache);
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Writes the typed value of a sole {@code {{table.field}}} token. Only a real {@link Number} whose value a
     * double holds exactly becomes a numeric cell; everything else is written as text, unchanged.
     */
    private void setSoleTokenValue(Cell cell, String original, Object value,
            Map<Integer, CellStyle> wrapStyleCache) {
        dropInlineString(cell);
        if (value instanceof Number number && isExactDouble(number)) {
            cell.setCellValue(number.doubleValue());
            return;
        }
        String text = value == null ? ""
                : (value instanceof java.math.BigDecimal decimal ? decimal.toPlainString() : String.valueOf(value));
        setSmartValue(cell, original, text, wrapStyleCache);
    }

    /** True when the number can be stored in an Excel (double) cell without losing digits or becoming NaN/Infinity. */
    private static boolean isExactDouble(Number number) {
        if (number instanceof Double || number instanceof Float) {
            return Double.isFinite(number.doubleValue());
        }
        java.math.BigDecimal decimal = number instanceof java.math.BigDecimal exact
                ? exact
                : new java.math.BigDecimal(number.toString());
        return decimal.precision() <= 15;
    }

    private Object resolveSoleTokenValue(Token token, String sheetName, int rowIndex, FillState state) {
        if ("document".equalsIgnoreCase(token.table())) {
            return resolveDocumentField(token.field(), state.context);
        }
        return resolveTableFieldValue(token, sheetName, rowIndex, state);
    }

    /**
     * An inline-string cell keeps its text in {@code <is>}, which {@code XSSFCell.setCellValue} leaves in place (it
     * only sets {@code <v>}), so readers would still show the token. Blanking drops that payload and keeps the style.
     */
    private static void dropInlineString(Cell cell) {
        if (cell instanceof XSSFCell xssfCell && xssfCell.getCTCell().getT() == STCellType.INLINE_STR) {
            cell.setBlank();
        }
    }

    private void setSmartValue(Cell cell, String original, String value, Map<Integer, CellStyle> wrapStyleCache) {
        dropInlineString(cell);
        if (value != null && value.contains("\n") && !cell.getCellStyle().getWrapText()) {
            int originalStyleIndex = cell.getCellStyle().getIndex();
            CellStyle wrapped = wrapStyleCache.computeIfAbsent(originalStyleIndex, idx -> {
                CellStyle style = cell.getSheet().getWorkbook().createCellStyle();
                style.cloneStyleFrom(cell.getCellStyle());
                style.setWrapText(true);
                return style;
            });
            cell.setCellStyle(wrapped);
        }

        cell.setCellValue(value);
    }

    // One pass over every token kind: a replacement is final and never rescanned, so a data value or a runtime
    // value that happens to contain "{{...}}" stays literal text instead of being evaluated by a later pass.
    private String replaceTokens(CompiledCell compiled, String sheetName, int rowIndex, FillState state) {
        StringBuilder text = new StringBuilder();
        for (Object part : compiled.parts()) {
            if (!(part instanceof Token token)) {
                text.append((String) part);
                continue;
            }
            if (state.isLiteral(token)) {
                text.append(token.raw()); // not a registered relation: the token stays as written
                continue;
            }
            String value = switch (token.kind()) {
                // {{sum:table.field}}
                case SUM -> sumOfField(token, sheetName, rowIndex, state).toPlainString();
                // {{collection:table.field|delimiter}}
                case COLLECTION -> collectionValue(token, sheetName, rowIndex, state);
                // {{runtime:key|default}}
                case RUNTIME -> runtimeValue(token, state.context);
                // {{table.field}} / {{document.field}}
                case FIELD -> "document".equalsIgnoreCase(token.table())
                        ? resolveDocumentField(token.field(), state.context)
                        : resolveTableField(token, sheetName, rowIndex, state);
            };
            text.append(value == null ? "" : value);
        }
        return text.toString();
    }

    private String runtimeValue(Token token, DocumentContext context) {
        String key = token.field();
        Map<String, String> runtimeValues = context.runtimeValues();
        String provided = runtimeValues != null ? runtimeValues.get(key) : null;
        log.debug("RUNTIME token: key={}, hasUserValue={}", key, provided != null && !provided.isBlank());
        return (provided != null && !provided.isBlank()) ? provided : token.argument();
    }

    /**
     * The values of a field joined by the delimiter (default ", "): over every row of the table for a flat token; for
     * a relation token, over the children of the row's record inside a block of its table, else of every record.
     */
    private String collectionValue(Token token, String sheetName, int rowIndex, FillState state) {
        TokenReference reference = state.supported(token);
        if (reference == null) {
            return "";
        }
        Scope scope = state.aggregateScope(token, reference, sheetName, rowIndex);
        // the resolver joins with ", " when the (unescaped) delimiter is null
        return state.collections.computeIfAbsent(new AggregateKey(reference, token.argument(), scope.indices()),
                key -> state.resolver.collection(key.reference(), key.delimiter(), scope));
    }

    /**
     * Exact total of a field, over the rows {@link #collectionValue} joins. Numbers are added as decimals (never through a
     * binary double), numeric strings are parsed as decimals, and null, missing, non-numeric and non-finite
     * values are ignored.
     */
    private BigDecimal sumOfField(Token token, String sheetName, int rowIndex, FillState state) {
        log.debug("SUM token: table={}, field={}", token.table(), token.field());
        TokenReference reference = state.supported(token);
        Scope scope = reference == null ? Scope.DOCUMENT : state.aggregateScope(token, reference, sheetName, rowIndex);
        BigDecimal sum = reference == null ? BigDecimal.ZERO
                : state.sums.computeIfAbsent(new AggregateKey(reference, null, scope.indices()),
                        key -> state.resolver.sum(key.reference(), scope));
        log.debug("SUM result: {}", sum);
        return sum;
    }

    private String resolveDocumentField(String field, DocumentContext context) {
        return switch (field) {
            case "number" -> context.documentNumber();
            case "typeCode" -> context.documentTypeCode();
            case "typeName" -> context.documentTypeName();
            case "version" -> context.documentVersion();
            default -> "";
        };
    }

    private String resolveTableField(Token token, String sheetName, int rowIndex, FillState state) {
        Object value = resolveTableFieldValue(token, sheetName, rowIndex, state);
        return value == null ? "" : String.valueOf(value);
    }

    /** The raw (typed) value of a table field for the record at the given row, or null when there is none. */
    private Object resolveTableFieldValue(Token token, String sheetName, int rowIndex, FillState state) {
        String tableName = token.table();
        TableData table = state.tables.get(normalize(tableName));
        if (table == null || table.rows() == null || table.rows().isEmpty()) {
            log.warn("Table not found or empty: {}", tableName);
            return null;
        }

        // Block coordinates are already post-expansion; a row outside a block of this table shows its first record.
        int dataRowIndex = 0;
        RenderedBlock block = state.blocks.blockAt(sheetName, rowIndex);
        boolean ownBlock = block != null && block.table().equalsIgnoreCase(tableName);
        if (ownBlock) {
            dataRowIndex = block.recordAt(rowIndex);
        }

        if (dataRowIndex >= table.rows().size()) {
            log.warn("Data row index {} exceeds rows.size() {}", dataRowIndex, table.rows().size());
            return null;
        }

        TokenReference reference = state.supported(token);
        if (reference == null) {
            return null;
        }
        // a relation field shows the child of its detail row (the layout allows it nowhere else)
        Scope scope = !reference.isFlat() && ownBlock ? block.scopeAt(rowIndex) : Scope.parent(dataRowIndex);
        return state.resolver.value(reference, scope);
    }

    /*
     * private void setSmartValue(Cell cell, String original, String value) {
     * if (SOLE_TOKEN_PATTERN.matcher(original.trim()).matches()) {
     * try {
     * if (value != null && !value.isBlank()) {
     * cell.setCellValue(Double.parseDouble(value.trim()));
     * return;
     * }
     * } catch (NumberFormatException ignored) {
     * }
     * }
     * cell.setCellValue(value);
     * }
     */

    // ---------- Helper Methods ----------

    private void clearTokens(Sheet sheet, int start, int end) {
        for (int r = start; r <= end; r++) {
            Row row = sheet.getRow(r);
            if (row == null)
                continue;
            for (Cell cell : row) {
                if (cell.getCellType() == CellType.STRING && cell.getStringCellValue().contains("{{")) {
                    cell.setBlank();
                }
            }
        }
    }

    // ---------- Row and Cell Snapshotting ----------

    private RowSnapshot snapshotRow(Row row) {
        if (row == null) {
            return new RowSnapshot(null, false, List.of());
        }
        List<CellSnapshot> cells = new ArrayList<>();
        for (Cell cell : row) {
            cells.add(snapshotCell(cell));
        }
        return new RowSnapshot(row.getHeight(), row.getZeroHeight(), cells);
    }

    private CellSnapshot snapshotCell(Cell cell) {
        return new CellSnapshot(
                cell.getColumnIndex(),
                cell.getCellType(),
                cell.getCellStyle(),
                copyCellValue(cell),
                copyHyperlink(cell));
    }

    private Object copyCellValue(Cell cell) {
        return switch (cell.getCellType()) {
            case STRING -> cell.getRichStringCellValue();
            case NUMERIC -> cell.getNumericCellValue();
            case BOOLEAN -> cell.getBooleanCellValue();
            case FORMULA -> cell.getCellFormula();
            case ERROR -> cell.getErrorCellValue();
            case BLANK -> null;
            default -> null;
        };
    }

    private HyperlinkSnapshot copyHyperlink(Cell cell) {
        Hyperlink h = cell.getHyperlink();
        if (h == null)
            return null;
        return new HyperlinkSnapshot(h.getType(), h.getAddress(), h.getLabel());
    }

    // ---------- Row Copying ----------

    private void copyRow(RowSnapshot source, Row target, Sheet sheet, int sourceRow, int targetRow,
            FormulaParsingWorkbook parsingWorkbook) {
        if (source.height() != null) {
            target.setHeight(source.height());
        } else {
            target.setHeight(sheet.getDefaultRowHeight());
        }
        target.setZeroHeight(source.zeroHeight());

        for (CellSnapshot srcCell : source.cells()) {
            Cell targetCell = target.getCell(srcCell.columnIndex(), Row.MissingCellPolicy.CREATE_NULL_AS_BLANK);
            targetCell.setCellStyle(srcCell.style());

            switch (srcCell.type()) {
                case STRING -> targetCell.setCellValue((RichTextString) srcCell.value());
                case NUMERIC -> targetCell.setCellValue((Double) srcCell.value());
                case BOOLEAN -> targetCell.setCellValue((Boolean) srcCell.value());
                case ERROR -> targetCell.setCellErrorValue((Byte) srcCell.value());
                case FORMULA -> {
                    String formula = (String) srcCell.value();
                    targetCell.setCellFormula(copyFormula(sheet, formula, sourceRow, targetRow, parsingWorkbook));
                }
                case BLANK -> targetCell.setBlank();
                default -> {
                    /* ignore */ }
            }

            restoreHyperlink(sheet.getWorkbook(), srcCell.hyperlink(), targetCell);
        }
    }

    // ---------- Formula Adjustment ----------

    /**
     * Re-anchors a formula copied from {@code sourceRow} to {@code targetRow}
     * with Excel copy/paste semantics: relative row references shift,
     * absolute ones don't. Uses POI's formula parser and shifter (the same
     * mechanism as XSSFRow.copyRowFrom), so string literals, sheet names and
     * defined names are never touched, and references shifted off the sheet
     * become #REF! like in Excel. If the formula can't be parsed, it's kept
     * unchanged.
     */
    private String copyFormula(Sheet sheet, String formula, int sourceRow, int targetRow,
            FormulaParsingWorkbook parsingWorkbook) {
        if (formula == null || formula.isBlank() || sourceRow == targetRow) {
            return formula;
        }

        Workbook workbook = sheet.getWorkbook();
        if (parsingWorkbook == null) {
            log.warn("Unsupported workbook type {} — formula '{}' copied unchanged",
                    workbook.getClass().getSimpleName(), formula);
            return formula;
        }

        int sheetIndex = workbook.getSheetIndex(sheet);
        try {
            Ptg[] ptgs = FormulaParser.parse(formula, parsingWorkbook, FormulaType.CELL, sheetIndex, sourceRow);
            FormulaShifter shifter = FormulaShifter.createForRowCopy(sheetIndex, sheet.getSheetName(),
                    sourceRow, sourceRow, targetRow - sourceRow, workbook.getSpreadsheetVersion());
            shifter.adjustFormula(ptgs, sheetIndex);
            return FormulaRenderer.toFormulaString((FormulaRenderingWorkbook) parsingWorkbook, ptgs);
        } catch (FormulaParseException e) {
            log.warn("Could not parse formula '{}' in row {} — copied unchanged: {}",
                    formula, sourceRow, e.getMessage());
            return formula;
        }
    }

    private static FormulaParsingWorkbook parsingWorkbook(Workbook workbook) {
        if (workbook instanceof XSSFWorkbook xssf) {
            return XSSFEvaluationWorkbook.create(xssf);
        }
        if (workbook instanceof HSSFWorkbook hssf) {
            return HSSFEvaluationWorkbook.create(hssf);
        }
        return null;
    }

    // ---------- Formula Tokens: {{formula:SUM(@table.field)}} ----------
    //
    // Explicit aggregate formulas over repeating-block data. Native Excel
    // formulas are never rewritten; only cells whose entire value is a
    // formula token become formulas. Each @table.field expands, after block
    // expansion, to that field's cell in every rendered record: a contiguous
    // range for 1-row blocks, a union (D5,D7,D9) for taller ones. A block with
    // zero records keeps its blanked template row, so SUM evaluates to 0.

    /**
     * Pass 1 (template coordinates): validates every formula token and
     * records, per referenced sheet/table/field, the field's row offset and
     * column inside its block.
     */
    private Map<String, FieldPosition> locateFormulaTokenFields(Workbook workbook,
            List<ExcelTemplateMetadataService.ExcelTemplateBlock> blocks) {
        Map<String, FieldPosition> positions = new HashMap<>();
        for (Sheet sheet : workbook) {
            for (Row row : sheet) {
                for (Cell cell : row) {
                    String expression = formulaTokenExpression(cell);
                    if (expression == null) {
                        continue;
                    }
                    String sheetName = sheet.getSheetName();
                    for (var block : blocks) {
                        if (block.sheet().equals(sheetName) && cell.getRowIndex() >= block.startRow()
                                && cell.getRowIndex() <= block.endRow()) {
                            throw new IllegalArgumentException("Formula token at " + sheetName + "!"
                                    + cell.getAddress() + " must be outside repeating blocks.");
                        }
                    }
                    Matcher ref = FORMULA_FIELD_REF.matcher(expression);
                    boolean any = false;
                    while (ref.find()) {
                        any = true;
                        String key = fieldKey(sheetName, ref.group(1), ref.group(2));
                        if (!positions.containsKey(key)) {
                            positions.put(key, locateField(sheet, blocks, ref.group(1), ref.group(2)));
                        }
                    }
                    if (!any) {
                        throw new IllegalArgumentException("Formula token at " + sheetName + "!"
                                + cell.getAddress() + " has no @table.field reference.");
                    }
                }
            }
        }
        return positions;
    }

    private FieldPosition locateField(Sheet sheet,
            List<ExcelTemplateMetadataService.ExcelTemplateBlock> blocks, String table, String field) {
        List<ExcelTemplateMetadataService.ExcelTemplateBlock> matches = blocks.stream()
                .filter(b -> b.sheet().equals(sheet.getSheetName()) && b.table().equalsIgnoreCase(table))
                .toList();
        if (matches.size() != 1) {
            throw new IllegalArgumentException("@" + table + "." + field + " must refer to exactly one repeating"
                    + " block on sheet '" + sheet.getSheetName() + "', found " + matches.size() + ".");
        }
        var block = matches.get(0);
        FieldPosition found = null;
        for (int r = block.startRow(); r <= block.endRow(); r++) {
            Row row = sheet.getRow(r);
            if (row == null) {
                continue;
            }
            for (Cell cell : row) {
                if (cell.getCellType() != CellType.STRING) {
                    continue;
                }
                Matcher token = ExcelTokenGrammar.SCALAR.matcher(cell.getStringCellValue());
                while (token.find()) {
                    String[] segments = token.group(1).split("\\.");
                    if (segments.length == 2 && segments[0].equalsIgnoreCase(table) && segments[1].equals(field)) {
                        if (found != null) {
                            throw new IllegalArgumentException("@" + table + "." + field
                                    + " is ambiguous: {{" + table + "." + field + "}} appears more than once"
                                    + " in its repeating block.");
                        }
                        found = new FieldPosition(r - block.startRow(), cell.getColumnIndex());
                    }
                }
            }
        }
        if (found == null) {
            throw new IllegalArgumentException("@" + table + "." + field + " does not match any {{" + table + "."
                    + field + "}} token in its repeating block on sheet '" + sheet.getSheetName() + "'.");
        }
        return found;
    }

    /**
     * Pass 2 (final coordinates, after every block is expanded): replaces each
     * formula token with a real formula, validated by POI before writing.
     */
    private void applyFormulaTokens(Workbook workbook, List<RenderedBlock> renderedBlocks,
            Map<String, FieldPosition> positions, FormulaParsingWorkbook parsingWorkbook) {
        if (positions.isEmpty()) {
            return;
        }
        for (Sheet sheet : workbook) {
            for (Row row : sheet) {
                for (Cell cell : row) {
                    String expression = formulaTokenExpression(cell);
                    if (expression == null) {
                        continue;
                    }
                    String sheetName = sheet.getSheetName();
                    Matcher ref = FORMULA_FIELD_REF.matcher(expression);
                    StringBuilder formula = new StringBuilder();
                    while (ref.find()) {
                        FieldPosition position = positions.get(fieldKey(sheetName, ref.group(1), ref.group(2)));
                        RenderedBlock block = renderedBlocks.stream()
                                .filter(b -> b.sheet().equals(sheetName) && b.table().equalsIgnoreCase(ref.group(1)))
                                .findFirst()
                                .orElseThrow();
                        if (block.height() > 1 && !isWholeFunctionArgument(expression, ref.start(), ref.end())) {
                            throw new IllegalArgumentException("Formula token at " + sheetName + "!"
                                    + cell.getAddress() + ": " + ref.group() + " is in a multi-row block and must be"
                                    + " a whole function argument, e.g. SUM(" + ref.group() + ").");
                        }
                        if (block.height() > 1) {
                            // A multi-row block becomes one argument per record; Excel (and POI) allow at most 255.
                            // Checked before the list is built: the same template and data would fail on every retry.
                            int records = block.records();
                            int maxArgs = SpreadsheetVersion.EXCEL2007.getMaxFunctionArgs();
                            if (records > maxArgs) {
                                throw new TemplateResourceLimitException("Formula token at " + sheetName + "!"
                                        + cell.getAddress() + ": " + ref.group() + " covers " + records
                                        + " records of a multi-row block; Excel allows at most " + maxArgs
                                        + " function arguments.");
                            }
                        }
                        ref.appendReplacement(formula, Matcher.quoteReplacement(fieldReference(block, position)));
                    }
                    ref.appendTail(formula);

                    String resolved = formula.toString();
                    PoiResourceLimits.requireFormulaWithinLimits(resolved, sheetName + "!" + cell.getAddress());
                    if (parsingWorkbook != null) {
                        try {
                            FormulaParser.parse(resolved, parsingWorkbook, FormulaType.CELL,
                                    workbook.getSheetIndex(sheet), cell.getRowIndex());
                        } catch (FormulaParseException e) {
                            throw new IllegalArgumentException("Invalid formula token at " + sheetName + "!"
                                    + cell.getAddress() + " ('" + expression + "' -> '" + resolved + "'): "
                                    + e.getMessage(), e);
                        }
                    }
                    cell.setCellFormula(resolved);
                }
            }
        }
    }

    /**
     * The field's cell in every rendered record of the block. In a block with detail rows the field is in a master row
     * (the layout refuses a detail-row field), so it is one cell per record there too.
     */
    private static String fieldReference(RenderedBlock block, FieldPosition position) {
        List<Integer> rows = block.rowsOf(position.rowOffset());
        if (block.plan() == null && block.height() == 1) {
            return new CellRangeAddress(rows.get(0), rows.get(rows.size() - 1), position.column(), position.column())
                    .formatAsString();
        }
        // Argument list (B3,B5,B7) rather than a union ((B3,B5,B7)):
        // POI can evaluate the former, so PDFs get correct cached values.
        List<String> cells = new ArrayList<>(rows.size());
        for (int row : rows) {
            cells.add(new CellAddress(row, position.column()).formatAsString());
        }
        return String.join(",", cells);
    }

    /**
     * A multi-row block expands to a comma-separated argument list, which is
     * only correct as a whole function argument: SUM(@a.x) is fine, but
     * SUM(@a.x*2) would silently become SUM(B3,B5,B7*2).
     */
    private static boolean isWholeFunctionArgument(String expression, int start, int end) {
        int before = start - 1;
        while (before >= 0 && Character.isWhitespace(expression.charAt(before))) {
            before--;
        }
        int after = end;
        while (after < expression.length() && Character.isWhitespace(expression.charAt(after))) {
            after++;
        }
        return before >= 0 && (expression.charAt(before) == '(' || expression.charAt(before) == ',')
                && after < expression.length() && (expression.charAt(after) == ')' || expression.charAt(after) == ',');
    }

    /**
     * The expression inside a formula token, or null if the cell isn't one.
     * A cell mentioning {{formula:...}} must consist of the token alone.
     */
    private static String formulaTokenExpression(Cell cell) {
        if (cell.getCellType() != CellType.STRING) {
            return null;
        }
        String value = cell.getStringCellValue();
        if (value == null || !value.contains("{{formula:")) {
            return null;
        }
        Matcher token = ExcelTokenGrammar.FORMULA.matcher(value.trim());
        if (!token.matches()) {
            throw new IllegalArgumentException("Formula token at " + cell.getSheet().getSheetName() + "!"
                    + cell.getAddress() + " must be the entire cell value: '" + value + "'");
        }
        return token.group(1);
    }

    private static String fieldKey(String sheet, String table, String field) {
        return sheet + "|" + normalizeKey(table) + "." + field;
    }

    private static String normalizeKey(String value) {
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private record FieldPosition(int rowOffset, int column) {
    }

    // ---------- Formula Recalculation ----------

    /**
     * Expansion and token filling leave the template's cached formula results
     * stale. Excel recalculates on open because of the force flag; the
     * evaluation pass additionally refreshes the cached values for consumers
     * that only read them (e.g. PDF conversion). Evaluation is best-effort
     * per cell: functions POI can't evaluate keep their old cached value.
     */
    private void recalculateFormulas(Workbook workbook) {
        workbook.setForceFormulaRecalculation(true);
        FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
        for (Sheet sheet : workbook) {
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (cell.getCellType() != CellType.FORMULA) {
                        continue;
                    }
                    try {
                        evaluator.evaluateFormulaCell(cell);
                    } catch (RuntimeException e) {
                        log.warn("Could not pre-calculate formula in {}!{}: {}",
                                sheet.getSheetName(), cell.getAddress(), e.getMessage());
                    }
                }
            }
        }
    }

    // ---------- Hyperlink Restoration ----------

    private void restoreHyperlink(Workbook workbook, HyperlinkSnapshot src, Cell target) {
        if (src == null || src.address() == null)
            return;

        Hyperlink h = workbook.getCreationHelper().createHyperlink(src.type());
        h.setAddress(src.address());
        if (src.label() != null)
            h.setLabel(src.label());
        target.setHyperlink(h);
    }

    // ---------- Merged Regions ----------

    private void removeMergedRegions(Sheet sheet, List<CellRangeAddress> regions) {
        Set<String> targetSet = new HashSet<>();
        for (CellRangeAddress region : regions) {
            targetSet.add(region.formatAsString());
        }

        for (int i = sheet.getNumMergedRegions() - 1; i >= 0; i--) {
            CellRangeAddress current = sheet.getMergedRegion(i);
            if (targetSet.contains(current.formatAsString())) {
                sheet.removeMergedRegion(i);
            }
        }
    }

    // ---------- Validation ----------

    private void validateGeneratedWorkbook(byte[] bytes) {
        try (Workbook ignored = workbookService.open(bytes)) {
            if (ignored.getNumberOfSheets() == 0) {
                throw new IllegalStateException("Generated workbook has no sheets.");
            }
        } catch (Exception e) {
            throw new IllegalStateException("Generated Excel workbook is invalid.", e);
        }
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static String unescapeSpecialChars(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw
                .replace("\\\\n", "\n")
                .replace("\\n", "\n")
                .replace("\\\\t", "\t")
                .replace("\\t", "\t")
                .replace("\\|", "|")
                .replace("\\\\", "\\");
    }

    // ---------- Inner Snapshot Records ----------

    /**
     * A repeating block after expansion: final row range plus the template block height. Without a {@code plan} every
     * record shows the template rows once, so what a row shows is arithmetic; a block with detail rows has a plan that
     * says it per row.
     */
    private record RenderedBlock(String sheet, int startRow, int endRow, int height, String table,
            ExcelBlockPlanner.Plan plan) {

        int rows() {
            return endRow - startRow + 1;
        }

        /** How many records the block shows (one for a block without data, whose template rows stay). */
        int records() {
            return plan == null ? rows() / height : plan.records();
        }

        /** The record a row of the block shows. */
        int recordAt(int row) {
            return plan == null ? (row - startRow) / height : plan.parent(row - startRow);
        }

        /** What a row of the block shows: its record, and in a detail row the child. */
        Scope scopeAt(int row) {
            return plan == null ? Scope.parent(recordAt(row)) : plan.scope(row - startRow);
        }

        /** The rows that copy the template row at {@code offset}, top to bottom. */
        List<Integer> rowsOf(int offset) {
            List<Integer> rows = new ArrayList<>();
            if (plan == null) {
                for (int record = 0; record < records(); record++) {
                    rows.add(startRow + record * height + offset);
                }
            } else {
                for (int i = 0; i < plan.size(); i++) {
                    if (plan.source(i) == offset) {
                        rows.add(startRow + i);
                    }
                }
            }
            return rows;
        }
    }

    /** The rendered blocks of each sheet in row order, so the block holding a row is found by binary search. */
    private static final class BlockIndex {

        private final Map<String, List<RenderedBlock>> bySheet = new HashMap<>();

        BlockIndex(List<RenderedBlock> blocks) {
            for (RenderedBlock block : blocks) {
                bySheet.computeIfAbsent(block.sheet(), sheet -> new ArrayList<>()).add(block);
            }
            bySheet.values().forEach(sheetBlocks -> sheetBlocks.sort(Comparator.comparingInt(RenderedBlock::startRow)));
        }

        /** The block holding {@code row} on {@code sheet}, or null. Blocks of a sheet never overlap (validated). */
        RenderedBlock blockAt(String sheet, int row) {
            List<RenderedBlock> sheetBlocks = bySheet.get(sheet);
            if (sheetBlocks == null) {
                return null;
            }
            RenderedBlock candidate = null;
            int low = 0;
            int high = sheetBlocks.size() - 1;
            while (low <= high) {
                int middle = (low + high) >>> 1;
                RenderedBlock block = sheetBlocks.get(middle);
                if (block.startRow() <= row) {
                    candidate = block;
                    low = middle + 1;
                } else {
                    high = middle - 1;
                }
            }
            return candidate != null && row <= candidate.endRow() ? candidate : null;
        }
    }

    /**
     * The merged-region anchor of each token cell of a sheet, found in one pass over the regions instead of a scan of
     * every region per token cell. As before, a cell in several (overlapping) regions belongs to the first of them in
     * sheet order, and a cell in none is its own anchor. Merged regions do not change while tokens are filled.
     */
    private static final class MergedAnchors {

        private final Map<Long, CellAddress> anchors = new HashMap<>();

        /**
         * Indexes the token cells of {@code sheet} and creates any anchor row or cell they write to that the file does
         * not have, before the cells are iterated: creating it during the iteration would fail.
         */
        static MergedAnchors prepare(Sheet sheet) {
            MergedAnchors index = new MergedAnchors();
            List<CellRangeAddress> regions = sheet.getMergedRegions();
            if (regions.isEmpty()) {
                return index;
            }
            TreeMap<Integer, List<Integer>> tokenColumnsByRow = new TreeMap<>();
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (isTokenCell(cell)) {
                        tokenColumnsByRow.computeIfAbsent(cell.getRowIndex(), r -> new ArrayList<>())
                                .add(cell.getColumnIndex());
                    }
                }
            }
            for (CellRangeAddress region : regions) {
                int from = Math.min(region.getFirstRow(), region.getLastRow());
                int to = Math.max(region.getFirstRow(), region.getLastRow());
                for (Map.Entry<Integer, List<Integer>> tokenRow : tokenColumnsByRow.subMap(from, true, to, true)
                        .entrySet()) {
                    for (int column : tokenRow.getValue()) {
                        if (region.isInRange(tokenRow.getKey(), column)) {
                            index.anchors.putIfAbsent(key(tokenRow.getKey(), column),
                                    new CellAddress(region.getFirstRow(), region.getFirstColumn()));
                        }
                    }
                }
            }
            for (CellAddress anchor : index.anchors.values()) {
                Row row = sheet.getRow(anchor.getRow());
                if (row == null) {
                    row = sheet.createRow(anchor.getRow());
                }
                if (row.getCell(anchor.getColumn()) == null) {
                    row.createCell(anchor.getColumn());
                }
            }
            return index;
        }

        /** The anchor of a token cell: the top-left cell of its merged region, or the cell itself. */
        CellAddress anchorOf(int row, int column) {
            CellAddress anchor = anchors.get(key(row, column));
            return anchor != null ? anchor : new CellAddress(row, column);
        }

        private static long key(int row, int column) {
            return ((long) row << 32) | (column & 0xFFFFFFFFL);
        }
    }

    /** A text cell that may hold tokens: the cells the token pass reads. */
    private static boolean isTokenCell(Cell cell) {
        if (cell.getCellType() != CellType.STRING) {
            return false;
        }
        String value = cell.getStringCellValue();
        return value != null && value.contains("{{");
    }

    /** What a token of a text cell is: {@code sum:}, {@code collection:}, {@code runtime:} or a table/document field. */
    private enum TokenKind {
        SUM, COLLECTION, RUNTIME, FIELD
    }

    /**
     * One parsed token. {@code table}/{@code field} are the first and last segment of its reference (a runtime token's
     * key is its field), {@code reference} the shared-resolver reference (flat or a relation path; null for a runtime
     * token), {@code argument} the unescaped collection delimiter or runtime default, and {@code raw} the token as
     * written.
     */
    private record Token(TokenKind kind, String table, String field, TokenReference reference, String argument,
            String raw, boolean supported) {

        /** {@code supports}: whether this render's resolver reads a reference (decided once per token). */
        static Token of(TokenKind kind, String raw, String dotted, String argument,
                Predicate<TokenReference> supports) {
            if (kind == TokenKind.RUNTIME) {
                return new Token(kind, null, dotted, null, argument, raw, false);
            }
            TokenReference reference = TokenReference.parse(dotted).orElse(null);
            return new Token(kind, dotted.substring(0, dotted.indexOf('.')),
                    dotted.substring(dotted.lastIndexOf('.') + 1), reference, argument, raw,
                    reference != null && supports.test(reference));
        }
    }

    /**
     * The parsed form of one cell text, so copies of a block row (which repeat the same texts) are parsed once: a cell
     * that is exactly one {@code {{sum:table.field}}} or one {@code {{table.field}}} token ({@code sole}), or text whose
     * {@code parts} are literal strings and tokens.
     */
    private record CompiledCell(Kind kind, Token sole, List<Object> parts) {

        enum Kind {
            SOLE_SUM, SOLE_FIELD, TEXT
        }

        /**
         * Classifies and parses a cell text with the shared {@link ExcelTokenGrammar}; {@code supports} decides, once
         * per token, whether this render's resolver reads its reference.
         */
        static CompiledCell compile(String text, Predicate<TokenReference> supports) {
            String trimmed = text.trim();
            Matcher soleSum = ExcelTokenGrammar.SUM.matcher(trimmed);
            if (soleSum.matches()) {
                return new CompiledCell(Kind.SOLE_SUM,
                        Token.of(TokenKind.SUM, soleSum.group(), soleSum.group(1), null, supports), List.of());
            }
            Matcher soleField = ExcelTokenGrammar.SCALAR.matcher(trimmed);
            if (soleField.matches()) {
                return new CompiledCell(Kind.SOLE_FIELD,
                        Token.of(TokenKind.FIELD, soleField.group(), soleField.group(1), null, supports), List.of());
            }
            List<Object> parts = new ArrayList<>();
            int last = 0;
            for (ExcelTokenGrammar.Token found : ExcelTokenGrammar.scan(text)) {
                if (found.start() > last) {
                    parts.add(text.substring(last, found.start()));
                }
                parts.add(switch (found.kind()) {
                    case SUM -> Token.of(TokenKind.SUM, found.raw(), found.reference(), null, supports);
                    case COLLECTION -> Token.of(TokenKind.COLLECTION, found.raw(), found.reference(),
                            unescapeSpecialChars(found.argument()), supports);
                    case RUNTIME -> Token.of(TokenKind.RUNTIME, found.raw(), found.reference(),
                            unescapeSpecialChars(found.argument()), supports);
                    case SCALAR -> Token.of(TokenKind.FIELD, found.raw(), found.reference(), null, supports);
                });
                last = found.end();
            }
            if (last < text.length()) {
                parts.add(text.substring(last));
            }
            return new CompiledCell(Kind.TEXT, null, List.copyOf(parts));
        }
    }

    /**
     * A computed total: the reference, the (unescaped) delimiter of a collection (null for a sum or the default), and
     * the scope it covers, cut to the levels the reference's relation path fixes (empty for a flat reference).
     */
    private record AggregateKey(TokenReference reference, String delimiter, List<Integer> scope) {
    }

    /**
     * What one render's token pass shares: the data, the resolver, the block each row belongs to, the parsed form of
     * each distinct cell text, and the flat totals already computed (a flat {@code sum:}/{@code collection:} covers
     * every row of its table wherever it appears, so its value is the same in every cell). Scoped to one render call:
     * this service is a singleton, so none of it may be a field. Its maps hold one entry per distinct cell text or
     * token of the workbook.
     */
    private static final class FillState {

        final DocumentContext context;
        final Map<String, TableData> tables;
        final TokenResolver resolver;
        final BlockIndex blocks;
        final Map<String, CompiledCell> compiled = new HashMap<>();
        final Map<AggregateKey, BigDecimal> sums = new HashMap<>();
        final Map<AggregateKey, String> collections = new HashMap<>();
        /** Generation only (null when rendering leniently). */
        final SelectedDataGuard guard;

        FillState(DocumentContext context, Map<String, TableData> tables, TokenResolver resolver,
                List<RenderedBlock> blocks, SelectedDataGuard guard) {
            this.context = context;
            this.tables = tables;
            this.resolver = resolver;
            this.blocks = new BlockIndex(blocks);
            this.guard = guard;
        }

        /** Generation: every table/relation token of the cell must read data its selection includes. */
        void requireSelected(CompiledCell compiled, String location) {
            if (guard == null) {
                return;
            }
            if (compiled.sole() != null) {
                requireSelected(compiled.sole(), location);
            }
            for (Object part : compiled.parts()) {
                if (part instanceof Token token) {
                    requireSelected(token, location);
                }
            }
        }

        private void requireSelected(Token token, String location) {
            // runtime and document tokens read no selection; a path that is not a registered relation stays literal
            if (token.kind() != TokenKind.RUNTIME && token.supported() && !"document".equals(token.reference().root())) {
                guard.require(token.reference(), token.raw(), location);
            }
        }

        /** The token's reference when the resolver can read it, or null (the token then resolves to nothing). */
        TokenReference supported(Token token) {
            return token.supported() ? token.reference() : null;
        }

        /**
         * True for a token naming a relation path that is not a registered relation of its table (or of the
         * {@code document} namespace): it is not a relation token and stays as written.
         */
        boolean isLiteral(Token token) {
            TokenReference reference = token.reference();
            return reference != null && !reference.isFlat()
                    && ("document".equals(reference.root()) || !token.supported());
        }

        /**
         * The rows a sum/collection covers. A flat one covers every row of its table wherever it is. A relation one
         * covers, in a row of a block of its table, the children of that row's record, and elsewhere the children of
         * every record. The scope is cut to the levels the relation path fixes, so equal totals share one entry.
         */
        Scope aggregateScope(Token token, TokenReference reference, String sheetName, int rowIndex) {
            if (reference.isFlat()) {
                return Scope.DOCUMENT;
            }
            RenderedBlock block = blocks.blockAt(sheetName, rowIndex);
            if (block == null || !block.table().equalsIgnoreCase(token.table())) {
                return Scope.DOCUMENT;
            }
            List<Integer> indices = block.scopeAt(rowIndex).indices();
            return new Scope(indices.subList(0, Math.min(indices.size(), reference.relationPath().size())));
        }
    }

    private record RowSnapshot(Short height, boolean zeroHeight, List<CellSnapshot> cells) {
    }

    private record CellSnapshot(int columnIndex, CellType type, CellStyle style,
            Object value, HyperlinkSnapshot hyperlink) {
    }

    private record HyperlinkSnapshot(HyperlinkType type, String address, String label) {
    }
}