package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.file.service.FileStorageService;

/** E2: text is never coerced into a number; only a real Number that a double holds exactly becomes numeric. */
class ExcelTemplateRendererNumericTest {

    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
            new ExcelWorkbookService(), new ExcelTemplateMetadataService());

    /** Renders one sole-token cell per field of {@code values} (column order = insertion order). */
    private Sheet render(Map<String, Object> values) throws Exception {
        byte[] template;
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Row row = workbook.createSheet("S").createRow(0);
            int column = 0;
            for (String field : values.keySet()) {
                row.createCell(column++).setCellValue("{{vals." + field + "}}");
            }
            workbook.write(out);
            template = out.toByteArray();
        }
        DocumentContext context = new DocumentContext("N1", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(),
                Map.of(), List.of(new TableData("vals", List.of(values))), Map.of());
        byte[] result = renderer.renderBytes(template, context);
        Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(result));
        return workbook.getSheet("S");
    }

    private Cell cell(Sheet sheet, Map<String, Object> values, String field) {
        return sheet.getRow(0).getCell(List.copyOf(values.keySet()).indexOf(field));
    }

    private Map<String, Object> values(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private void assertText(Sheet sheet, Map<String, Object> values, String field, String expected) {
        Cell cell = cell(sheet, values, field);
        assertThat(cell.getCellType()).as(field).isEqualTo(CellType.STRING);
        assertThat(cell.getStringCellValue()).as(field).isEqualTo(expected);
    }

    // ------------------------------------------------------------ strings stay strings

    @Test
    void identifierLikeAndNumericLookingStringsStayExactText() throws Exception {
        Map<String, Object> v = values("a", "007", "b", "01012345678", "c", "1234567890123456789", "d", "1E5",
                "e", "5D", "f", "NaN", "g", "Infinity", "h", "0x1p3", "i", "12.50", "j", "7f", "k", "-0012",
                "l", "8471.30");

        Sheet sheet = render(v);

        for (Map.Entry<String, Object> entry : v.entrySet()) {
            assertText(sheet, v, entry.getKey(), (String) entry.getValue());
        }
    }

    @Test
    void plainTextBlankAndNullBehaveAsBefore() throws Exception {
        Map<String, Object> v = values("name", "ACME Ltd", "blank", "  ", "empty", "");
        v.put("nothing", null);

        Sheet sheet = render(v);

        assertText(sheet, v, "name", "ACME Ltd");
        assertText(sheet, v, "blank", "  ");
        assertText(sheet, v, "empty", "");
        assertText(sheet, v, "nothing", "");
    }

    // ------------------------------------------------------------ real numbers stay numeric

    @Test
    void typedNumbersRemainNumericCells() throws Exception {
        Map<String, Object> v = values("dec", new BigDecimal("12.50"), "int", 42, "lng", 1234567L,
                "dbl", 3.75d, "small", new BigDecimal("0.000125"), "big", new BigInteger("999999999999999"));

        Sheet sheet = render(v);

        assertThat(cell(sheet, v, "dec").getCellType()).isEqualTo(CellType.NUMERIC);
        assertThat(cell(sheet, v, "dec").getNumericCellValue()).isEqualTo(12.5);
        assertThat(cell(sheet, v, "int").getNumericCellValue()).isEqualTo(42.0);
        assertThat(cell(sheet, v, "lng").getNumericCellValue()).isEqualTo(1234567.0);
        assertThat(cell(sheet, v, "dbl").getNumericCellValue()).isEqualTo(3.75);
        assertThat(cell(sheet, v, "small").getNumericCellValue()).isEqualTo(0.000125);
        assertThat(cell(sheet, v, "big").getNumericCellValue()).isEqualTo(999999999999999.0);
    }

    @Test
    void aTypedNumberThatADoubleCannotHoldExactlyIsWrittenAsExactText() throws Exception {
        Map<String, Object> v = values("lng", 1234567890123456789L, "dec", new BigDecimal("12345678901234567.89"),
                "bigint", new BigInteger("12345678901234567890"));

        Sheet sheet = render(v);

        assertText(sheet, v, "lng", "1234567890123456789");
        assertText(sheet, v, "dec", "12345678901234567.89");
        assertText(sheet, v, "bigint", "12345678901234567890");
    }

    @Test
    void nonFiniteTypedNumbersAreTextNotErrorCells() throws Exception {
        Map<String, Object> v = values("nan", Double.NaN, "inf", Double.POSITIVE_INFINITY);

        Sheet sheet = render(v);

        assertText(sheet, v, "nan", "NaN");
        assertText(sheet, v, "inf", "Infinity");
    }

    @Test
    void documentFieldsAreTextEvenWhenTheyLookNumeric() throws Exception {
        byte[] template;
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.createSheet("S").createRow(0).createCell(0).setCellValue("{{document.number}}");
            workbook.write(out);
            template = out.toByteArray();
        }
        DocumentContext context = new DocumentContext("00012345", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(),
                Map.of(), List.of(), Map.of());

        byte[] result = renderer.renderBytes(template, context);

        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(result))) {
            Cell cell = workbook.getSheet("S").getRow(0).getCell(0);
            assertThat(cell.getCellType()).isEqualTo(CellType.STRING);
            assertThat(cell.getStringCellValue()).isEqualTo("00012345");
        }
    }
}
