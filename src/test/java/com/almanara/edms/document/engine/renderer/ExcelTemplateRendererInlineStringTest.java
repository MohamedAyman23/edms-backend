package com.almanara.edms.document.engine.renderer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagingURIHelper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.file.service.FileStorageService;

/**
 * Templates whose cells are inline strings ({@code t="inlineStr"}, the text in {@code <is>}). POI's
 * {@code XSSFCell.setCellValue} only sets {@code <v>} on such a cell and leaves {@code <is>} in place, which readers
 * (POI included) show first, so a replaced token stayed visible (Phase 1 E2E, cell C2).
 */
class ExcelTemplateRendererInlineStringTest {

    private static final String SHEET_XML = "/xl/worksheets/sheet1.xml";

    private final ExcelTemplateRenderer renderer = new ExcelTemplateRenderer(mock(FileStorageService.class),
            new ExcelWorkbookService(), new ExcelTemplateMetadataService());

    @Test
    void inlineStringTokensAreReplacedInTheVisibleText() throws Exception {
        byte[] template = inlineStringTemplate();

        // the fixture really holds inline strings: SXSSF without a shared strings table writes t="inlineStr"
        String templateXml = sheetXml(template);
        for (String ref : List.of("A1", "A2", "A3", "A4")) {
            assertThat(cellXml(templateXml, ref)).as("template cell " + ref).contains("t=\"inlineStr\"")
                    .contains("<is>");
        }
        assertThat(cellXml(templateXml, "A1")).contains("{{document.number}}");

        DocumentContext context = new DocumentContext("PX1-000042", "E2EX", "Packing List", "DRAFT", "V1.0",
                Instant.now(), Map.of(),
                List.of(new TableData("items", List.of(Map.of("name", "E2E-BL-0001", "qty", 7)))), Map.of());
        byte[] rendered = renderer.renderBytes(template, context);

        try (XSSFWorkbook result = new XSSFWorkbook(new ByteArrayInputStream(rendered))) {
            Sheet sheet = result.getSheet("S");
            Cell number = sheet.getRow(0).getCell(0);
            assertThat(number.getStringCellValue()).isEqualTo("PX1-000042");
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).isEqualTo("BL: E2E-BL-0001");
            Cell qty = sheet.getRow(2).getCell(0);
            assertThat(qty.getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(qty.getNumericCellValue()).isEqualTo(7.0);
            assertThat(sheet.getRow(3).getCell(0).getStringCellValue()).isEqualTo("Label");
            // the replaced cell keeps its template style
            assertThat(result.getFontAt(number.getCellStyle().getFontIndex()).getBold()).isTrue();
        }

        String outputXml = sheetXml(rendered);
        assertThat(outputXml).doesNotContain("{{");
        for (String ref : List.of("A1", "A2", "A3")) {
            assertThat(cellXml(outputXml, ref)).as("rendered cell " + ref).doesNotContain("<is>")
                    .doesNotContain("inlineStr");
        }
        assertThat(cellXml(outputXml, "A1")).contains("t=\"s\"");
        assertThat(cellXml(outputXml, "A2")).contains("t=\"s\"");
        // a cell without a token is not touched: it stays an inline string
        assertThat(cellXml(outputXml, "A4")).contains("t=\"inlineStr\"").contains("Label");
    }

    /** A1 sole document token (bold), A2 text with a token, A3 sole numeric token, A4 plain text: all inline strings. */
    private static byte[] inlineStringTemplate() throws Exception {
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("S");
            Font bold = workbook.createFont();
            bold.setBold(true);
            CellStyle boldStyle = workbook.createCellStyle();
            boldStyle.setFont(bold);
            String[] texts = { "{{document.number}}", "BL: {{items.name}}", "{{items.qty}}", "Label" };
            for (int i = 0; i < texts.length; i++) {
                Row row = sheet.createRow(i);
                Cell cell = row.createCell(0);
                cell.setCellValue(texts[i]);
                if (i == 0) {
                    cell.setCellStyle(boldStyle);
                }
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    /** Read through OPC: SXSSF's zip entries carry their sizes in data descriptors, which ZipInputStream rejects. */
    private static String sheetXml(byte[] xlsx) throws Exception {
        try (OPCPackage pkg = OPCPackage.open(new ByteArrayInputStream(xlsx));
                InputStream in = pkg.getPart(PackagingURIHelper.createPartName(SHEET_XML)).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The {@code <c>} element of one cell, self-closing or not. */
    private static String cellXml(String sheetXml, String ref) {
        Matcher m = Pattern.compile("<c r=\"" + ref + "\"[^>]*?(?:/>|>.*?</c>)", Pattern.DOTALL).matcher(sheetXml);
        assertThat(m.find()).as("cell " + ref + " present").isTrue();
        return m.group();
    }
}
