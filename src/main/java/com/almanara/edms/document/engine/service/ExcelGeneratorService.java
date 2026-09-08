package com.almanara.edms.document.engine.service;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.temporal.Temporal;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.dto.TableData;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class ExcelGeneratorService {

    private static final int DEFAULT_COLUMN_WIDTH = 4000;

    /**
     * Generates an Excel file from the provided document context.
     * @param context The document context containing the data to be included in the Excel file.
     * @return The generated Excel file as a byte array.
     * @throws Exception If there is an error during the Excel generation process.
     */
    public byte[] generateExcel(DocumentContext context) {
        try (Workbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {

            for (TableData table : context.tables()) {
                String sheetName = table.tableName().length() > 31
                        ? table.tableName().substring(0, 31)
                        : table.tableName();
                Sheet sheet = workbook.createSheet(sheetName);

                if (!table.rows().isEmpty()) {
                    Map<String, Object> firstRow = table.rows().get(0);
                    List<String> headers = firstRow.keySet().stream().toList();

                    Row headerRow = sheet.createRow(0);
                    CellStyle headerStyle = createHeaderStyle(workbook);

                    for (int i = 0; i < headers.size(); i++) {
                        Cell cell = headerRow.createCell(i);
                        cell.setCellValue(headers.get(i));
                        cell.setCellStyle(headerStyle);
                        sheet.setColumnWidth(i, DEFAULT_COLUMN_WIDTH);
                    }

                    for (int rowIdx = 0; rowIdx < table.rows().size(); rowIdx++) {
                        Row row = sheet.createRow(rowIdx + 1);
                        Map<String, Object> rowData = table.rows().get(rowIdx);
                        for (int colIdx = 0; colIdx < headers.size(); colIdx++) {
                            Object value = rowData.get(headers.get(colIdx));
                            Cell cell = row.createCell(colIdx);
                            setCellValue(cell, value);
                        }
                    }

                    // intentionally NOT calling sheet.autoSizeColumn() here.
                    // It depends on AWT font metrics, which frequently fails or
                    // silently misbehaves on headless/slim container images
                    // without fontconfig installed. The fixed width set above
                    // is a safer default for a server deployment. If you've
                    // confirmed fontconfig is present in your runtime image and
                    // want content-fitted columns, autoSizeColumn can be
                    // reintroduced here.
                }
            }

            workbook.write(outputStream);
            return outputStream.toByteArray();

        } catch (Exception e) {
            log.error("Excel generation failed", e);
            throw new RuntimeException("Failed to generate Excel: " + e.getMessage());
        }
    }

    /**
     * Writes typed values instead of always calling toString() — otherwise
     * every column (amounts, dates, quantities) lands as left-aligned text
     * in the spreadsheet: no sorting, no summing, no numeric formatting for
     * the recipient. Falls back to string for anything not explicitly
     * handled, so no value type causes a hard failure.
     * @param cell The cell to set the value for.
     * @param value The value to set in the cell.
     */
    private void setCellValue(Cell cell, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof BigDecimal bd) {
            cell.setCellValue(bd.doubleValue());
        } else if (value instanceof Number n) {
            cell.setCellValue(n.doubleValue());
        } else if (value instanceof Boolean b) {
            cell.setCellValue(b);
        } else if (value instanceof java.util.Date d) {
            cell.setCellValue(d);
        } else if (value instanceof Temporal) {
            // LocalDate / LocalDateTime / Instant etc. — POI has no single
            // setCellValue overload for java.time types across all of
            // these, so render as ISO-8601 text rather than risk an
            // unsupported-type exception. Still far more useful/consistent
            // than the previous default toString() on every type.
            cell.setCellValue(value.toString());
        } else {
            cell.setCellValue(value.toString());
        }
    }

    /**
     * Creates a header cell style.
     * @param workbook The workbook to create the style for.
     * @return The created cell style.
     */
    private CellStyle createHeaderStyle(Workbook workbook) {
        CellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        style.setFont(font);
        style.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        return style;
    }
}