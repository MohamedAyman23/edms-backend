package com.almanara.edms.document.engine.renderer;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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
import org.apache.poi.xssf.usermodel.XSSFEvaluationWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelTemplateRenderer {

    private static final Pattern TOKEN_PATTERN = Pattern.compile(
            "\\{\\{([a-zA-Z_][a-zA-Z0-9_]*)\\.([a-zA-Z_][a-zA-Z0-9_]*)\\}\\}");

    private static final Pattern SOLE_TOKEN_PATTERN = Pattern.compile(
            "\\{\\{[a-zA-Z_][a-zA-Z0-9_]*\\.[a-zA-Z_][a-zA-Z0-9_]*\\}\\}");

    private static final Pattern COLLECTION_TOKEN_PATTERN = Pattern.compile(
            "\\{\\{collection:([a-zA-Z_][a-zA-Z0-9_]*)\\.([a-zA-Z_][a-zA-Z0-9_]*)(?:\\|([^}]*))?\\}\\}");

    private static final Pattern SUM_TOKEN_PATTERN = Pattern.compile(
            "\\{\\{sum:([a-zA-Z_][a-zA-Z0-9_]*)\\.([a-zA-Z_][a-zA-Z0-9_]*)\\}\\}");

    // {{formula:<excel expression with @table.field references>}} — whole cell only
    private static final Pattern FORMULA_TOKEN_PATTERN = Pattern.compile("\\{\\{formula:(.+)\\}\\}");

    /** An {@code @table.field} reference inside a formula token expression. */
    public static final Pattern FORMULA_FIELD_REF = Pattern.compile(
            "@([a-zA-Z_][a-zA-Z0-9_]*)\\.([a-zA-Z_][a-zA-Z0-9_]*)");

    private static final Pattern RUNTIME_TOKEN_PATTERN = Pattern.compile(
            "\\{\\{runtime:([a-zA-Z_][a-zA-Z0-9_]*)(?:\\|([^}]*))?\\}\\}");

    /** Every replaceable token kind, as alternatives: sum (1-2), collection (3-5), runtime (6-7), scalar (8-9). */
    private static final Pattern ANY_TOKEN_PATTERN = Pattern.compile(String.join("|",
            SUM_TOKEN_PATTERN.pattern(), COLLECTION_TOKEN_PATTERN.pattern(), RUNTIME_TOKEN_PATTERN.pattern(),
            TOKEN_PATTERN.pattern()));

    private static final int MAX_TEMPLATE_SIZE = 50 * 1024 * 1024; // 50 MB

    private final FileStorageService fileStorageService;
    private final ExcelWorkbookService workbookService;
    private final ExcelTemplateMetadataService metadataService;

    /** Most rows the repeating blocks of one workbook may expand into (shared limit with Word). */
    @Value("${app.document.max-rendered-rows:50000}")
    private int maxRenderedRows = RenderedRowBudget.DEFAULT_MAX_RENDERED_ROWS;

    // ---------- Public API ----------

    public byte[] render(String storageKey, DocumentContext context) {
        if (storageKey == null || storageKey.isBlank()) {
            throw new IllegalArgumentException("Template storage key is required.");
        }
        FileDownloadResponse file = fileStorageService.downloadFile(storageKey);
        if (file == null || file.content() == null) {
            throw new IllegalArgumentException("Excel template not found: " + storageKey);
        }
        return renderBytes(file.content(), context);
    }

    public byte[] renderBytes(byte[] templateBytes, DocumentContext context) {
        validateArguments(templateBytes, context);
        try {
            return renderWorkbook(templateBytes, context);
        } catch (StackOverflowError | OutOfMemoryError e) {
            // A template that is too deeply nested or too large for this JVM fails the same way every time.
            throw new TemplateResourceLimitException("Excel template is too large or too complex to render.", e);
        }
    }

    private byte[] renderWorkbook(byte[] templateBytes, DocumentContext context) {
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
                expandBlock(sheet, startRow, endRow, rowCount, budget);

                int height = endRow - startRow + 1;
                int records = Math.max(rowCount, 1);
                renderedBlocks.add(new RenderedBlock(block.sheet(), startRow,
                        startRow + records * height - 1, height, block.table()));
                shiftBySheet.put(block.sheet(), shift + (records - 1) * height);
            }

            applyFormulaTokens(workbook, renderedBlocks, formulaFields);
            fillTokens(workbook, context, tables, renderedBlocks);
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

    private void expandBlock(Sheet sheet, int startRow, int endRow, int rowCount, RenderedRowBudget budget) {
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
                copyRow(sourceRows.get(offset), target, sheet, startRow + offset, destStart + offset);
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

    // ---------- Token Replacement ----------

    // write to the merged anchor cell, not the clicked cell
    private void fillTokens(Workbook workbook, DocumentContext context,
            Map<String, TableData> tables,
            List<RenderedBlock> blocks) {

        // Scoped locally per render call — style indices are only meaningful within
        // this one workbook, and this service is a singleton bean handling many
        // different workbooks/requests, so this must NOT be a shared field.
        Map<Integer, CellStyle> wrapStyleCache = new HashMap<>();

        for (Sheet sheet : workbook) {
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (cell.getCellType() != CellType.STRING)
                        continue;

                    String original = cell.getStringCellValue();
                    if (original == null || !original.contains("{{"))
                        continue;

                    // ----- RESOLVE MERGED ANCHOR -----
                    CellAddress anchor = resolveMergedAnchor(sheet, cell.getRowIndex(), cell.getColumnIndex());
                    Cell targetCell = sheet.getRow(anchor.getRow()).getCell(anchor.getColumn());
                    if (targetCell == null) {
                        targetCell = sheet.getRow(anchor.getRow()).createCell(anchor.getColumn());
                    }

                    // A cell that is exactly one {{sum:table.field}} token becomes a numeric total.
                    Matcher soleSum = SUM_TOKEN_PATTERN.matcher(original.trim());
                    if (soleSum.matches()) {
                        setSoleTokenValue(targetCell, original, sumOfField(soleSum.group(1), soleSum.group(2), tables),
                                wrapStyleCache);
                        continue;
                    }

                    // A sole {{table.field}} token is filled from the typed value: a real Number becomes a
                    // numeric cell, text (identifiers, codes, phone numbers...) is never parsed into a number.
                    if (SOLE_TOKEN_PATTERN.matcher(original.trim()).matches()) {
                        Object typed = resolveSoleTokenValue(original.trim(), sheet.getSheetName(), row.getRowNum(),
                                context, tables, blocks);
                        setSoleTokenValue(targetCell, original, typed, wrapStyleCache);
                        continue;
                    }

                    String replaced = replaceTokens(original, sheet.getSheetName(), row.getRowNum(),
                            context, tables, blocks);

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

    /**
     * Writes the typed value of a sole {@code {{table.field}}} token. Only a real {@link Number} whose value a
     * double holds exactly becomes a numeric cell; everything else is written as text, unchanged.
     */
    private void setSoleTokenValue(Cell cell, String original, Object value,
            Map<Integer, CellStyle> wrapStyleCache) {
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

    private Object resolveSoleTokenValue(String token, String sheetName, int rowIndex, DocumentContext context,
            Map<String, TableData> tables, List<RenderedBlock> blocks) {
        Matcher matcher = TOKEN_PATTERN.matcher(token);
        if (!matcher.find()) {
            return "";
        }
        String namespace = matcher.group(1);
        String field = matcher.group(2);
        if ("document".equalsIgnoreCase(namespace)) {
            return resolveDocumentField(field, context);
        }
        return resolveTableFieldValue(namespace, field, sheetName, rowIndex, tables, blocks);
    }

    private void setSmartValue(Cell cell, String original, String value, Map<Integer, CellStyle> wrapStyleCache) {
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

    private String replaceTokens(String text, String sheetName, int rowIndex,
            DocumentContext context,
            Map<String, TableData> tables,
            List<RenderedBlock> blocks) {

        if (text == null || !text.contains("{{")) {
            return text;
        }

        // One pass over every token kind: a replacement is final and never rescanned, so a data value or a runtime
        // value that happens to contain "{{...}}" stays literal text instead of being evaluated by a later pass.
        Matcher matcher = ANY_TOKEN_PATTERN.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String value;
            if (matcher.group(1) != null) {
                // {{sum:table.field}}
                value = sumOfField(matcher.group(1), matcher.group(2), tables).toPlainString();
            } else if (matcher.group(3) != null) {
                // {{collection:table.field|delimiter}}
                value = collectionValue(matcher.group(3), matcher.group(4), matcher.group(5), tables);
            } else if (matcher.group(6) != null) {
                // {{runtime:key|default}}
                String key = matcher.group(6);
                String defaultValue = unescapeSpecialChars(matcher.group(7));
                Map<String, String> runtimeValues = context.runtimeValues();
                String provided = runtimeValues != null ? runtimeValues.get(key) : null;
                value = (provided != null && !provided.isBlank()) ? provided : defaultValue;
                log.debug("RUNTIME token: key={}, hasUserValue={}", key, provided != null && !provided.isBlank());
            } else {
                // {{table.field}} / {{document.field}}
                String namespace = matcher.group(8);
                String field = matcher.group(9);
                value = "document".equalsIgnoreCase(namespace)
                        ? resolveDocumentField(field, context)
                        : resolveTableField(namespace, field, sheetName, rowIndex, tables, blocks);
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(value == null ? "" : value));
        }
        matcher.appendTail(sb);
        text = sb.toString();

        return text;
    }

    /** The values of a field over every row of the table, joined by the delimiter (default ", "). */
    private String collectionValue(String tableName, String fieldName, String rawDelimiter,
            Map<String, TableData> tables) {
        String delimiter = unescapeSpecialChars(rawDelimiter);
        if (delimiter == null) {
            delimiter = ", ";
        }
        TableData table = tables.get(normalize(tableName));
        if (table == null || table.rows() == null || table.rows().isEmpty()) {
            return "";
        }
        return table.rows().stream()
                .map(row -> row.get(fieldName))
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .collect(Collectors.joining(delimiter));
    }

    /**
     * Exact total of a field over every row of the table. Numbers are added as decimals (never through a
     * binary double), numeric strings are parsed as decimals, and null, missing, non-numeric and non-finite
     * values are ignored.
     */
    private BigDecimal sumOfField(String tableName, String fieldName, Map<String, TableData> tables) {
        TableData table = tables.get(normalize(tableName));
        BigDecimal sum = BigDecimal.ZERO;
        log.debug("SUM token: table={}, field={}", tableName, fieldName);
        if (table == null || table.rows() == null) {
            log.debug("Table or rows is null for table: {}", tableName);
            return sum;
        }
        for (Map<String, Object> row : table.rows()) {
            BigDecimal value = toDecimal(row.get(fieldName));
            if (value != null) {
                sum = sum.add(value);
            }
        }
        log.debug("SUM result: {}", sum);
        return sum;
    }

    private static BigDecimal toDecimal(Object value) {
        switch (value) {
            case null -> {
                return null;
            }
            case BigDecimal decimal -> {
                return decimal;
            }
            case BigInteger integer -> {
                return new BigDecimal(integer);
            }
            case Double d -> {
                return Double.isFinite(d) ? BigDecimal.valueOf(d) : null; // decimal text of the double, not its bits
            }
            case Float f -> {
                return Float.isFinite(f) ? new BigDecimal(f.toString()) : null;
            }
            case Number n -> {
                return BigDecimal.valueOf(n.longValue()); // Long, Integer, Short, Byte
            }
            case String text -> {
                try {
                    return new BigDecimal(text.trim());
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
            default -> {
                return null;
            }
        }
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

    private String resolveTableField(String tableName, String fieldName,
            String sheetName, int rowIndex,
            Map<String, TableData> tables,
            List<RenderedBlock> blocks) {
        Object value = resolveTableFieldValue(tableName, fieldName, sheetName, rowIndex, tables, blocks);
        return value == null ? "" : String.valueOf(value);
    }

    /** The raw (typed) value of a table field for the record at the given row, or null when there is none. */
    private Object resolveTableFieldValue(String tableName, String fieldName,
            String sheetName, int rowIndex,
            Map<String, TableData> tables,
            List<RenderedBlock> blocks) {

        TableData table = tables.get(normalize(tableName));
        if (table == null || table.rows() == null || table.rows().isEmpty()) {
            log.warn("Table not found or empty: {}", tableName);
            return null;
        }

        // Block coordinates are already post-expansion; each record occupies
        // `height` consecutive rows.
        int dataRowIndex = 0;
        for (RenderedBlock block : blocks) {
            if (!block.sheet().equals(sheetName))
                continue;
            if (!block.table().equalsIgnoreCase(tableName))
                continue;

            if (rowIndex >= block.startRow() && rowIndex <= block.endRow()) {
                dataRowIndex = (rowIndex - block.startRow()) / block.height();
                break;
            }
        }

        if (dataRowIndex >= table.rows().size()) {
            log.warn("Data row index {} exceeds rows.size() {}", dataRowIndex, table.rows().size());
            return null;
        }

        return table.rows().get(dataRowIndex).get(fieldName);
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

    private void copyRow(RowSnapshot source, Row target, Sheet sheet, int sourceRow, int targetRow) {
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
                    targetCell.setCellFormula(copyFormula(sheet, formula, sourceRow, targetRow));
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
    private String copyFormula(Sheet sheet, String formula, int sourceRow, int targetRow) {
        if (formula == null || formula.isBlank() || sourceRow == targetRow) {
            return formula;
        }

        Workbook workbook = sheet.getWorkbook();
        FormulaParsingWorkbook parsingWorkbook = parsingWorkbook(workbook);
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
                Matcher token = TOKEN_PATTERN.matcher(cell.getStringCellValue());
                while (token.find()) {
                    if (token.group(1).equalsIgnoreCase(table) && token.group(2).equals(field)) {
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
            Map<String, FieldPosition> positions) {
        if (positions.isEmpty()) {
            return;
        }
        FormulaParsingWorkbook parsingWorkbook = parsingWorkbook(workbook);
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
                            int records = (block.endRow() - block.startRow() + 1) / block.height();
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

    /** The field's cell in every rendered record of the block. */
    private static String fieldReference(RenderedBlock block, FieldPosition position) {
        int records = (block.endRow() - block.startRow() + 1) / block.height();
        int firstRow = block.startRow() + position.rowOffset();
        if (block.height() == 1) {
            return new CellRangeAddress(firstRow, firstRow + records - 1, position.column(), position.column())
                    .formatAsString();
        }
        // Argument list (B3,B5,B7) rather than a union ((B3,B5,B7)):
        // POI can evaluate the former, so PDFs get correct cached values.
        List<String> cells = new ArrayList<>(records);
        for (int k = 0; k < records; k++) {
            cells.add(new CellAddress(firstRow + k * block.height(), position.column()).formatAsString());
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
        Matcher token = FORMULA_TOKEN_PATTERN.matcher(value.trim());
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

    private String unescapeSpecialChars(String raw) {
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

    // ---------- Helper to resolve merged anchor ----------
    private CellAddress resolveMergedAnchor(Sheet sheet, int rowIndex, int columnIndex) {
        for (CellRangeAddress region : sheet.getMergedRegions()) {
            if (region.isInRange(rowIndex, columnIndex)) {
                return new CellAddress(region.getFirstRow(), region.getFirstColumn());
            }
        }
        return new CellAddress(rowIndex, columnIndex);
    }

    // ---------- Inner Snapshot Records ----------

    /** A repeating block after expansion: final row range plus the template block height. */
    private record RenderedBlock(String sheet, int startRow, int endRow, int height, String table) {
    }

    private record RowSnapshot(Short height, boolean zeroHeight, List<CellSnapshot> cells) {
    }

    private record CellSnapshot(int columnIndex, CellType type, CellStyle style,
            Object value, HyperlinkSnapshot hyperlink) {
    }

    private record HyperlinkSnapshot(HyperlinkType type, String address, String label) {
    }
}