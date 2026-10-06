package com.almanara.edms.document.engine.service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.Drawing;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.util.Units;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.Document;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.springframework.stereotype.Service;

import com.almanara.edms.document.engine.renderer.WordParagraphs;
import com.almanara.edms.document.signature.service.SignatureImageValidator;

import lombok.extern.slf4j.Slf4j;

/**
 * Replaces the {{signature}} token in a rendered Excel or Word file with
 * the actual signature image.
 *
 * Token-based rather than coordinate-based: the location stays entirely in
 * the template author's hands (auto-detected at mapping time, or manually
 * placed), it works identically for Excel and Word, and it survives the
 * LibreOffice→PDF conversion without any post-processing (the image ends up
 * embedded in the PDF as-is).
 */
@Slf4j
@Service
public class SignatureStamper {

    public static final String SIGNATURE_TOKEN = "{{signature}}";

    /** Default image size in Excel anchors — approximate 3 cols × 4 rows. */
    private static final int EXCEL_ANCHOR_COL_SPAN = 3;
    private static final int EXCEL_ANCHOR_ROW_SPAN = 4;

    /** Default image size in Word, in points. */
    private static final int WORD_IMAGE_WIDTH_PT = 140;
    private static final int WORD_IMAGE_HEIGHT_PT = 50;

    // ==================== Excel ====================

    /**
     * @param excelBytes  a rendered .xlsx containing {{signature}} somewhere
     * @param signatureImage raw PNG/JPEG bytes of the signature
     * @return the workbook with the token replaced by an embedded picture,
     *         or {@code excelBytes} unchanged if no token was present
     */
    public byte[] stampExcel(byte[] excelBytes, byte[] signatureImage) throws IOException {
        // Stored signatures may predate upload validation: never hand an unchecked image to POI/LibreOffice.
        int[] imageSize = SignatureImageValidator.validatedDimensions(signatureImage);
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(excelBytes));
            ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            int pictureType = detectImageType(signatureImage);
            CreationHelper helper = wb.getCreationHelper();

            // Registered lazily, the first time we actually find a token —
            // previously this was called unconditionally before the scan even
            // started, registering an orphaned picture resource on every call
            // that had nothing to stamp.
            Integer pictureIdx = null;
            boolean stamped = false;

