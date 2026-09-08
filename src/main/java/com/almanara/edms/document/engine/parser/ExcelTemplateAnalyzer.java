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
import com.almanara.edms.document.engine.service.DataFetcherService;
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
    private final DataFormatter dataFormatter = new DataFormatter();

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
     * Scans the workbook for template tokens.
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
                    Matcher matcher = TOKEN_PATTERN.matcher(value);
                    while (matcher.find()) {
                        boolean sole = matcher.group().equals(value.trim());
                        tokens.add(new TemplateCellToken(
                                sheet.getSheetName(),
                                row.getRowNum(),
                                cell.getColumnIndex(),
                                matcher.group(),
                                matcher.group(1),
                                matcher.group(2),
                                sole));
                    }
                }
            }
        }
        return tokens;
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