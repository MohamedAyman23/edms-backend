package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.file.service.FileStorageService;

/** E3: {{sum:table.field}} totals are exact decimals, written as numeric cells, never scientific or float noise. */
class ExcelTemplateRendererSumTest {

    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
            new ExcelWorkbookService(), new ExcelTemplateMetadataService());

    /** Column A holds the sole sum token, column B the same token embedded in text. */
    private Workbook render(List<Object> priceValues) throws Exception {
        byte[] template;
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var row = workbook.createSheet("S").createRow(0);
            row.createCell(0).setCellValue("{{sum:vals.price}}");
            row.createCell(1).setCellValue("Total: {{sum:vals.price}}");
            workbook.write(out);
            template = out.toByteArray();
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object value : priceValues) {
            Map<String, Object> row = new LinkedHashMap<>();
            if (value != MISSING) {
                row.put("price", value);
            }
            rows.add(row);
        }
        DocumentContext context = new DocumentContext("N1", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(),
                Map.of(), List.of(new TableData("vals", rows)), Map.of());
        return new XSSFWorkbook(new ByteArrayInputStream(renderer.renderBytes(template, context)));
    }

    private static final Object MISSING = new Object();

    private Cell total(Workbook workbook) {
        return workbook.getSheet("S").getRow(0).getCell(0);
    }

    private String embedded(Workbook workbook) {
        return workbook.getSheet("S").getRow(0).getCell(1).getStringCellValue();
    }

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    // ------------------------------------------------------------ exactness and numeric output

    @Test
    void threeTimesTenPointTenIsExactlyThirtyPointThirty() throws Exception {
        try (Workbook workbook = render(List.of(bd("10.10"), bd("10.10"), bd("10.10")))) {
            assertThat(total(workbook).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(total(workbook).getNumericCellValue()).isEqualTo(30.3);
            assertThat(new DataFormatter().formatCellValue(total(workbook))).isEqualTo("30.3");
            assertThat(embedded(workbook)).isEqualTo("Total: 30.30"); // scale of the data is preserved in text
        }
    }

    @Test
    void doublesAreAddedAsDecimalsToo() throws Exception {
        try (Workbook workbook = render(List.of(0.1d, 0.1d, 0.1d))) {
            assertThat(total(workbook).getNumericCellValue()).isEqualTo(0.3);
            assertThat(embedded(workbook)).isEqualTo("Total: 0.3");
        }
    }

    @Test
    void largeTotalsAreNumericAndNeverScientificNotation() throws Exception {
        try (Workbook workbook = render(List.of(bd("6250000.00"), bd("6250000.00")))) {
            assertThat(total(workbook).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(total(workbook).getNumericCellValue()).isEqualTo(12_500_000.0);
            assertThat(embedded(workbook)).isEqualTo("Total: 12500000.00").doesNotContain("E");
        }
    }

    @Test
    void integerValuesStillSum() throws Exception {
        try (Workbook workbook = render(List.of(1, 2L, (short) 3, (byte) 4))) {
            assertThat(total(workbook).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(total(workbook).getNumericCellValue()).isEqualTo(10.0);
            assertThat(embedded(workbook)).isEqualTo("Total: 10");
        }
    }

    @Test
    void mixedScalesKeepTheLargestScale() throws Exception {
        try (Workbook workbook = render(List.of(bd("1.005"), bd("2.10"), 3))) {
            assertThat(total(workbook).getNumericCellValue()).isEqualTo(6.105);
            assertThat(embedded(workbook)).isEqualTo("Total: 6.105");
        }
    }

    @Test
    void aTotalADoubleCannotHoldExactlyIsWrittenAsExactText() throws Exception {
        try (Workbook workbook = render(List.of(bd("12345678901234567.89"), bd("0.01")))) {
            assertThat(total(workbook).getCellType()).isEqualTo(CellType.STRING);
            assertThat(total(workbook).getStringCellValue()).isEqualTo("12345678901234567.90");
        }
    }

    // ------------------------------------------------------------ null / missing / invalid keep their behaviour

    @Test
    void nullAndMissingValuesAreIgnored() throws Exception {
        List<Object> values = new ArrayList<>();
        values.add(bd("5.50"));
        values.add(null);
        values.add(MISSING);
        values.add(bd("1.50"));
        try (Workbook workbook = render(values)) {
            assertThat(total(workbook).getNumericCellValue()).isEqualTo(7.0);
            assertThat(embedded(workbook)).isEqualTo("Total: 7.00");
        }
    }

    @Test
    void anEmptyOrMissingTableTotalsZero() throws Exception {
        try (Workbook workbook = render(List.of())) {
            assertThat(total(workbook).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(total(workbook).getNumericCellValue()).isZero();
            assertThat(embedded(workbook)).isEqualTo("Total: 0");
        }
    }

    @Test
    void nonNumericValuesAreIgnoredAndNumericStringsAreSummed() throws Exception {
        try (Workbook workbook = render(List.of("abc", "", "NaN", "Infinity", Boolean.TRUE, "1.5", "  2 ",
                Double.NaN, Double.POSITIVE_INFINITY))) {
            assertThat(total(workbook).getNumericCellValue()).isEqualTo(3.5);
            assertThat(embedded(workbook)).isEqualTo("Total: 3.5");
        }
    }
}
