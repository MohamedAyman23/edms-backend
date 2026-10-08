package com.almanara.edms.document.engine.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Manages the hidden metadata sheet (`_EDMS_META`) inside an Excel workbook.
 * 
 * This metadata stores the definition of repeating blocks (table name,
 * sheet name, and row range) so that {@link ExcelTemplateRenderer} knows
 * which rows to clone when generating a document.
 * 
 * The metadata is stored as a JSON string in cell A1 of the hidden sheet.
 * The sheet is marked `VERY_HIDDEN` so it is not visible to end users.
 */
@Service
public class ExcelTemplateMetadataService {

        private static final String METADATA_SHEET = "_EDMS_META";

        // Instantiate ObjectMapper directly – avoids injection issues
        private final ObjectMapper objectMapper = new ObjectMapper();

        /**
         * Writes the given metadata to the workbook.
         * 
         * If the metadata sheet does not exist, it is created.
         * The sheet is protected (with no password) to prevent accidental edits,
         * and marked as VERY_HIDDEN.
         * 
         * @param workbook the Excel workbook
         * @param metadata the metadata to store
         * @throws IllegalStateException if JSON serialisation fails
         */
        public void writeMetadata(Workbook workbook, ExcelTemplateMetadata metadata) {
                if (workbook == null) {
                        throw new IllegalArgumentException("Workbook cannot be null.");
                }
                if (metadata == null) {
                        throw new IllegalArgumentException("Metadata cannot be null.");
                }
                // A block the renderer cannot find would only fail at generation time, after the template was
                // published: refuse it here instead of persisting it.
                for (ExcelTemplateBlock block : metadata.blocks() == null ? List.<ExcelTemplateBlock>of()
                                : metadata.blocks()) {
                        String blockSheet = block.sheet();
                        if (blockSheet == null || blockSheet.isBlank() || METADATA_SHEET.equals(blockSheet)
                                        || workbook.getSheet(blockSheet) == null) {
                                throw new IllegalArgumentException(
                                                "Repeating block sheet not found in the template: " + blockSheet);
                        }
                }

                Sheet sheet = workbook.getSheet(METADATA_SHEET);
                if (sheet == null) {
                        sheet = workbook.createSheet(METADATA_SHEET);
                }

                // Protect sheet (no password) to prevent accidental UI edits.
                // Programmatic writes are still allowed.
                sheet.protectSheet("");

                Row row = sheet.getRow(0);
                if (row == null) {
                        row = sheet.createRow(0);
                }

                Cell cell = row.getCell(0);
                if (cell == null) {
                        cell = row.createCell(0);
                }

                try {
                        String json = objectMapper.writeValueAsString(metadata);
                        cell.setCellValue(json);
                } catch (JsonProcessingException e) {
                        throw new IllegalStateException("Failed to serialize Excel template metadata.", e);
                }

                // Hide the sheet completely (not even visible in the UI sheet list).
                workbook.setSheetVisibility(workbook.getSheetIndex(sheet), SheetVisibility.VERY_HIDDEN);
        }

        /**
         * Reads the metadata from the workbook.
         * 
         * If the metadata sheet does not exist, or the cell is empty/invalid,
         * a default empty metadata object is returned (version=1, blocks=empty list).
         * 
         * @param workbook the Excel workbook
         * @return the metadata
         * @throws IllegalStateException if the JSON is malformed
         */
        public ExcelTemplateMetadata readMetadata(Workbook workbook) {
                if (workbook == null) {
                        throw new IllegalArgumentException("Workbook cannot be null.");
                }

                Sheet sheet = workbook.getSheet(METADATA_SHEET);
                if (sheet == null) {
                        return new ExcelTemplateMetadata(1, List.of());
                }

                Row row = sheet.getRow(0);
                if (row == null) {
                        return new ExcelTemplateMetadata(1, List.of());
                }

                Cell cell = row.getCell(0);
                if (cell == null || cell.getCellType() != CellType.STRING) {
                        return new ExcelTemplateMetadata(1, List.of());
                }

                String json = cell.getStringCellValue();
                if (json == null || json.isBlank()) {
                        return new ExcelTemplateMetadata(1, List.of());
                }

                try {
                        JsonNode root = objectMapper.readTree(json);
                        int version = root.path("version").asInt(1);
                        List<ExcelTemplateBlock> blocks = new ArrayList<>();

                        JsonNode blockNode = root.path("blocks");
                        if (blockNode.isArray()) {
                                for (JsonNode node : blockNode) {
                                        blocks.add(new ExcelTemplateBlock(
                                                        node.path("sheet").asText(),
                                                        node.path("startRow").asInt(),
                                                        node.path("endRow").asInt(),
                                                        node.path("table").asText()));
                                }
                        }

                        return new ExcelTemplateMetadata(version, blocks);

                } catch (JsonProcessingException e) {
                        throw new IllegalStateException("Invalid EDMS Excel metadata.", e);
                }
        }

        /**
         * Removes the metadata sheet entirely.
         * 
         * This is mainly used during development or when a template is deleted.
         * 
         * @param workbook the Excel workbook
         */
        public void removeMetadataSheet(Workbook workbook) {
                if (workbook == null) {
                        throw new IllegalArgumentException("Workbook cannot be null.");
                }
                int index = workbook.getSheetIndex(METADATA_SHEET);
                if (index >= 0) {
                        workbook.removeSheetAt(index);
                }
        }

        // ---------- Inner Data Records ----------

        /**
         * Container for template metadata.
         *
         * @param version metadata schema version (currently always 1)
         * @param blocks  list of repeating block definitions
         */
        public record ExcelTemplateMetadata(int version, List<ExcelTemplateBlock> blocks) {
        }

        /**
         * Definition of a single repeating block.
         *
         * @param sheet    name of the sheet containing the block
         * @param startRow 0‑based start row (inclusive)
         * @param endRow   0‑based end row (inclusive)
         * @param table    name of the database table associated with this block
         */
        public record ExcelTemplateBlock(String sheet, int startRow, int endRow, String table) {
        }
}