package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.util.Units;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFDrawing;
import org.apache.poi.xssf.usermodel.XSSFPicture;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/**
 * spec 005: an Excel signature fills its target box (the merged region holding the token, else 3 columns × 4 rows),
 * measured from real column widths and row heights, keeping its aspect ratio, centred and never overflowing.
 */
class SignatureStamperExcelSizingTest {

    private final SignatureStamper stamper = new SignatureStamper();

    /** The Packing List signature block: G20:K21, columns G..K of uneven widths, two 18 pt rows. */
    private static final CellRangeAddress MERGED = new CellRangeAddress(19, 20, 6, 10);

    // ------------------------------------------------------------ merged target

    @Test
    void aWideImageIsWidthLimitedAndKeepsItsAspectRatio() throws Exception {
        Placement p = stamp(mergedTemplate(), png(1600, 100));

        assertThat(p.width()).isCloseTo(p.boxWidth(), within(2L));
        assertThat(p.height()).isLessThan(p.boxHeight());
        assertThat((double) p.width() / p.height()).isCloseTo(16.0, within(0.05));
    }

    @Test
    void aTallImageIsHeightLimitedAndKeepsItsAspectRatio() throws Exception {
        Placement p = stamp(mergedTemplate(), png(100, 400));

        assertThat(p.height()).isCloseTo(p.boxHeight(), within(2L));
        assertThat(p.width()).isLessThan(p.boxWidth());
        assertThat((double) p.width() / p.height()).isCloseTo(0.25, within(0.001));
    }

    @Test
    void theImageIsCentredInTheMergedTarget() throws Exception {
        Placement tall = stamp(mergedTemplate(), png(100, 400));
        assertThat(tall.left()).isCloseTo(tall.boxWidth() - tall.right(), within(2L));
        assertThat(tall.left()).isGreaterThan(0L);

        Placement wide = stamp(mergedTemplate(), png(1600, 100));
        assertThat(wide.top()).isCloseTo(wide.boxHeight() - wide.bottom(), within(2L));
        assertThat(wide.top()).isGreaterThan(0L);
    }

    @Test
    void theImageNeverLeavesTheMergedTarget() throws Exception {
        for (byte[] image : List.of(png(1600, 100), png(100, 400), png(300, 300), png(400, 100))) {
            Placement p = stamp(mergedTemplate(), image);

            assertThat((int) p.anchor().getCol1()).isBetween(MERGED.getFirstColumn(), MERGED.getLastColumn());
            assertThat((int) p.anchor().getCol2()).isBetween(MERGED.getFirstColumn(), MERGED.getLastColumn());
            assertThat(p.anchor().getRow1()).isBetween(MERGED.getFirstRow(), MERGED.getLastRow());
            assertThat(p.anchor().getRow2()).isBetween(MERGED.getFirstRow(), MERGED.getLastRow());
            assertThat(p.left()).isGreaterThanOrEqualTo(0L);
            assertThat(p.top()).isGreaterThanOrEqualTo(0L);
            assertThat(p.right()).isLessThanOrEqualTo(p.boxWidth());
            assertThat(p.bottom()).isLessThanOrEqualTo(p.boxHeight());
        }
    }

    // ------------------------------------------------------------ fallback target

    @Test
    void withoutAMergedRegionTheThreeByFourBoxIsTheTarget() throws Exception {
        XSSFWorkbook wb = new XSSFWorkbook();
        XSSFSheet sheet = wb.createSheet("S");
        sheet.createRow(1).createCell(1).setCellValue("{{signature}}"); // B2; rows 3-5 do not exist
        CellRangeAddress fallback = new CellRangeAddress(1, 4, 1, 3);   // B2:D5
        long defaultRow = Math.round(sheet.getDefaultRowHeightInPoints() * Units.EMU_PER_POINT);

        Placement p = stamp(wb, png(300, 100), fallback);

        assertThat((int) p.anchor().getCol1()).isBetween(1, 3);
        assertThat((int) p.anchor().getCol2()).isBetween(1, 3);
        assertThat(p.anchor().getRow1()).isBetween(1, 4);
        assertThat(p.anchor().getRow2()).isBetween(1, 4);
        assertThat(p.right()).isLessThanOrEqualTo(p.boxWidth());
        assertThat(p.bottom()).isLessThanOrEqualTo(p.boxHeight());
        assertThat((double) p.width() / p.height()).isCloseTo(3.0, within(0.01));
        // the default row height of the missing rows counts towards the box
        assertThat(p.boxHeight()).isEqualTo(4 * defaultRow);
    }

    // ------------------------------------------------------------ unchanged behaviour

    @Test
    void aWorkbookWithoutTheTokenIsReturnedUnchanged() throws Exception {
        XSSFWorkbook wb = new XSSFWorkbook();
        wb.createSheet("S").createRow(0).createCell(0).setCellValue("no signature here");
        byte[] input = bytes(wb);

        assertThat(stamper.stampExcel(input, png(100, 50))).isSameAs(input);
    }

