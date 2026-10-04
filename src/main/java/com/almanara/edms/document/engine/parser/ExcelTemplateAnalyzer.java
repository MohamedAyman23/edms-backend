package com.almanara.edms.document.engine.parser;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellReference;
import org.springframework.stereotype.Service;

import com.almanara.edms.document.engine.dto.AnalyzedTemplate;
import com.almanara.edms.document.engine.relation.RelationRegistry;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.ExcelTokenGrammar;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.token.TokenReference;
import com.almanara.edms.document.template.dto.DetectedText;
import com.almanara.edms.document.template.dto.TemplateBlockInfo;
import com.almanara.edms.document.template.dto.TemplateTokenIssue;
import com.almanara.edms.document.template.dto.TemplateValidationResult;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ExcelTemplateAnalyzer {

    public static final Pattern TOKEN_PATTERN = Pattern.compile(
            "\\{\\{([a-zA-Z_][a-zA-Z0-9_]*)\\.([a-zA-Z_][a-zA-Z0-9_]*)\\}\\}");

    private static final String DOCUMENT_NAMESPACE = "document";
    private static final Set<String> DOCUMENT_FIELDS = Set.of(
            "number", "typeCode", "typeName", "version");

    private final DataFetcherService dataFetcherService;
    private final ExcelTemplateMetadataService metadataService;
    private final DataFormatter dataFormatter = new DataFormatter();

    /** The relations a token may name ({@code orders.items}); the allowlist of the data layer. */
    private RelationRegistry relationRegistry = RelationRegistry.standard();

    /** Replaces the relation allowlist (tests). */
    void useRelationRegistry(RelationRegistry registry) {
        this.relationRegistry = registry;
    }

    /**
     * Analyzes an Excel workbook for template tokens.
     * @param workbook The Excel workbook to analyze.
     * @return The analyzed template.
     */
    public AnalyzedTemplate analyze(Workbook workbook) {
        if (workbook == null) {
            throw new IllegalArgumentException("Workbook cannot be null.");
        }

        List<TemplateCellToken> tokens = scanTokens(workbook);
        List<TemplateTokenIssue> issues = new ArrayList<>();

        for (TemplateCellToken token : tokens) {
            if (DOCUMENT_NAMESPACE.equalsIgnoreCase(token.tableName())) {
                boolean valid = DOCUMENT_FIELDS.contains(token.fieldName());
                issues.add(new TemplateTokenIssue(
                        token.sheetName(),
                        cellRef(token),
                        token.rawToken(),
                        token.tableName(),
                        token.fieldName(),
                        valid,
                        valid ? null : "Unknown document field '" + token.fieldName() +
                                "'. Valid fields: " + DOCUMENT_FIELDS));
                continue;
            }

            if (token.fieldName().contains(".")) {
                issues.add(relationIssue(token));
                continue;
            }

            if (!dataFetcherService.isTableRegistered(token.tableName())) {
                issues.add(new TemplateTokenIssue(
                        token.sheetName(),
                        cellRef(token),
                        token.rawToken(),
                        token.tableName(),
                        token.fieldName(),
                        false,
                        "Table '" + token.tableName() + "' is not registered."));
                continue;
            }

            try {
                dataFetcherService.validateFieldNames(token.tableName(), List.of(token.fieldName()));
                issues.add(new TemplateTokenIssue(
                        token.sheetName(),
                        cellRef(token),
                        token.rawToken(),
                        token.tableName(),
                        token.fieldName(),
                        true,
                        null));
            } catch (IllegalArgumentException e) {
                issues.add(new TemplateTokenIssue(
                        token.sheetName(),
                        cellRef(token),
                        token.rawToken(),
                        token.tableName(),
                        token.fieldName(),
                        false,
                        e.getMessage()));
            }
        }

        // Master/detail layout: the renderer's own rules, so validation, preview and generation agree.
        for (ExcelTemplateRenderer.LayoutIssue layoutIssue : layoutIssues(workbook)) {
            issues.add(new TemplateTokenIssue(layoutIssue.sheet(), layoutIssue.location(), layoutIssue.token(), null,
                    null, false, layoutIssue.message()));
        }

        boolean valid = issues.stream().allMatch(issue -> issue.valid());

        // If no tokens found and there should be some, mark as invalid
        if (tokens.isEmpty()) {
            valid = false;
            issues.add(new TemplateTokenIssue(
                    "GENERAL",
                    "No tokens found",
                    null,
                    null,
                    null,
                    false,
                    "No placeholders ({{table.field}}) were found in the template. " +
                    "Please ensure the template contains placeholders."
            ));
        }

        List<TemplateBlockInfo> repeatingBlocks = new ArrayList<>();
        TemplateValidationResult validation = new TemplateValidationResult(
                valid, tokens.size(), issues, repeatingBlocks);

        return new AnalyzedTemplate(tokens, repeatingBlocks, validation);
    }

    /**
     * Validates a token naming a relation path ({@code fieldName} = {@code items.productName}): the table must be
     * registered, the path a chain of registered relations from it, and the field a field of the related table. Whether
     * the renderer supports the path (one level for now) is a layout matter, reported with the layout issues.
     */
    private TemplateTokenIssue relationIssue(TemplateCellToken token) {
        String message = null;
        if (!dataFetcherService.isTableRegistered(token.tableName())) {
            message = "Table '" + token.tableName() + "' is not registered.";
        } else {
            TokenReference reference = TokenReference.parse(token.tableName() + "." + token.fieldName()).orElseThrow();
            if (relationRegistry.resolvePath(reference.root(), reference.relationPath()).isEmpty()) {
                message = reference.relationPath().size() > RelationRegistry.MAX_DEPTH
                        ? "Relation path '" + String.join(".", reference.relationPath()) + "' on " + token.tableName()
                                + " is deeper than the supported " + RelationRegistry.MAX_DEPTH + " levels."
                        : "Unknown relation path '" + String.join(".", reference.relationPath()) + "' on "
                                + token.tableName() + ".";
            } else {
                try {
                    dataFetcherService.validateFieldNames(token.tableName(), List.of(token.fieldName()));
                } catch (IllegalArgumentException e) {
                    message = e.getMessage();
                }
            }
        }
        return new TemplateTokenIssue(token.sheetName(), cellRef(token), token.rawToken(), token.tableName(),
                token.fieldName(), message == null, message);
    }

    /** The renderer's master/detail layout problems of the workbook; a metadata sheet it cannot read is one too. */
    private List<ExcelTemplateRenderer.LayoutIssue> layoutIssues(Workbook workbook) {
        try {
            return ExcelTemplateRenderer.layoutIssues(workbook, metadataService.readMetadata(workbook).blocks(),
                    relationRegistry);
        } catch (IllegalStateException e) {
            return List.of(new ExcelTemplateRenderer.LayoutIssue("GENERAL", "Metadata", null, e.getMessage()));
        }
    }

    /**
     * Scans the workbook for template tokens: every {@code {{table.field}}} token, as before, and every token naming a
     * relation path ({@code {{orders.items.productName}}}, also in {@code sum:}, {@code collection:} and formula
     * {@code @} references), whose field name is then the path below the table ({@code items.productName}).
     * @param workbook The Excel workbook to scan.
     * @return A list of template cell tokens found in the workbook.
     */
    private List<TemplateCellToken> scanTokens(Workbook workbook) {
        List<TemplateCellToken> tokens = new ArrayList<>();
        for (Sheet sheet : workbook) {
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (cell.getCellType() != CellType.STRING) continue;
                    String value = cell.getStringCellValue();
                    if (value == null || value.isBlank() || !value.contains("{{")) continue;
                    String expression = ExcelTokenGrammar.formulaExpression(value);
                    if (expression != null) {
                        for (String reference : ExcelTokenGrammar.formulaReferences(expression)) {
                            addRelationToken(tokens, sheet, row, cell, "@" + reference, reference, false);
                        }
                        continue;
                    }
                    Matcher matcher = ExcelTokenGrammar.SCALAR.matcher(value);
                    while (matcher.find()) {
                        boolean sole = matcher.group().equals(value.trim());
                        int dot = matcher.group(1).indexOf('.');
                        if (matcher.group(1).indexOf('.', dot + 1) < 0) {
                            tokens.add(new TemplateCellToken(
                                    sheet.getSheetName(),
                                    row.getRowNum(),
                                    cell.getColumnIndex(),
                                    matcher.group(),
                                    matcher.group(1).substring(0, dot),
                                    matcher.group(1).substring(dot + 1),
                                    sole));
                        } else {
                            addRelationToken(tokens, sheet, row, cell, matcher.group(), matcher.group(1), sole);
                        }
                    }
                    for (Pattern aggregate : List.of(ExcelTokenGrammar.SUM, ExcelTokenGrammar.COLLECTION)) {
                        Matcher m = aggregate.matcher(value);
                        while (m.find()) {
                            addRelationToken(tokens, sheet, row, cell, m.group(), m.group(1),
                                    m.group().equals(value.trim()));
                        }
                    }
                }
            }
        }
        return tokens;
    }

    /** Adds a token whose reference names a relation path (a flat {@code sum:}/formula reference is not listed). */
    private static void addRelationToken(List<TemplateCellToken> tokens, Sheet sheet, Row row, Cell cell, String raw,
            String reference, boolean sole) {
        int dot = reference.indexOf('.');
        if (reference.indexOf('.', dot + 1) < 0) {
            return;
        }
        tokens.add(new TemplateCellToken(sheet.getSheetName(), row.getRowNum(), cell.getColumnIndex(), raw,
                reference.substring(0, dot), reference.substring(dot + 1), sole));
    }

    /**
     * Extracts all text values from the workbook, excluding tokens.
     * @param workbook The Excel workbook to extract text from.
     * @return A list of detected text values with their locations.
     */
    public List<DetectedText> extractAllTexts(Workbook workbook) {
        List<DetectedText> result = new ArrayList<>();
        int id = 0;
        for (Sheet sheet : workbook) {
            for (Row row : sheet) {
                for (Cell cell : row) {
                    CellType type = cell.getCellType();
                    if (type != CellType.STRING && type != CellType.NUMERIC && type != CellType.BOOLEAN) continue;
                    String value = dataFormatter.formatCellValue(cell);
                    if (value == null || value.isBlank()) continue;
                    if (type == CellType.STRING && TOKEN_PATTERN.matcher(value).find()) continue;
                    String location = sheet.getSheetName() + "!" +
                            new CellReference(row.getRowNum(), cell.getColumnIndex()).formatAsString();
                    result.add(new DetectedText("text" + id++, value, location));
                }
            }
        }
        return result;
    }

    /**
     * Gets the cell reference for a template cell token.
     * @param token The template cell token.
     * @return The cell reference.
     */
    private String cellRef(TemplateCellToken token) {
        return token.sheetName() + "!" +
                new CellReference(token.rowIndex(), token.colIndex()).formatAsString();
    }
}