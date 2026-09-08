package com.almanara.edms.document.template.service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.document.engine.parser.ExcelTemplateAnalyzer;
import com.almanara.edms.document.engine.parser.PdfTemplateAnalyzer;
import com.almanara.edms.document.engine.parser.WordTemplateAnalyzer;
import com.almanara.edms.document.engine.renderer.WordRunTextUtil;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.document.template.dto.AnalyzeResponse;
import com.almanara.edms.document.template.dto.AvailableTable;
import com.almanara.edms.document.template.dto.BlockMapping;
import com.almanara.edms.document.template.dto.CollectionMapping;
import com.almanara.edms.document.template.dto.CreateFromMappingResponse;
import com.almanara.edms.document.template.dto.DetectedText;
import com.almanara.edms.document.template.dto.RuntimeMapping;
import com.almanara.edms.document.template.dto.SheetInfo;
import com.almanara.edms.document.template.dto.TemplateMappingRequest;
import com.almanara.edms.document.template.dto.TemplateValidationResult;
import com.almanara.edms.document.template.dto.WordLayoutInfo;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.mapper.TemplateVersionMapper;
import com.almanara.edms.document.template.repository.TemplateRepository;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class TemplateMappingService {

    private final ExcelTemplateAnalyzer excelAnalyzer;
    private final PdfTemplateAnalyzer pdfAnalyzer;
    private final WordTemplateAnalyzer wordAnalyzer;
    private final DataFetcherService dataFetcherService;
    private final FileStorageService fileStorageService;
    private final TemplateRepository templateRepository;
    private final TemplateVersionRepository versionRepository;
    private final TemplateVersionMapper versionMapper;
    private final DocumentTypeRepository documentTypeRepository;
    private final ExcelWorkbookService workbookService;
    private final ExcelTemplateMetadataService metadataService;

    private static final String TEMP_ANALYSIS_FOLDER = "templates/_tmp-analysis";
    private static final String ORIGINALS_FOLDER = "templates/originals";
    private static final int GRID_PADDING_ROWS = 5;
    private static final int GRID_PADDING_COLS = 3;

    // ---------- Public API ----------

    /**
     * Analyzes a file and returns the analysis results.
     * @param file The file to analyze.
     * @param documentTypeId The ID of the document type.
     * @param name The name of the file.
     * @param format The format of the file.
     * @return The analysis results.
     * @throws IOException If an I/O error occurs.
     */
    public AnalyzeResponse analyzeFile(MultipartFile file, UUID documentTypeId, String name, String format)
            throws IOException {
        String type = normalizeType(format, file.getContentType());
        byte[] bytes = file.getBytes();
        String originalFilename = file.getOriginalFilename();
        String fileId = storeTempFile(bytes, type, originalFilename);

        List<SheetInfo> sheets = new ArrayList<>();
        WordLayoutInfo wordLayout = null;
        List<DetectedText> detectedTexts;

        switch (type) {
            case "EXCEL" -> {
                try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                    sheets.addAll(buildSheetInfos(workbook));
                    detectedTexts = excelAnalyzer.extractAllTexts(workbook);
                }
            }
            case "PDF" -> detectedTexts = pdfAnalyzer.extractFieldNames(bytes);
            case "WORD" -> {
                wordLayout = wordAnalyzer.analyzeLayout(bytes);
                detectedTexts = wordAnalyzer.extractAllTexts(bytes);
            }
            default -> detectedTexts = new ArrayList<>();
        }

        List<AvailableTable> availableTables = new ArrayList<>();
        for (String tableName : dataFetcherService.getRegisteredTables()) {
            Class<?> entityClass = dataFetcherService.resolveEntityClass(tableName);
            if (entityClass != null) {
                List<String> fields = dataFetcherService.getBasicFields(entityClass);
                availableTables.add(new AvailableTable(tableName, fields));
            }
        }

        return new AnalyzeResponse(fileId, type, detectedTexts, new ArrayList<>(), availableTables, sheets,
                wordLayout);
    }

    /**
     * Creates a new template from a mapping request.
     * @param request The mapping request.
     * @return The response containing the created template.
     * @throws IOException If an I/O error occurs.
     */
    @Transactional
    public CreateFromMappingResponse createFromMapping(TemplateMappingRequest request) throws IOException {
        if (request == null) {
            throw new IllegalArgumentException("Mapping request cannot be null");
        }
        if (request.type() == null || request.type().isBlank()) {
            throw new IllegalArgumentException("Type is required (EXCEL, PDF, or WORD)");
        }
        if (request.documentTypeId() == null) {
            throw new IllegalArgumentException("Document type ID is required");
        }
        if (request.format() == null || request.format().isBlank()) {
            throw new IllegalArgumentException("Output format is required (PDF, EXCEL, or WORD)");
        }

        String type = request.type();
        if (!type.equals("EXCEL") && !type.equals("PDF") && !type.equals("WORD")) {
            throw new IllegalArgumentException("Unsupported type: " + type);
        }

        byte[] fileBytes = fetchTempFile(request.fileId());
        String originalExtension = getExtensionFromFileId(request.fileId());

        // ---- 1. Archive the original file ----
        String originalFolder = ORIGINALS_FOLDER + "/" + request.documentTypeId();
        String originalFileName = UUID.randomUUID() + "_original" + originalExtension;
        FileUploadResponse originalUpload = fileStorageService.uploadFile(
                fileBytes, originalFileName, getMimeType(originalExtension), originalFolder);

        // ---- 2. Modify the file ----
        byte[] modifiedBytes = switch (type) {
            case "EXCEL" -> modifyExcelWithPlaceholders(fileBytes, request);
            case "PDF" -> modifyPdfWithPlaceholders(fileBytes, request);
            case "WORD" -> modifyWordWithPlaceholders(fileBytes, request);
            default -> throw new IllegalArgumentException("Unsupported type: " + type);
        };

        // ---- 3. Store modified file ----
        String workingFolder = "templates/" + type.toLowerCase() + "/" + request.documentTypeId();
        String workingFileName = request.name() + originalExtension;
        FileUploadResponse workingUpload = fileStorageService.uploadFile(
                modifiedBytes, workingFileName, getMimeType(originalExtension), workingFolder);

        // ---- 4. Validate modified file ----
        TemplateValidationResult validation = validateModifiedFile(type, modifiedBytes);
        if (!validation.valid()) {
            log.warn("Template mapping produced validation warnings: {}", validation.issues());
        }

        // ---- 5. Create Template and Version ----
        var documentType = documentTypeRepository.findById(request.documentTypeId())
                .orElseThrow(() -> new RuntimeException("Document type not found"));

        Template template = templateRepository
                .findByDocumentTypeIdAndFormat(request.documentTypeId(), request.format())
                .orElseGet(() -> {
                    Template newTemplate = new Template();
                    newTemplate.setDocumentType(documentType);
                    newTemplate.setName(request.name());
                    newTemplate.setFormat(request.format());
                    newTemplate.setActive(true);
                    return templateRepository.save(newTemplate);
                });

        int nextVersion = versionRepository.findMaxVersionNumber(template.getId()).orElse(0) + 1;

        TemplateVersion version = new TemplateVersion();
        version.setTemplate(template);
        version.setVersionNumber(nextVersion);
        version.setStatus(TemplateVersion.Status.DRAFT);
        version.setSourceType(switch (type) {
            case "EXCEL" -> TemplateVersion.SourceType.UPLOADED_EXCEL;
            case "WORD" -> TemplateVersion.SourceType.UPLOADED_WORD;
            default -> TemplateVersion.SourceType.UPLOADED_PDF;
        });
        version.setStorageKey(workingUpload.storageKey());
        version.setOriginalStorageKey(originalUpload.storageKey());
        version.setDefinition(null);
        version.setActive(true);

        TemplateVersion savedVersion = versionRepository.save(version);

        // ---- 6. Clean up temp file ----
        deleteTempFile(request.fileId());

        return new CreateFromMappingResponse(versionMapper.toResponse(savedVersion), validation);
    }

    // ---------- Helper: Extension and MIME ---------- //

    /**
     * Gets the file extension from a file ID.
     * @param fileId The ID of the file.
     * @return The file extension.
     */
    private String getExtensionFromFileId(String fileId) {
        if (fileId == null || fileId.isBlank()) {
            return ".xlsx";
        }
        int lastSlash = fileId.lastIndexOf('/');
        String fileName = lastSlash >= 0 ? fileId.substring(lastSlash + 1) : fileId;
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return ".xlsx";
        }
        return fileName.substring(dot);
    }

    /**
     * Gets the MIME type for a given file extension.
     * @param extension The file extension.
     * @return The MIME type.
     */
    private String getMimeType(String extension) {
        if (extension == null || extension.isBlank()) {
            return "application/octet-stream";
        }
        return switch (extension.toLowerCase()) {
            case ".xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case ".xlsm" -> "application/vnd.ms-excel.sheet.macroEnabled.12";
            case ".xls" -> "application/vnd.ms-excel";
            case ".xltx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.template";
            case ".xltm" -> "application/vnd.ms-excel.template.macroEnabled.12";
            case ".pdf" -> "application/pdf";
            case ".docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            default -> "application/octet-stream";
        };
    }

    // ---------- Validation Helper ---------- //

    /**
     * Validates a modified file.
     * @param type The type of the file.
     * @param modifiedBytes The bytes of the modified file.
     * @return The validation result.
     * @throws IOException If an I/O error occurs.
     */
    private TemplateValidationResult validateModifiedFile(String type, byte[] modifiedBytes) throws IOException {
        switch (type) {
            case "EXCEL" -> {
                try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(modifiedBytes))) {
                    return excelAnalyzer.analyze(workbook).validation();
                }
            }
            case "WORD" -> {
                return wordAnalyzer.validate(modifiedBytes);
            }
            case "PDF" -> {
                return pdfAnalyzer.analyze(new ByteArrayInputStream(modifiedBytes));
            }
            default -> throw new IllegalArgumentException("Unsupported type: " + type);
        }
    }

    // ---------- Type Detection ----------

    /**
     * Normalizes the type of a file based on its format and content type.
     * @param format The format of the file.
     * @param contentType The content type of the file.
     * @return The normalized type.
     */
    private String normalizeType(String format, String contentType) {
        if (format != null) {
            String f = format.trim().toUpperCase();
            if (f.equals("EXCEL") || f.equals("XLSX") || f.equals("XLSM") || f.equals("XLS"))
                return "EXCEL";
            if (f.equals("PDF"))
                return "PDF";
            if (f.equals("WORD") || f.equals("DOCX"))
                return "WORD";
        }
        if (contentType != null) {
            if (contentType.contains("pdf"))
                return "PDF";
            if (contentType.contains("wordprocessingml"))
                return "WORD";
            if (contentType.contains("spreadsheetml") || contentType.contains("excel"))
                return "EXCEL";
        }
        throw new IllegalArgumentException(
                "Could not determine file type from format=" + format + " and contentType=" + contentType);
    }

    // ---------- Excel Grid Layout ----------

    /**
     * Builds a list of sheet information for the given workbook.
     * @param workbook The workbook to build sheet information for.
     * @return The list of sheet information.
     */
    private List<SheetInfo> buildSheetInfos(Workbook workbook) {
        List<SheetInfo> infos = new ArrayList<>();
        for (Sheet sheet : workbook) {
            int usedRows = sheet.getLastRowNum() + 1;
            int usedCols = 0;
            for (Row row : sheet) {
                usedCols = Math.max(usedCols, row.getLastCellNum());
            }
            int rowCount = Math.max(usedRows, 1) + GRID_PADDING_ROWS;
            int columnCount = Math.max(usedCols, 1) + GRID_PADDING_COLS;
            infos.add(new SheetInfo(sheet.getSheetName(), rowCount, columnCount));
        }
        return infos;
    }

    /**
     * Stores a temporary file.
     * @param bytes The bytes of the file.
     * @param type The type of the file.
     * @param originalFilename The original filename of the file.
     * @return The storage key of the stored file.
     */
    private String storeTempFile(byte[] bytes, String type, String originalFilename) {
        String extension = ".xlsx";
        if (originalFilename != null && originalFilename.contains(".")) {
            int dot = originalFilename.lastIndexOf('.');
            if (dot >= 0 && dot < originalFilename.length() - 1) {
                extension = originalFilename.substring(dot);
            }
        }
        if (!"EXCEL".equals(type)) {
            extension = switch (type) {
                case "WORD" -> ".docx";
                case "PDF" -> ".pdf";
                default -> ".xlsx";
            };
        }
        String mimeType = getMimeType(extension);
        String fileName = UUID.randomUUID() + extension;
        FileUploadResponse upload = fileStorageService.uploadFile(
                bytes, fileName, mimeType, TEMP_ANALYSIS_FOLDER);
        return upload.storageKey();
    }

    /**
     * Fetches a temporary file by its ID.
     * @param fileId The ID of the file to fetch.
     * @return The bytes of the fetched file.
     */
    private byte[] fetchTempFile(String fileId) {
        FileDownloadResponse download = fileStorageService.downloadFile(fileId);
        if (download == null) {
            throw new IllegalArgumentException("File not found or expired for fileId: " + fileId);
        }
        return download.content();
    }

    /**
     * Deletes a temporary file by its ID.
     * @param fileId The ID of the file to delete.
     */
    private void deleteTempFile(String fileId) {
        try {
            fileStorageService.deleteFile(fileId);
        } catch (Exception e) {
            log.warn("Failed to delete temp analysis file '{}': {}", fileId, e.getMessage());
        }
    }

    // ---------- Excel Modification ----------

    /**
     * Modifies an Excel file with the provided placeholders.
     * @param bytes The bytes of the Excel file.
     * @param request The request containing the mappings and other information.
     * @return The modified Excel file as bytes.
     * @throws IOException If an I/O error occurs.
     */
    private byte[] modifyExcelWithPlaceholders(byte[] bytes, TemplateMappingRequest request) throws IOException {
        Map<String, String> mappingsPreview = request.mappings();
        log.info("🔍 Starting modifyExcelWithPlaceholders - mappings size: {}",
                mappingsPreview != null ? mappingsPreview.size() : 0);

        try (Workbook workbook = workbookService.open(bytes);
                ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(bytes.length, 8192))) {

            Map<String, String> mappings = request.mappings() != null ? request.mappings() : Map.of();
            Map<String, String> locations = request.locationMap() != null ? request.locationMap() : Map.of();
            Map<String, CollectionMapping> collectionMappings = request.collectionMappings() != null
                    ? request.collectionMappings()
                    : Map.of();
            Map<String, RuntimeMapping> runtimeMappings = request.runtimeMappings() != null
                    ? request.runtimeMappings()
                    : Map.of();

            if (mappings.isEmpty() && collectionMappings.isEmpty() && runtimeMappings.isEmpty()) {
                log.warn("⚠️ No mappings provided – no placeholders will be written.");
                return bytes;
            }

            int writtenCount = 0;
            List<String> errors = new ArrayList<>();

            // ---- Scalar mappings ----
            for (Map.Entry<String, String> entry : mappings.entrySet()) {
                String textId = entry.getKey();
                String tableField = entry.getValue();
                String location = locations.get(textId);
                if (location == null || location.isBlank()) {
                    errors.add("Missing location for mapping: " + textId);
                    continue;
                }
                try {
                    // Use special token validation to handle "sum:" prefix
                    validateSpecialToken(tableField);
                    String placeholder = "{{" + tableField + "}}";
                    log.debug("✏️ Writing placeholder '{}' to cell {}", placeholder, location);
                    writeExcelPlaceholder(workbook, location, placeholder);
                    writtenCount++;
                    log.debug("✅ Written scalar placeholder for {} at {}", textId, location);
                } catch (Exception e) {
                    errors.add("Failed to write placeholder for " + textId + " at " + location + ": " + e.getMessage());
                }
            }

            // ---- Collection mappings ----
            for (Map.Entry<String, CollectionMapping> entry : collectionMappings.entrySet()) {
                String textId = entry.getKey();
                CollectionMapping coll = entry.getValue();
                String location = locations.get(textId);
                if (location == null || location.isBlank()) {
                    errors.add("Missing location for collection mapping: " + textId);
                    continue;
                }
                try {
                    String delimiter = coll.delimiter() != null ? coll.delimiter() : ", ";
                    String escapedDelimiter = escapeSpecialChars(delimiter);

                    String token = "{{collection:" + coll.tableName() + "." + coll.fieldName() + "|" + escapedDelimiter
                            + "}}";
                    writeExcelPlaceholder(workbook, location, token);
                    writtenCount++;
                    log.debug("✅ Written collection placeholder for {} at {}", textId, location);
                } catch (Exception e) {
                    errors.add("Failed to write collection placeholder for " + textId + " at " + location + ": "
                            + e.getMessage());
                }
            }

            // ---- Runtime input mappings ----
            // No validateSpecialToken/validateTableField here on purpose — there is no
            // Master Data table to validate a runtime field against. The only
            // requirement is a location; the actual value is supplied later, at
            // generation time, by the user — and may never be supplied at all.
            for (Map.Entry<String, RuntimeMapping> entry : runtimeMappings.entrySet()) {
                String textId = entry.getKey();
                RuntimeMapping runtime = entry.getValue();
                String location = locations.get(textId);
                if (location == null || location.isBlank()) {
                    errors.add("Missing location for runtime mapping: " + textId);
                    continue;
                }
                try {
                    String defaultValue = runtime.defaultValue() != null ? runtime.defaultValue() : "";
                    String escapedDefault = escapeSpecialChars(defaultValue);
                    String token = "{{runtime:" + textId + "|" + escapedDefault + "}}";
                    writeExcelPlaceholder(workbook, location, token);
                    writtenCount++;
                    log.debug("✅ Written runtime placeholder for {} at {}", textId, location);
                } catch (Exception e) {
                    errors.add("Failed to write runtime placeholder for " + textId + " at " + location + ": "
                            + e.getMessage());
                }
            }

            // ---- Repeating blocks ----
            List<BlockMapping> blocks = request.blockMappings() != null ? request.blockMappings() : List.of();
            for (BlockMapping block : blocks) {
                try {
                    validateBlockMapping(block);
                } catch (Exception e) {
                    errors.add("Invalid block mapping: " + e.getMessage());
                    continue;
                }
                Sheet sheet = workbook.getSheet(block.sheetName());
                if (sheet == null) {
                    errors.add("Sheet not found for block: " + block.sheetName());
                    continue;
                }
                Row templateRow = sheet.getRow(block.startRow());
                if (templateRow == null) {
                    templateRow = sheet.createRow(block.startRow());
                }
                for (Map.Entry<String, String> colMapping : block.columnMappings().entrySet()) {
                    int colIndex = Integer.parseInt(colMapping.getKey());
                    String field = colMapping.getValue();
                    try {
                        validateTableField(block.tableName() + "." + field);
                        Cell cell = templateRow.getCell(colIndex, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK);
                        cell.setCellValue("{{" + block.tableName() + "." + field + "}}");
                        writtenCount++;
                    } catch (Exception e) {
                        errors.add("Failed to write block placeholder: " + e.getMessage());
                    }
                }
            }

            // ---- Write metadata ----
            List<ExcelTemplateMetadataService.ExcelTemplateBlock> metaBlocks = new ArrayList<>();
            for (BlockMapping block : blocks) {
                metaBlocks.add(new ExcelTemplateMetadataService.ExcelTemplateBlock(
                        block.sheetName(), block.startRow(), block.endRow(), block.tableName()));
            }
            ExcelTemplateMetadataService.ExcelTemplateMetadata metadata = new ExcelTemplateMetadataService.ExcelTemplateMetadata(
                    1, metaBlocks);
            metadataService.writeMetadata(workbook, metadata);

            // ---- Validate that placeholders were written ----
            if (writtenCount == 0
                    && !(mappings.isEmpty() && collectionMappings.isEmpty() && runtimeMappings.isEmpty())) {
                throw new IllegalStateException(
                        "❌ No placeholders were written! Errors: " + String.join("; ", errors));
            }

            if (!errors.isEmpty()) {
                log.warn("Some placeholders failed: {}", String.join("; ", errors));
            }

            log.info("✅ Excel modification complete. Written {} placeholders.", writtenCount);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    // Extracted from what used to be duplicated inline in the collection loop.
    /**
     * Escapes special characters in a string.
     * @param raw The raw string to escape.
     * @return The escaped string.
     */
    private String escapeSpecialChars(String raw) {
        if (raw == null) {
            return "";
        }
        return raw
                .replace("\\", "\\\\")
                .replace("|", "\\|")
                .replace("\n", "\\n")
                .replace("\t", "\\t");
    }

    // ------------------------------------------------------------
    // write to the merged region anchor, not to the clicked cell
    // ------------------------------------------------------------
    /**
     * Writes an Excel placeholder to the specified location.
     * @param workbook The workbook to write to.
     * @param location The location to write the placeholder to.
     * @param placeholder The placeholder to write.
     */
    private void writeExcelPlaceholder(Workbook workbook, String location, String placeholder) {
        int bang = location.indexOf('!');
        if (bang < 0) {
            throw new IllegalArgumentException("Malformed Excel location: " + location + " (expected 'SheetName!A1')");
        }
        String sheetName = location.substring(0, bang);
        String cellRef = location.substring(bang + 1);
        Sheet sheet = workbook.getSheet(sheetName);
        if (sheet == null) {
            throw new IllegalArgumentException("Sheet not found: " + sheetName);
        }
        CellReference ref = new CellReference(cellRef);
        int rowIndex = ref.getRow();
        int colIndex = ref.getCol();

        // ----- RESOLVE MERGED ANCHOR -----
        CellAddress anchor = resolveMergedAnchor(sheet, rowIndex, colIndex);
        rowIndex = anchor.getRow();
        colIndex = anchor.getColumn();

        Row row = sheet.getRow(rowIndex);
        if (row == null) {
            row = sheet.createRow(rowIndex);
        }
        Cell cell = row.getCell(colIndex);
        if (cell == null) {
            cell = row.createCell(colIndex);
        } else if (cell.getCellType() == CellType.FORMULA) {
            // The destination cell already held a formula (very likely a hand-authored
            // "=SUM(...)" in a Sub Total style cell from the original uploaded template).
            // Clear it explicitly before writing a string — otherwise the cell can end up
            // in a state where the value is written but the cell's type/cached result
            // metadata doesn't cleanly flip to STRING, which breaks token replacement
            // later.
            cell.removeFormula();
        }
        cell.setCellValue(placeholder);
    }

    // ---------- PDF Modification ----------

    /**
     * Modifies a PDF file with the provided placeholders.
     * @param bytes The bytes of the PDF file.
     * @param request The request containing the mappings and other information.
     * @return The modified PDF file as bytes.
     * @throws IOException If an I/O error occurs.
     */
    private byte[] modifyPdfWithPlaceholders(byte[] bytes, TemplateMappingRequest request) {
        try (PDDocument doc = Loader.loadPDF(bytes);
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            PDAcroForm form = doc.getDocumentCatalog().getAcroForm();
            if (form == null) {
                throw new IllegalStateException("No form fields found in the PDF");
            }

            Map<String, String> mappings = request.mappings() != null ? request.mappings() : Map.of();
            Map<String, String> locations = request.locationMap() != null ? request.locationMap() : Map.of();

            if (mappings.isEmpty()) {
                log.warn("⚠️ No mappings provided – returning original PDF unchanged.");
                return bytes;
            }

            int writtenCount = 0;
            for (Map.Entry<String, String> entry : mappings.entrySet()) {
                String textId = entry.getKey();
                String tableField = entry.getValue();
                String location = locations.get(textId);
                if (location == null || location.isBlank()) {
                    log.warn("Missing location for mapping: {}", textId);
                    continue;
                }
                PDField field = form.getField(location);
                if (field == null) {
                    log.warn("Field not found: {}", location);
                    continue;
                }
                field.setPartialName(tableField);
                writtenCount++;
                log.debug("✅ Renamed field '{}' to '{}'", location, tableField);
            }

            log.info("✅ PDF modification complete. Renamed {} fields.", writtenCount);
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            log.error("❌ Failed to modify PDF with placeholders: {}", e.getMessage());
            throw new RuntimeException("Failed to modify PDF with placeholders", e);
        }
    }

    // ---------- Word Modification ----------

    /**
     * Modifies a Word document with the provided placeholders.
     * @param bytes The bytes of the Word document.
     * @param request The request containing the mappings and other information.
     * @return The modified Word document as bytes.
     * @throws IOException If an I/O error occurs.
     */
    private byte[] modifyWordWithPlaceholders(byte[] bytes, TemplateMappingRequest request) throws IOException {
        try (ByteArrayInputStream bais = new ByteArrayInputStream(bytes);
                XWPFDocument doc = new XWPFDocument(bais);
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            Map<String, String> mappings = request.mappings() != null ? request.mappings() : Map.of();
            Map<String, String> locations = request.locationMap() != null ? request.locationMap() : Map.of();
            List<BlockMapping> blocks = request.blockMappings() != null ? request.blockMappings() : List.of();

            int writtenCount = 0;
            List<String> errors = new ArrayList<>();

            // Scalar mappings
            for (Map.Entry<String, String> entry : mappings.entrySet()) {
                String textId = entry.getKey();
                String tableField = entry.getValue();
                String location = locations.get(textId);
                if (location == null || location.isBlank()) {
                    errors.add("Missing location for mapping: " + textId);
                    continue;
                }
                try {
                    XWPFParagraph paragraph = wordAnalyzer.resolveParagraph(doc, location);
                    if (paragraph == null) {
                        errors.add("Could not resolve paragraph for location: " + location);
                        continue;
                    }
                    String originalText = paragraph.getText();
                    if (originalText == null || originalText.isEmpty()) {
                        writeParagraphPlaceholder(paragraph, "{{" + tableField + "}}");
                    } else {
                        WordRunTextUtil.replaceLiteral(paragraph, originalText, "{{" + tableField + "}}");
                    }
                    writtenCount++;
                } catch (Exception e) {
                    errors.add("Failed to write placeholder at " + location + ": " + e.getMessage());
                }
            }

            // Repeating blocks
            for (BlockMapping block : blocks) {
                try {
                    validateBlockMapping(block);
                } catch (Exception e) {
                    errors.add("Invalid block mapping: " + e.getMessage());
                    continue;
                }
                List<XWPFTable> tables = doc.getTables();
                int tblIdx = Integer.parseInt(block.sheetName());
                if (tblIdx < 0 || tblIdx >= tables.size()) {
                    errors.add("Table index out of range: " + tblIdx);
                    continue;
                }
                XWPFTable table = tables.get(tblIdx);
                if (block.startRow() < 0 || block.startRow() >= table.getRows().size()) {
                    errors.add("Row out of range in table: " + block.startRow());
                    continue;
                }
                XWPFTableRow templateRow = table.getRow(block.startRow());
                List<XWPFTableCell> cells = templateRow.getTableCells();
                for (Map.Entry<String, String> colMapping : block.columnMappings().entrySet()) {
                    int cellIdx = Integer.parseInt(colMapping.getKey());
                    String field = colMapping.getValue();
                    if (cellIdx < 0 || cellIdx >= cells.size()) {
                        errors.add("Cell index out of range: " + cellIdx);
                        continue;
                    }
                    try {
                        setCellPlaceholder(cells.get(cellIdx), "{{" + block.tableName() + "." + field + "}}");
                        writtenCount++;
                    } catch (Exception e) {
                        errors.add("Failed to write block placeholder: " + e.getMessage());
                    }
                }
            }

            if (writtenCount == 0 && !mappings.isEmpty()) {
                throw new IllegalStateException(
                        "❌ No placeholders were written to the Word template. Errors: " + String.join("; ", errors));
            }

            if (!errors.isEmpty()) {
                log.warn("Some Word placeholders failed: {}", String.join("; ", errors));
            }

            log.info("✅ Word modification complete. Written {} placeholders.", writtenCount);
            doc.write(out);
            return out.toByteArray();
        }
    }

    /**
     * Writes a placeholder to a Word paragraph.
     * @param paragraph The paragraph to write the placeholder to.
     * @param placeholder The placeholder to write.
     */
    private void writeParagraphPlaceholder(XWPFParagraph paragraph, String placeholder) {
        List<XWPFRun> runs = paragraph.getRuns();
        XWPFRun run = runs.isEmpty() ? paragraph.createRun() : runs.get(0);
        for (int i = runs.size() - 1; i >= 1; i--) {
            paragraph.removeRun(i);
        }
        run.setText(placeholder, 0);
    }

    /**
     * Sets a placeholder in a Word table cell.
     * @param cell The cell to set the placeholder in.
     * @param placeholder The placeholder to set.
     */
    private void setCellPlaceholder(XWPFTableCell cell, String placeholder) {
        List<XWPFParagraph> paras = cell.getParagraphs();
        XWPFParagraph target = paras.isEmpty() ? cell.addParagraph() : paras.get(0);
        for (int i = paras.size() - 1; i >= 1; i--) {
            cell.removeParagraph(i);
        }
        List<XWPFRun> runs = target.getRuns();
        for (int i = runs.size() - 1; i >= 1; i--) {
            target.removeRun(i);
        }
        XWPFRun run = runs.isEmpty() ? target.createRun() : runs.get(0);
        run.setText(placeholder, 0);
    }

    // ---------- Validation Methods ----------

    /**
     * Validates a table.field mapping.
     * @param tableField The table.field string to validate.
     */
    private void validateTableField(String tableField) {
        if (tableField == null || tableField.isBlank()) {
            throw new IllegalArgumentException("Mapped field cannot be empty.");
        }
        int dot = tableField.indexOf('.');
        if (dot <= 0 || dot == tableField.length() - 1) {
            throw new IllegalArgumentException("Invalid mapping '" + tableField + "'. Expected table.field.");
        }
        String tableName = tableField.substring(0, dot);
        String fieldName = tableField.substring(dot + 1);
        if (!dataFetcherService.isTableRegistered(tableName)) {
            throw new IllegalArgumentException("Unknown table: " + tableName);
        }
        dataFetcherService.validateFieldNames(tableName, List.of(fieldName));
    }

    /**
     * Validates a special token.
     * @param tokenValue The token value to validate.
     */
    private void validateSpecialToken(String tokenValue) {
        String stripped = tokenValue;
        if (tokenValue.startsWith("sum:") || tokenValue.startsWith("collection:")) {
            stripped = tokenValue.substring(tokenValue.indexOf(':') + 1);
        }
        // Now validate the table.field part
        validateTableField(stripped);
    }

    /**
     * Validates a block mapping.
     * @param block The block mapping to validate.
     */
    private void validateBlockMapping(BlockMapping block) {
        if (block == null) {
            throw new IllegalArgumentException("Block mapping cannot be null");
        }
        if (block.sheetName() == null || block.sheetName().isBlank()) {
            throw new IllegalArgumentException("Block sheet name cannot be blank");
        }
        if (block.startRow() < 0) {
            throw new IllegalArgumentException("Block start row must be >= 0");
        }
        if (block.endRow() < block.startRow()) {
            throw new IllegalArgumentException("Block end row must be >= start row");
        }
        if (block.tableName() == null || block.tableName().isBlank()) {
            throw new IllegalArgumentException("Block table name cannot be blank");
        }
        if (!dataFetcherService.isTableRegistered(block.tableName())) {
            throw new IllegalArgumentException("Unknown table: " + block.tableName());
        }
        if (block.columnMappings() == null || block.columnMappings().isEmpty()) {
            throw new IllegalArgumentException("Block column mappings cannot be empty");
        }
        for (Map.Entry<String, String> entry : block.columnMappings().entrySet()) {
            String colIndex = entry.getKey();
            String field = entry.getValue();
            if (colIndex == null || colIndex.isBlank()) {
                throw new IllegalArgumentException("Column index cannot be blank");
            }
            if (!colIndex.matches("\\d+")) {
                throw new IllegalArgumentException("Invalid column index (must be integer): " + colIndex);
            }
            if (field == null || field.isBlank()) {
                throw new IllegalArgumentException("Field name cannot be blank");
            }
            dataFetcherService.validateFieldNames(block.tableName(), List.of(field));
        }
    }

    // ---------- Helper to resolve merged anchor ----------
    /**
     * Resolves the anchor cell for a merged region in an Excel sheet.
     * @param sheet The Excel sheet.
     * @param rowIndex The row index of the cell.
     * @param columnIndex The column index of the cell.
     * @return The anchor cell address for the merged region, or the original cell address if not merged.
     */
    private CellAddress resolveMergedAnchor(Sheet sheet, int rowIndex, int columnIndex) {
        for (CellRangeAddress region : sheet.getMergedRegions()) {
            if (region.isInRange(rowIndex, columnIndex)) {
                return new CellAddress(region.getFirstRow(), region.getFirstColumn());
            }
        }
        return new CellAddress(rowIndex, columnIndex);
    }
}