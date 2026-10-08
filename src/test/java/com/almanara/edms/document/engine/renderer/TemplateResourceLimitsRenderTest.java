package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateBlock;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService.ExcelTemplateMetadata;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.file.service.FileStorageService;

/** E8a: unsafe archives, over-long/deep formulas and JVM resource errors are rejected as template limit violations. */
class TemplateResourceLimitsRenderTest {

    private final long originalEntrySize = ZipSecureFile.getMaxEntrySize();
    private final long originalTextSize = ZipSecureFile.getMaxTextSize();

    private final ExcelTemplateMetadataService metadata = new ExcelTemplateMetadataService();
    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
            new ExcelWorkbookService(), metadata);
    private final WordFileTemplateRenderer wordRenderer = new WordFileTemplateRenderer(mock(FileStorageService.class));

    @AfterEach
    void restoreZipLimits() {
        PoiResourceLimits.apply(originalEntrySize, originalTextSize);
    }

    // ------------------------------------------------------------ fixtures

    private DocumentContext context() {
        List<Map<String, Object>> rows = List.of(Map.of("name", "a", "qty", 1), Map.of("name", "b", "qty", 2));
        return new DocumentContext("N1", "INV", "Invoice", "DRAFT", "V1.0", Instant.now(), Map.of(),
                List.of(new TableData("items", rows)), Map.of());
    }

    /** Sheet S: A1 = "hello", B1 = formula 1+1, and a one-row block {{items.name}} / {{items.qty}} at row 3. */
    private byte[] template(String extraFormula) throws Exception {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("S");
            sheet.createRow(0).createCell(0).setCellValue("hello");
            sheet.getRow(0).createCell(1).setCellFormula("1+1");
            sheet.createRow(2).createCell(0).setCellValue("{{items.name}}");
            sheet.getRow(2).createCell(1).setCellValue("{{items.qty}}");
            if (extraFormula != null) {
                sheet.getRow(2).createCell(2).setCellFormula(extraFormula);
            }
            metadata.writeMetadata(workbook,
                    new ExcelTemplateMetadata(1, List.of(new ExcelTemplateBlock("S", 2, 2, "items"))));
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private Map<String, byte[]> entries(byte[] zip) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                entries.put(e.getName(), in.readAllBytes());
            }
        }
        return entries;
    }

    private byte[] zip(Map<String, byte[]> entries) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (var e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    /** Replaces the {@code 1+1} formula of B1 in the sheet XML, bypassing POI's own formula parser. */
    private byte[] withRawFormula(byte[] xlsx, String formula) throws Exception {
        Map<String, byte[]> entries = entries(xlsx);
        String sheetXml = new String(entries.get("xl/worksheets/sheet1.xml"), StandardCharsets.UTF_8);
        assertThat(sheetXml).contains("<f>1+1</f>");
        entries.put("xl/worksheets/sheet1.xml",
                sheetXml.replace("<f>1+1</f>", "<f>" + formula + "</f>").getBytes(StandardCharsets.UTF_8));
        return zip(entries);
    }

    private byte[] withEntry(byte[] ooxml, String name, byte[] content) throws Exception {
        Map<String, byte[]> entries = entries(ooxml);
        entries.put(name, content);
        return zip(entries);
    }

    private byte[] incompressible(int size) {
        byte[] bytes = new byte[size];
        new Random(42).nextBytes(bytes);
        return bytes;
    }

    // ------------------------------------------------------------ unsafe ZIP

    @Test
    void aHighlyCompressedEntryIsRejectedByTheInflateRatioProtection() throws Exception {
        byte[] bomb = withEntry(template(null), "xl/zeros.bin", new byte[8 * 1024 * 1024]);
        assertThat(bomb.length).isLessThan(100 * 1024);

        assertThatThrownBy(() -> renderer.renderBytes(bomb, context()))
                .isInstanceOf(TemplateResourceLimitException.class);
    }

    @Test
    void anEntryOverTheConfiguredSizeCapIsRejected() throws Exception {
        PoiResourceLimits.apply(1_000_000, originalTextSize);
        byte[] big = withEntry(template(null), "xl/big.bin", incompressible(2_000_000));

        assertThatThrownBy(() -> renderer.renderBytes(big, context()))
                .isInstanceOf(TemplateResourceLimitException.class);
    }

    @Test
    void aWordTemplateWithAnUnsafeEntryIsRejectedToo() throws Exception {
        byte[] docx;
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("{{document.number}}");
            doc.write(out);
            docx = out.toByteArray();
        }
        byte[] bomb = withEntry(docx, "word/zeros.bin", new byte[8 * 1024 * 1024]);

        assertThatThrownBy(() -> wordRenderer.renderBytes(bomb, context()))
                .isInstanceOf(TemplateResourceLimitException.class);
    }

    @Test
    void theLimitIsNotHitByANormalTemplateEvenWithTheCapApplied() throws Exception {
        PoiResourceLimits.apply(100L * 1024 * 1024, originalTextSize);

        byte[] rendered = renderer.renderBytes(template(null), context());

        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(rendered))) {
            assertThat(workbook.getSheet("S").getRow(2).getCell(0).getStringCellValue()).isEqualTo("a");
        }
    }

    // ------------------------------------------------------------ formulas

    @Test
    void anOverLongCellFormulaIsRejectedBeforeParsing() throws Exception {
        String formula = "1" + "+1".repeat(PoiResourceLimits.MAX_FORMULA_LENGTH);

        assertThatThrownBy(() -> renderer.renderBytes(withRawFormula(template(null), formula), context()))
                .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("S!B1")
                .hasMessageContaining("longer than");
    }

    @Test
    void aDeeplyNestedCellFormulaIsRejectedBeforeParsing() throws Exception {
        // 3,900 levels stay under the length limit, so it is the nesting rule that rejects the formula
        String formula = "(".repeat(3_900) + "1" + ")".repeat(3_900);
        assertThat(formula.length()).isLessThanOrEqualTo(PoiResourceLimits.MAX_FORMULA_LENGTH);

        assertThatThrownBy(() -> renderer.renderBytes(withRawFormula(template(null), formula), context()))
                .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("nested deeper");
    }

    @Test
    void anOverLongDefinedNameIsRejected() throws Exception {
        Map<String, byte[]> entries = entries(template(null));
        String workbookXml = new String(entries.get("xl/workbook.xml"), StandardCharsets.UTF_8);
        entries.put("xl/workbook.xml", workbookXml.replace("</sheets>", "</sheets><definedNames><definedName name=\"N\">"
                + "1" + "+1".repeat(PoiResourceLimits.MAX_FORMULA_LENGTH) + "</definedName></definedNames>")
                .getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> renderer.renderBytes(zip(entries), context()))
                .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("defined name N");
    }

    @Test
    void anOverLongFormulaTokenExpressionIsRejected() throws Exception {
        byte[] token;
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("S");
            sheet.createRow(0).createCell(0).setCellValue("{{items.qty}}");
            sheet.createRow(2).createCell(0)
                    .setCellValue("{{formula:SUM(@items.qty)" + "+1".repeat(PoiResourceLimits.MAX_FORMULA_LENGTH) + "}}");
            metadata.writeMetadata(workbook,
                    new ExcelTemplateMetadata(1, List.of(new ExcelTemplateBlock("S", 0, 0, "items"))));
            workbook.write(out);
            token = out.toByteArray();
        }

        assertThatThrownBy(() -> renderer.renderBytes(token, context()))
                .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("longer than");
    }

    @Test
    void normalFormulasStillRenderAndAreReanchored() throws Exception {
        // 30 levels of nesting and ~6,800 characters: both well inside the limits
        String nested = "(".repeat(30) + "B3*2" + ")".repeat(30);
        String longSum = "1" + "+1".repeat(3400);
        assertThat(longSum.length()).isLessThan(PoiResourceLimits.MAX_FORMULA_LENGTH);

        byte[] rendered = renderer.renderBytes(template(nested), context());
        byte[] renderedLong = renderer.renderBytes(template(longSum), context());

        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(rendered));
                Workbook longWorkbook = new XSSFWorkbook(new ByteArrayInputStream(renderedLong))) {
            Sheet sheet = workbook.getSheet("S");
            assertThat(sheet.getRow(2).getCell(0).getStringCellValue()).isEqualTo("a");
            assertThat(sheet.getRow(3).getCell(0).getStringCellValue()).isEqualTo("b");
            assertThat(sheet.getRow(3).getCell(2).getCellFormula()).isEqualTo(sheet.getRow(2).getCell(2)
                    .getCellFormula().replace("B3", "B4"));
            assertThat(sheet.getRow(0).getCell(1).getCellFormula()).isEqualTo("1+1");
            assertThat(longWorkbook.getSheet("S").getRow(3).getCell(2).getCellType()).isNotNull();
        }
    }

    // ------------------------------------------------------------ JVM resource errors

    @Test
    void aStackOverflowWhileRenderingBecomesATemplateLimitViolation() throws Exception {
        ExcelWorkbookService overflowing = mock(ExcelWorkbookService.class);
        when(overflowing.open(any(byte[].class))).thenThrow(new StackOverflowError());
        ExcelTemplateRenderer failing = new ExcelTemplateRenderer(mock(FileStorageService.class), overflowing,
                metadata);

        assertThatThrownBy(() -> failing.renderBytes(template(null), context()))
                .isInstanceOf(TemplateResourceLimitException.class).hasMessageContaining("too large or too complex")
                .hasCauseInstanceOf(StackOverflowError.class);
    }

    @Test
    void anOutOfMemoryErrorWhileRenderingBecomesATemplateLimitViolation() throws Exception {
        ExcelWorkbookService exhausted = mock(ExcelWorkbookService.class);
        when(exhausted.open(any(byte[].class))).thenThrow(new OutOfMemoryError("Java heap space"));
        ExcelTemplateRenderer failing = new ExcelTemplateRenderer(mock(FileStorageService.class), exhausted, metadata);

        assertThatThrownBy(() -> failing.renderBytes(template(null), context()))
                .isInstanceOf(TemplateResourceLimitException.class).hasCauseInstanceOf(OutOfMemoryError.class);
    }

    @Test
    void otherErrorsAreNotCaught() throws Exception {
        ExcelWorkbookService broken = mock(ExcelWorkbookService.class);
        when(broken.open(any(byte[].class))).thenThrow(new AssertionError("not a resource error"));
        ExcelTemplateRenderer failing = new ExcelTemplateRenderer(mock(FileStorageService.class), broken, metadata);

        assertThatThrownBy(() -> failing.renderBytes(template(null), context())).isInstanceOf(AssertionError.class);
    }
}
