package com.almanara.edms.document.engine.service;

import com.almanara.edms.document.template.dto.*;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class ExcelTemplateStructureService {

    private static final String METADATA_SHEET = "_EDMS_META";

    private final DataFormatter formatter = new DataFormatter();

    /**
     * Extracts the structure of the Excel template.
     */
    public WorkbookStructureDto extractStructure(Workbook workbook) {

        List<SheetStructureDto> sheets = new ArrayList<>();

        for (Sheet sheet : workbook) {

            if (METADATA_SHEET.equals(sheet.getSheetName())) {
                continue;
            }

            sheets.add(buildSheet(sheet));
        }

        return new WorkbookStructureDto(sheets);
    }

    /**
     * Builds the structure of a single sheet.
     */
    private SheetStructureDto buildSheet(Sheet sheet) {

        List<RowStructureDto> rows = new ArrayList<>();

        int maxColumns = 0;

        for (Row row : sheet) {

            rows.add(buildRow(row));

            if (row.getLastCellNum() > maxColumns) {
                maxColumns = row.getLastCellNum();
            }
        }

        List<MergedRegionDto> merges = sheet.getMergedRegions()
                .stream()
                .map(region -> new MergedRegionDto(
                        region.getFirstRow(),
                        region.getLastRow(),
                        region.getFirstColumn(),
                        region.getLastColumn()))
                .toList();

        return new SheetStructureDto(
                sheet.getSheetName(),
                sheet.getLastRowNum() + 1,
                maxColumns,
                rows,
                merges
        );
    }

    /**
     * Builds the structure of a single row.
     */
    private RowStructureDto buildRow(Row row) {

        List<CellStructureDto> cells = new ArrayList<>();

        for (Cell cell : row) {
            cells.add(buildCell(cell));
        }

        return new RowStructureDto(
                row.getRowNum(),
                row.getHeight(),
                row.getZeroHeight(),
                cells
        );
    }

    /**
     * Builds the structure of a single cell.
     */
    private CellStructureDto buildCell(Cell cell) {

        CellStyle style = cell.getCellStyle();

        String value = formatter.formatCellValue(cell);

        Font font =
                cell.getSheet()
                        .getWorkbook()
                        .getFontAt(style.getFontIndex());

        return new CellStructureDto(
                cell.getRowIndex(),
                cell.getColumnIndex(),

                value,

                extractBackgroundColor(style),
                extractFontColor(font),

                font.getBold(),
                font.getItalic(),

                style.getAlignment().name(),
                style.getVerticalAlignment().name(),

                style.getBorderTop() != BorderStyle.NONE,
                style.getBorderBottom() != BorderStyle.NONE,
                style.getBorderLeft() != BorderStyle.NONE,
                style.getBorderRight() != BorderStyle.NONE
        );
    }

    /**
     * Extracts the background color from a cell style.
     */
    private String extractBackgroundColor(CellStyle style) {

        try {

            if (style instanceof org.apache.poi.xssf.usermodel.XSSFCellStyle xssfStyle) {

                XSSFColor color = xssfStyle.getFillForegroundColorColor();

                if (color == null || color.getRGB() == null) {
                    return null;
                }

                byte[] rgb = color.getRGB();

                return String.format(
                        "#%02X%02X%02X",
                        rgb[0] & 0xFF,
                        rgb[1] & 0xFF,
                        rgb[2] & 0xFF
                );
            }

        } catch (Exception ignored) {
        }

        return null;
    }

    /**
     * Extracts the font color from a font.
     */
    private String extractFontColor(Font font) {

        return String.valueOf(font.getColor());
    }
}