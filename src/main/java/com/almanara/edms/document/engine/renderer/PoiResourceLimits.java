package com.almanara.edms.document.engine.renderer;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.ConditionalFormatting;
import org.apache.poi.ss.usermodel.ConditionalFormattingRule;
import org.apache.poi.ss.usermodel.Name;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.SheetConditionalFormatting;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;

import jakarta.annotation.PostConstruct;

/**
 * Resource limits for hostile or accidental template content, applied to every POI open path in the application
 * (POI's ZIP limits are process-wide settings, so one startup call covers generation, preview and analysis):
 * <ul>
 * <li>ZIP: POI's inflate-ratio protection stays at its default; the size of one expanded entry and of extracted
 * text get explicit caps.</li>
 * <li>Formulas: a formula over {@value #MAX_FORMULA_LENGTH} characters or nested deeper than
 * {@value #MAX_FORMULA_NESTING} levels (Excel's own limit is 64) is rejected before POI parses, evaluates or
 * shifts it, since POI's recursive parser can overflow the stack on such input.</li>
 * </ul>
 * Violations are {@link TemplateResourceLimitException}s, which the generation consumer treats as permanent.
 */
@Component
public class PoiResourceLimits {

    public static final int MAX_FORMULA_LENGTH = 8192;
    public static final int MAX_FORMULA_NESTING = 64;

    private final long maxEntrySize;
    private final long maxTextSize;

    public PoiResourceLimits(@Value("${app.document.poi.max-entry-size:100MB}") DataSize maxEntrySize,
            @Value("${app.document.poi.max-text-size:10000000}") long maxTextSize) {
        this.maxEntrySize = maxEntrySize.toBytes();
        this.maxTextSize = maxTextSize;
    }

    @PostConstruct
    void apply() {
        apply(maxEntrySize, maxTextSize);
    }

    /** Sets POI's process-wide ZIP limits. The minimum inflate ratio is deliberately left at POI's default. */
    public static void apply(long maxEntrySize, long maxTextSize) {
        ZipSecureFile.setMaxEntrySize(maxEntrySize);
        ZipSecureFile.setMaxTextSize(maxTextSize);
    }

    /** True when the failure (or a cause) is POI's ZIP bomb / entry size / file count protection. */
    public static boolean isLimitViolation(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            String message = t.getMessage();
            if (message != null && (message.contains("Zip bomb") || message.contains("max size of the entry")
                    || message.contains("exceed the max") || message.contains("Tried to read data but the maximum"))) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------ formulas

    /**
     * @throws TemplateResourceLimitException when the formula is too long or nested too deeply
     */
    public static void requireFormulaWithinLimits(String formula, String where) {
        if (formula == null) {
            return;
        }
        if (formula.length() > MAX_FORMULA_LENGTH) {
            throw new TemplateResourceLimitException("Formula at " + where + " is longer than " + MAX_FORMULA_LENGTH
                    + " characters.");
        }
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < formula.length(); i++) {
            char c = formula.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '(' || c == '{') {
                if (++depth > MAX_FORMULA_NESTING) {
                    throw new TemplateResourceLimitException("Formula at " + where + " is nested deeper than "
                            + MAX_FORMULA_NESTING + " levels.");
                }
            } else if ((c == ')' || c == '}') && depth > 0) {
                depth--;
            }
        }
    }

    /**
     * Checks every formula POI could parse while a workbook is rendered: cell formulas, defined names and
     * conditional-formatting rules. Called before anything is parsed, evaluated or row-shifted.
     */
    public static void requireWorkbookFormulasWithinLimits(Workbook workbook) {
        for (Name name : workbook.getAllNames()) {
            requireFormulaWithinLimits(name.getRefersToFormula(), "defined name " + name.getNameName());
        }
        for (Sheet sheet : workbook) {
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (cell.getCellType() == CellType.FORMULA) {
                        // The raw XML text, not getCellFormula(): for a shared formula POI parses it to answer that.
                        String formula = cell instanceof XSSFCell xssfCell && xssfCell.getCTCell().isSetF()
                                ? xssfCell.getCTCell().getF().getStringValue()
                                : cell.getCellFormula();
                        requireFormulaWithinLimits(formula, sheet.getSheetName() + "!" + cell.getAddress());
                    }
                }
            }
            SheetConditionalFormatting formatting = sheet.getSheetConditionalFormatting();
            for (int i = 0; i < formatting.getNumConditionalFormattings(); i++) {
                ConditionalFormatting conditional = formatting.getConditionalFormattingAt(i);
                for (int r = 0; r < conditional.getNumberOfRules(); r++) {
                    ConditionalFormattingRule rule = conditional.getRule(r);
                    String where = sheet.getSheetName() + " conditional formatting";
                    requireFormulaWithinLimits(rule.getFormula1(), where);
                    requireFormulaWithinLimits(rule.getFormula2(), where);
                }
            }
        }
    }
}
