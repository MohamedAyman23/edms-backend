package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateBlock;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateMetadata;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.file.service.FileStorageService;

/** E5: the _EDMS_META sheet drives rendering but is not part of the generated workbook. */
class ExcelTemplateRendererMetadataTest {

    private static final String META = "_EDMS_META";

    private final ExcelTemplateMetadataService metadata = new ExcelTemplateMetadataService();
    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
            new ExcelWorkbookService(), metadata);

    /**
     * Sheet "S": a one-row repeating block (name, qty, native formula B*2) at row 1, a SUM formula token and a
     * cross-sheet formula below it. Sheet "Other" holds A1 = 5. The metadata sheet is appended last, or placed
     * between "S" and "Other" when {@code metaBeforeOther}.
     */
    private byte[] template(boolean withMetadata, boolean metaBeforeOther) throws Exception {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("S");
            Row block = sheet.createRow(0);
            block.createCell(0).setCellValue("{{items.name}}");
            block.createCell(1).setCellValue("{{items.qty}}");
            block.createCell(2).setCellFormula("B1*2");
            Row below = sheet.createRow(2);
            below.createCell(0).setCellValue("{{formula:SUM(@items.qty)}}");
            below.createCell(1).setCellFormula("Other!A1*2");
            workbook.createSheet("Other").createRow(0).createCell(0).setCellValue(5);
            if (withMetadata) {
                metadata.writeMetadata(workbook,
                        new ExcelTemplateMetadata(1, List.of(new ExcelTemplateBlock("S", 0, 0, "items"))));
                if (metaBeforeOther) {
                    workbook.setSheetOrder(META, 1);
                }
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private DocumentContext context(int records) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= records; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", "item-" + i);
            row.put("qty", i);
            rows.add(row);
        }
        return new DocumentContext("N1", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(), Map.of(),
                List.of(new TableData("items", rows)), Map.of());
    }

    private Workbook open(byte[] bytes) throws Exception {
        return new XSSFWorkbook(new ByteArrayInputStream(bytes));
    }

    private List<String> sheetNames(Workbook workbook) {
        List<String> names = new ArrayList<>();
        for (Sheet sheet : workbook) {
            names.add(sheet.getSheetName());
        }
        return names;
    }

    private double evaluate(Workbook workbook, Cell cell) {
        FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
        return evaluator.evaluate(cell).getNumberValue();
    }

    // ------------------------------------------------------------ removal

    @Test
    void theGeneratedWorkbookHasNoMetadataSheetAndKeepsTheUserSheetsInOrder() throws Exception {
        byte[] source = template(true, false);
        assertThat(sheetNames(open(source))).containsExactly("S", "Other", META);

        try (Workbook result = open(renderer.renderBytes(source, context(3)))) {
            assertThat(result.getSheetIndex(META)).isEqualTo(-1);
            assertThat(sheetNames(result)).containsExactly("S", "Other");
        }
    }

    // ------------------------------------------------------------ rendering is unaffected

    @Test
    void repeatingBlocksAndFormulasStillRenderCorrectly() throws Exception {
        try (Workbook result = open(renderer.renderBytes(template(true, false), context(3)))) {
            Sheet sheet = result.getSheet("S");
            for (int i = 0; i < 3; i++) {
                assertThat(sheet.getRow(i).getCell(0).getStringCellValue()).isEqualTo("item-" + (i + 1));
                assertThat(sheet.getRow(i).getCell(1).getNumericCellValue()).isEqualTo(i + 1.0);
                // the native formula is re-anchored for every copy of the block row
                assertThat(sheet.getRow(i).getCell(2).getCellFormula()).isEqualTo("B" + (i + 1) + "*2");
            }
            // the rows below the block moved down by two; the formula token became a real SUM over the records
            Cell total = sheet.getRow(4).getCell(0);
            assertThat(total.getCellType()).isEqualTo(CellType.FORMULA);
            assertThat(total.getCellFormula()).isEqualTo("SUM(B1:B3)");
            assertThat(evaluate(result, total)).isEqualTo(6.0);
        }
    }

    @Test
    void aCrossSheetFormulaStillPointsAtTheRightSheetWhenTheMetadataSheetSitsBeforeIt() throws Exception {
        byte[] source = template(true, true);
        assertThat(sheetNames(open(source))).containsExactly("S", META, "Other");

        try (Workbook result = open(renderer.renderBytes(source, context(2)))) {
            assertThat(sheetNames(result)).containsExactly("S", "Other");
            Cell cross = result.getSheet("S").getRow(3).getCell(1); // row 2 moved down by one extra record
            assertThat(cross.getCellFormula()).isEqualTo("Other!A1*2");
            assertThat(evaluate(result, cross)).isEqualTo(10.0);
            assertThat(evaluate(result, result.getSheet("S").getRow(3).getCell(0))).isEqualTo(3.0); // 1 + 2
        }
    }

    // ------------------------------------------------------------ templates without metadata

    @Test
    void aTemplateWithoutMetadataRendersAsBefore() throws Exception {
        // no metadata sheet means no repeating blocks (a formula token would need one): plain tokens only
        byte[] source;
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.createSheet("S").createRow(0).createCell(0).setCellValue("{{items.name}}");
            workbook.createSheet("Other").createRow(0).createCell(0).setCellValue(5);
            workbook.write(out);
            source = out.toByteArray();
        }

        try (Workbook result = open(renderer.renderBytes(source, context(1)))) {
            assertThat(sheetNames(result)).containsExactly("S", "Other");
            assertThat(result.getSheet("S").getRow(0).getCell(0).getStringCellValue()).isEqualTo("item-1");
        }
    }

    // ------------------------------------------------------------ the stored template is not modified

    @Test
    void renderingNeverChangesTheStoredTemplateAndCanBeRepeated() throws Exception {
        byte[] source = template(true, false);
        byte[] copy = Arrays.copyOf(source, source.length);

        byte[] first = renderer.renderBytes(source, context(2));
        byte[] second = renderer.renderBytes(source, context(2));

        assertThat(source).isEqualTo(copy);
        assertThat(sheetNames(open(source))).containsExactly("S", "Other", META);
        try (Workbook a = open(first); Workbook b = open(second)) {
            assertThat(sheetNames(a)).isEqualTo(sheetNames(b)).containsExactly("S", "Other");
            assertThat(a.getSheet("S").getRow(1).getCell(0).getStringCellValue()).isEqualTo("item-2");
        }
    }
}
