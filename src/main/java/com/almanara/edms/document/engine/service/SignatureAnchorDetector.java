package com.almanara.edms.document.engine.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

/**
 * Finds the "Authorized Signature" section in an uploaded Excel or Word
 * template so the UI Mapper flow can inject a {{signature}} token there
 * without asking the user to click a cell.
 *
 * Detection is label-based (case-insensitive, tolerant of extra spaces)
 * rather than position-based, because the label's row varies between
 * templates. If multiple matches exist, the LAST one wins — the signature
 * block is conventionally at the bottom of the document.
 *
 * If no anchor is found, the caller (TemplateMappingService) falls back to
 * the user's explicit {@code signatureLocation} if they provided one, or
 * skips signature injection entirely.
 */
@Slf4j
@Service
public class SignatureAnchorDetector {

    private static final Pattern ANCHOR_TEXT =
            Pattern.compile("authorized\\s+signature", Pattern.CASE_INSENSITIVE);

    /** How many rows below the anchor the token goes. 1 = immediately below. */
    private static final int ROWS_BELOW_ANCHOR = 1;

    // ==================== Excel ====================

    /**
     * @return a location string ("SheetName!A1") pointing at the cell just
     *         below the "Authorized Signature" label, or {@code null} if no
     *         anchor is found.
     *
     * Scans every sheet, top to bottom, and keeps overwriting the result on
     * each match — so the last occurrence in the whole workbook wins, not
     * just the last occurrence within whichever sheet is iterated first.
     * (The previous version returned as soon as it found a match scanning
     * bottom-to-top within a single sheet, so on a multi-sheet template it
     * could stop at the first sheet that had a match instead of the
     * document's true last one.)
     */
    public String detectExcelAnchor(Workbook workbook) {
        if (workbook == null) {
            return null;
        }
        String lastLocation = null;
        int lastLabelRow = -1;

        for (Sheet sheet : workbook) {
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (cell.getCellType() != CellType.STRING) {
                        continue;
                    }
                    String v = cell.getStringCellValue();
                    if (v == null || !ANCHOR_TEXT.matcher(v).find()) {
                        continue;
                    }

                    int anchorRow = row.getRowNum();
                    int anchorCol = cell.getColumnIndex();

                    // If the label sits inside a merged region, use that
                    // region's anchor column so the token lands centered
                    // under the whole block.
                    CellRangeAddress merged = findMergedRegion(sheet, anchorRow, anchorCol);
                    if (merged != null) {
                        anchorCol = merged.getFirstColumn();
                    }

                    int tokenRow = anchorRow + ROWS_BELOW_ANCHOR;
                    String ref = new CellReference(tokenRow, anchorCol).formatAsString();
                    lastLocation = sheet.getSheetName() + "!" + ref;
                    lastLabelRow = anchorRow;
                }
            }
        }

        if (lastLocation != null) {
            log.info("Detected Excel signature anchor at {} (label row {})",
                    lastLocation, lastLabelRow + 1);
        } else {
            log.debug("No Excel signature anchor found — template has no 'Authorized Signature' label.");
        }
        return lastLocation;
    }

    private CellRangeAddress findMergedRegion(Sheet sheet, int rowIndex, int colIndex) {
        for (CellRangeAddress region : sheet.getMergedRegions()) {
            if (region.isInRange(rowIndex, colIndex)) {
                return region;
            }
        }
        return null;
    }

    // ==================== Word ====================

    /**
     * @return a location string ("P:12") pointing at the body paragraph
     *         immediately AFTER the one containing "Authorized Signature",
     *         or {@code null} if no anchor is found.
     *
     * The new paragraph is where the {{signature}} token gets written; at
     * render time the stamper swaps it for the picture in place.
     */
    public String detectWordAnchor(byte[] docxBytes) throws IOException {
        if (docxBytes == null || docxBytes.length == 0) {
            return null;
        }
        try (ByteArrayInputStream bais = new ByteArrayInputStream(docxBytes);
            XWPFDocument doc = new XWPFDocument(bais)) {

            List<IBodyElement> elements = doc.getBodyElements();
            int lastMatchIdx = -1;
            for (int i = 0; i < elements.size(); i++) {
                if (!(elements.get(i) instanceof XWPFParagraph p)) {
                    continue;
                }
                String text = p.getText();
                if (text != null && ANCHOR_TEXT.matcher(text).find()) {
                    lastMatchIdx = i;
                }
            }
            if (lastMatchIdx < 0) {
                log.debug("No Word signature anchor found.");
                return null;
            }

            // Prefer the paragraph AFTER the label (a fresh, likely-empty
            // one). If the label is the last body element, fall back to
            // the label paragraph itself; the mapper will then replace
            // the label's runs, which is still usable.
            int targetIdx = lastMatchIdx + 1;
            if (targetIdx >= elements.size() || !(elements.get(targetIdx) instanceof XWPFParagraph)) {
                targetIdx = lastMatchIdx;
            }

            String location = "P:" + targetIdx;
            log.info("Detected Word signature anchor at {} (label idx {})",
                    location, lastMatchIdx);
            return location;
        }
    }

    // ==================== Debug helpers ====================

    /**
     * Returns all matches — useful for diagnostics when the auto-anchor
     * needs to be reviewed by a human. Not called from production code.
     */
    public List<String> findAllExcelAnchors(Workbook workbook) {
        List<String> hits = new ArrayList<>();
        if (workbook == null) return hits;
        for (Sheet sheet : workbook) {
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (cell.getCellType() != CellType.STRING) continue;
                    String v = cell.getStringCellValue();
                    if (v != null && ANCHOR_TEXT.matcher(v).find()) {
                        hits.add(sheet.getSheetName() + "!"
                                + new CellReference(row.getRowNum(), cell.getColumnIndex())
                                        .formatAsString());
                    }
                }
            }
        }
        return hits;
    }
}