            for (Sheet sheet : wb) {
                // Snapshot rows/cells before modifying drawings to avoid
                // iterator invalidation on the sheet's underlying XML tree.
                for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum(); r++) {
                    Row row = sheet.getRow(r);
                    if (row == null) {
                        continue;
                    }
                    for (int c = row.getFirstCellNum(); c < row.getLastCellNum(); c++) {
                        Cell cell = row.getCell(c);
                        if (cell == null || cell.getCellType() != CellType.STRING) {
                            continue;
                        }
                        String v = cell.getStringCellValue();
                        if (v == null || !v.contains(SIGNATURE_TOKEN)) {
                            continue;
                        }

                        if (pictureIdx == null) {
                            pictureIdx = wb.addPicture(signatureImage, pictureType);
                        }

                        // Clear the token so it doesn't render as text.
                        cell.setBlank();

                        Drawing<?> drawing = sheet.createDrawingPatriarch();
                        ClientAnchor anchor = helper.createClientAnchor();
                        CellRangeAddress box = targetBox(sheet, cell);
                        if (!(wb instanceof XSSFWorkbook)
                                || !fitInto(anchor, sheet, box, imageSize[0], imageSize[1])) {
                            // Offsets below are EMU (XSSF only); otherwise the image fills the box as before.
                            anchor.setCol1(box.getFirstColumn());
                            anchor.setRow1(box.getFirstRow());
                            anchor.setCol2(box.getLastColumn() + 1);
                            anchor.setRow2(box.getLastRow() + 1);
                        }

                        drawing.createPicture(anchor, pictureIdx);
                        stamped = true;
                    }
                }
            }

            if (!stamped) {
                log.debug("No {} token found in Excel — returning unchanged.", SIGNATURE_TOKEN);
                return excelBytes;
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    /**
     * The signature area: the merged region holding the token, or else the default box of
     * {@value #EXCEL_ANCHOR_COL_SPAN} columns × {@value #EXCEL_ANCHOR_ROW_SPAN} rows starting at the token cell.
     */
    private static CellRangeAddress targetBox(Sheet sheet, Cell cell) {
        for (CellRangeAddress merged : sheet.getMergedRegions()) {
            if (merged.isInRange(cell.getRowIndex(), cell.getColumnIndex())) {
                return merged;
            }
        }
        return new CellRangeAddress(cell.getRowIndex(), cell.getRowIndex() + EXCEL_ANCHOR_ROW_SPAN - 1,
                cell.getColumnIndex(), cell.getColumnIndex() + EXCEL_ANCHOR_COL_SPAN - 1);
    }

    /**
     * Anchors the image scaled to fit the box (aspect ratio kept) and centred in it, measured from the actual column
     * widths and row heights, in EMU. False when the box has no area.
     */
    private static boolean fitInto(ClientAnchor anchor, Sheet sheet, CellRangeAddress box, int imageWidth,
            int imageHeight) {
        long[] widths = new long[box.getLastColumn() - box.getFirstColumn() + 1];
        for (int i = 0; i < widths.length; i++) {
            widths[i] = Math.round(sheet.getColumnWidthInPixels(box.getFirstColumn() + i) * Units.EMU_PER_PIXEL);
        }
        long[] heights = new long[box.getLastRow() - box.getFirstRow() + 1];
        for (int i = 0; i < heights.length; i++) {
            Row row = sheet.getRow(box.getFirstRow() + i);
            float points = row != null ? row.getHeightInPoints() : sheet.getDefaultRowHeightInPoints();
            heights[i] = Math.round(points * Units.EMU_PER_POINT);
        }
        long boxWidth = sum(widths);
        long boxHeight = sum(heights);
        if (boxWidth <= 0 || boxHeight <= 0) {
            return false;
        }
        double scale = Math.min((double) boxWidth / imageWidth, (double) boxHeight / imageHeight);
        long width = Math.min(boxWidth, (long) Math.floor(imageWidth * scale));
        long height = Math.min(boxHeight, (long) Math.floor(imageHeight * scale));
        long left = (boxWidth - width) / 2;
        long top = (boxHeight - height) / 2;

        long[] start = locate(widths, left, false);
        long[] end = locate(widths, left + width, true);
        anchor.setCol1(box.getFirstColumn() + (int) start[0]);
        anchor.setDx1((int) start[1]);
        anchor.setCol2(box.getFirstColumn() + (int) end[0]);
        anchor.setDx2((int) end[1]);
        start = locate(heights, top, false);
        end = locate(heights, top + height, true);
        anchor.setRow1(box.getFirstRow() + (int) start[0]);
        anchor.setDy1((int) start[1]);
        anchor.setRow2(box.getFirstRow() + (int) end[0]);
        anchor.setDy2((int) end[1]);
        return true;
    }

    /**
     * {index, offset} of a position within consecutive sizes. An end position on a boundary stays in the cell before
     * it, so the anchor never reaches past the box.
     */
    private static long[] locate(long[] sizes, long position, boolean end) {
        long offset = position;
        for (int i = 0; i < sizes.length; i++) {
            if (offset < sizes[i] || (end && offset <= sizes[i]) || i == sizes.length - 1) {
                return new long[] { i, Math.min(offset, sizes[i]) };
            }
            offset -= sizes[i];
        }
        return new long[] { sizes.length - 1, sizes[sizes.length - 1] };
    }

    private static long sum(long[] values) {
        long total = 0;
        for (long value : values) {
            total += value;
        }
        return total;
    }

    // ==================== Word ====================

    public byte[] stampWord(byte[] docxBytes, byte[] signatureImage) throws IOException {
        SignatureImageValidator.validate(signatureImage);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docxBytes));
            ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            int pictureType = detectWordPictureType(signatureImage);
            boolean stamped = false;

            // Every paragraph the renderer fills tokens in: body, tables (nested too), headers, footers, text
            // boxes and block content controls.
            boolean[] found = { false };
            WordParagraphs.forEach(doc,
                    paragraph -> found[0] |= replaceInParagraphs(List.of(paragraph), signatureImage, pictureType));
            stamped |= found[0];

            if (!stamped) {
                log.debug("No {} token found in Word — returning unchanged.", SIGNATURE_TOKEN);
                return docxBytes;
            }
            doc.write(out);
            return out.toByteArray();
        }
    }

    private boolean replaceInParagraphs(List<XWPFParagraph> paragraphs,
                                        byte[] image, int type) {
        boolean any = false;
        for (XWPFParagraph p : paragraphs) {
            String text = p.getText();
            if (text == null || !text.contains(SIGNATURE_TOKEN)) {
                continue;
            }
            any = true;

            // Remove every run: Word routinely splits a token across runs
            // (spell-check markers, prior edits), so we can't assume the
            // token lives in one run.
            for (int i = p.getRuns().size() - 1; i >= 0; i--) {
                p.removeRun(i);
            }

            XWPFRun run = p.createRun();
            try {
                run.addPicture(
                        new ByteArrayInputStream(image),
                        type,
                        "signature.png",
                        Units.toEMU(WORD_IMAGE_WIDTH_PT),
                        Units.toEMU(WORD_IMAGE_HEIGHT_PT));
            } catch (IOException | InvalidFormatException e) {
                throw new IllegalStateException(
                        "Failed to embed signature into Word paragraph", e);
            }
        }
        return any;
    }

    // ==================== Image-type detection ====================

    private static int detectImageType(byte[] img) {
        if (img == null || img.length < 4) {
            return Workbook.PICTURE_TYPE_PNG;
        }
        // JPEG magic: FF D8 FF
        if ((img[0] & 0xFF) == 0xFF && (img[1] & 0xFF) == 0xD8 && (img[2] & 0xFF) == 0xFF) {
            return Workbook.PICTURE_TYPE_JPEG;
        }
        return Workbook.PICTURE_TYPE_PNG;
    }

    private static int detectWordPictureType(byte[] img) {
        if (img == null || img.length < 4) {
            return Document.PICTURE_TYPE_PNG;
        }
        if ((img[0] & 0xFF) == 0xFF && (img[1] & 0xFF) == 0xD8 && (img[2] & 0xFF) == 0xFF) {
            return Document.PICTURE_TYPE_JPEG;
        }
        return Document.PICTURE_TYPE_PNG;
    }
}