    @Test
    void everyTokenIsClearedAndReplacedByOnePicture() throws Exception {
        XSSFWorkbook wb = new XSSFWorkbook();
        XSSFSheet sheet = wb.createSheet("S");
        sheet.createRow(0).createCell(0).setCellValue("{{signature}}");
        sheet.createRow(10).createCell(4).setCellValue("{{signature}}");

        try (XSSFWorkbook out = new XSSFWorkbook(
                new ByteArrayInputStream(stamper.stampExcel(bytes(wb), png(120, 40))))) {
            XSSFSheet result = out.getSheet("S");
            assertThat(result.getRow(0).getCell(0).getCellType()).isEqualTo(CellType.BLANK);
            assertThat(result.getRow(10).getCell(4).getCellType()).isEqualTo(CellType.BLANK);
            assertThat(result.getDrawingPatriarch().getShapes()).hasSize(2)
                    .allMatch(shape -> shape instanceof XSSFPicture);
        }
    }

    // ------------------------------------------------------------ helpers

    private static XSSFWorkbook mergedTemplate() {
        XSSFWorkbook wb = new XSSFWorkbook();
        XSSFSheet sheet = wb.createSheet("Packing List");
        double[] widths = { 13.29, 6.86, 7.29, 10.29, 16.29 }; // G..K, in characters
        for (int i = 0; i < widths.length; i++) {
            sheet.setColumnWidth(MERGED.getFirstColumn() + i, (int) Math.round(widths[i] * 256));
        }
        for (int r = MERGED.getFirstRow(); r <= MERGED.getLastRow(); r++) {
            sheet.createRow(r).setHeightInPoints(18f);
        }
        sheet.getRow(MERGED.getFirstRow()).createCell(MERGED.getFirstColumn()).setCellValue("{{signature}}");
        sheet.addMergedRegion(MERGED);
        Row below = sheet.createRow(MERGED.getLastRow() + 1);
        below.createCell(MERGED.getFirstColumn()).setCellValue("ALMANARA FOR AGRICULTURAL CROPS");
        return wb;
    }

    private Placement stamp(XSSFWorkbook template, byte[] image) throws Exception {
        return stamp(template, image, MERGED);
    }

    /** Stamps and measures the single picture against {@code box}, all positions in EMU relative to the box. */
    private Placement stamp(XSSFWorkbook template, byte[] image, CellRangeAddress box) throws Exception {
        try (XSSFWorkbook out = new XSSFWorkbook(new ByteArrayInputStream(stamper.stampExcel(bytes(template), image)))) {
            XSSFSheet sheet = out.getSheetAt(0);
            XSSFDrawing drawing = sheet.getDrawingPatriarch();
            assertThat(drawing.getShapes()).hasSize(1);
            XSSFClientAnchor anchor = ((XSSFPicture) drawing.getShapes().get(0)).getClientAnchor();

            long boxWidth = columnsWidth(sheet, box.getFirstColumn(), box.getLastColumn() + 1);
            long boxHeight = rowsHeight(sheet, box.getFirstRow(), box.getLastRow() + 1);
            long left = columnsWidth(sheet, box.getFirstColumn(), anchor.getCol1()) + anchor.getDx1();
            long right = columnsWidth(sheet, box.getFirstColumn(), anchor.getCol2()) + anchor.getDx2();
            long top = rowsHeight(sheet, box.getFirstRow(), anchor.getRow1()) + anchor.getDy1();
            long bottom = rowsHeight(sheet, box.getFirstRow(), anchor.getRow2()) + anchor.getDy2();
            return new Placement(anchor, boxWidth, boxHeight, left, right, top, bottom);
        }
    }

    private static long columnsWidth(XSSFSheet sheet, int from, int to) {
        long total = 0;
        for (int c = from; c < to; c++) {
            total += Math.round(sheet.getColumnWidthInPixels(c) * Units.EMU_PER_PIXEL);
        }
        return total;
    }

    private static long rowsHeight(XSSFSheet sheet, int from, int to) {
        long total = 0;
        for (int r = from; r < to; r++) {
            Row row = sheet.getRow(r);
            float points = row != null ? row.getHeightInPoints() : sheet.getDefaultRowHeightInPoints();
            total += Math.round(points * Units.EMU_PER_POINT);
        }
        return total;
    }

    private static byte[] png(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        }
    }

    private static byte[] bytes(XSSFWorkbook wb) throws Exception {
        try (wb; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.write(out);
            return out.toByteArray();
        }
    }

    private record Placement(XSSFClientAnchor anchor, long boxWidth, long boxHeight, long left, long right, long top,
            long bottom) {
        long width() {
            return right - left;
        }

        long height() {
            return bottom - top;
        }
    }
}
