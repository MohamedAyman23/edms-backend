package com.almanara.edms.document.template.service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.almanara.edms.document.engine.parser.ExcelTemplateAnalyzer;
import com.almanara.edms.document.engine.parser.WordTemplateAnalyzer;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordRunTextUtil;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.ExcelTemplateMetadataService;
import com.almanara.edms.document.engine.service.ExcelWorkbookService;
import com.almanara.edms.document.engine.service.SignatureAnchorDetector;
import com.almanara.edms.document.engine.service.SignatureStamper;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.service.SignatureService;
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
import com.almanara.edms.file.service.StorageTransactionCleanup;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class TemplateMappingService {

    private final SignatureService signatureService;
    private final SignatureAnchorDetector signatureAnchorDetector;
    private final ExcelTemplateAnalyzer excelAnalyzer;
    private final WordTemplateAnalyzer wordAnalyzer;
    private final DataFetcherService dataFetcherService;
    private final FileStorageService fileStorageService;
    private final TemplateRepository templateRepository;
    private final TemplateVersionRepository versionRepository;
    private final TemplateVersionMapper versionMapper;
    private final DocumentTypeRepository documentTypeRepository;
    private final ExcelWorkbookService workbookService;
    private final ExcelTemplateMetadataService metadataService;

    /** For the short transaction around the storage calls; null (work runs as is) when built without a container. */
    private TransactionTemplate transactionTemplate;

    @Autowired(required = false)
    public void setTransactionManager(PlatformTransactionManager transactionManager) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    private static final String TEMP_ANALYSIS_FOLDER = "templates/_tmp-analysis";
    /** The only extensions a temp analysis file may have; also decides the original/working file extension. */
    private static final Set<String> TEMP_EXTENSIONS = Set.of(".xlsx", ".xlsm", ".xltx", ".xltm", ".docx");
    private static final String UUID_REGEX = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String ORIGINALS_FOLDER = "templates/originals";
    private static final int GRID_PADDING_ROWS = 5;
    private static final int GRID_PADDING_COLS = 3;

    // ---------- Public API ----------

    /**
     * Analyzes a file and returns the analysis results.
     * Supports EXCEL and WORD only.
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
     * Creates a new template from a mapping request. Supports EXCEL and WORD only.
     * <p>
     * Not one big transaction: the files are uploaded with no database connection held, then a short transaction
     * saves the template rows. If anything fails after the first upload, the objects uploaded so far are deleted
     * (best-effort); once the short transaction runs, a rollback deletes them.
     */
    public CreateFromMappingResponse createFromMapping(TemplateMappingRequest request) throws IOException {
        if (request == null) {
            throw new IllegalArgumentException("Mapping request cannot be null");
        }
        if (request.type() == null || request.type().isBlank()) {
            throw new IllegalArgumentException("Type is required (EXCEL or WORD)");
        }
        if (request.documentTypeId() == null) {
            throw new IllegalArgumentException("Document type ID is required");
        }
        if (request.format() == null || request.format().isBlank()) {
            throw new IllegalArgumentException("Output format is required (PDF, EXCEL, or WORD)");
        }

        String type = request.type();
        if (!type.equals("EXCEL") && !type.equals("WORD")) {
            throw new IllegalArgumentException("Unsupported type: " + type);
        }

        // BR-030(b): the output format must suit the uploaded file's type, before any storage call.
        String format = TemplateFormatRules.normalizeFormat(request.format());
        TemplateFormatRules.requireSourceType(format, type.equals("EXCEL")
                ? TemplateVersion.SourceType.UPLOADED_EXCEL : TemplateVersion.SourceType.UPLOADED_WORD);

        // Before ANY storage call: fileId is client input and must be this user's own temp analysis file.
        String tempKey = requireOwnTempKey(request.fileId());
        byte[] fileBytes = fetchTempFile(tempKey);
        String originalExtension = getExtensionFromFileId(tempKey);

        // A pinned signature must be the template author's own: rejected before anything is stored.
        Signature resolvedSignature = null;
        if (request.signatureId() != null) {
            resolvedSignature = signatureService.resolveForStamping(request.signatureId(), currentUsername());
            if (resolvedSignature == null) {
                throw new IllegalArgumentException(
                        "Signature not found, inactive or not owned by you: " + request.signatureId());
            }
        }

        // ---- 1. Archive the original file ----
        String originalFolder = ORIGINALS_FOLDER + "/" + request.documentTypeId();
        String originalFileName = UUID.randomUUID() + "_original" + originalExtension;
        FileUploadResponse originalUpload = fileStorageService.uploadFile(
                fileBytes, originalFileName, getMimeType(originalExtension), originalFolder);
        List<String> uploadedKeys = new ArrayList<>();
        uploadedKeys.add(originalUpload.storageKey());
        boolean[] cleanupRegistered = { false };
        try {

        // ============================================================
        // Detect the anchor.
        // ============================================================
        String signatureLocation = request.signatureLocation();
        if (signatureLocation == null || signatureLocation.isBlank()) {
            switch (type) {
                case "EXCEL" -> {
                    try (Workbook wb = workbookService.open(fileBytes)) {
                        signatureLocation = signatureAnchorDetector.detectExcelAnchor(wb);
                    }
                }
                case "WORD" -> signatureLocation = signatureAnchorDetector.detectWordAnchor(fileBytes);
                default -> {
                    /* unreachable — validated above */ }
            }
        }
        // Only write a {{signature}} token if we actually resolved a signature
        // to stamp with later.
        if (resolvedSignature == null) {
            signatureLocation = null;
        }
        // ============================================================

        // ---- 2. Modify the file ----
        byte[] modifiedBytes = switch (type) {
            case "EXCEL" -> modifyExcelWithPlaceholders(fileBytes, request, signatureLocation);
            case "WORD" -> modifyWordWithPlaceholders(fileBytes, request, signatureLocation);
            default -> throw new IllegalArgumentException("Unsupported type: " + type);
        };

        // ---- 3. Store modified file ----
        String workingFolder = "templates/" + type.toLowerCase() + "/" + request.documentTypeId();
        String workingFileName = request.name() + originalExtension;
        FileUploadResponse workingUpload = fileStorageService.uploadFile(
                modifiedBytes, workingFileName, getMimeType(originalExtension), workingFolder);
        uploadedKeys.add(workingUpload.storageKey());

        // ---- 4. Validate modified file ----
        TemplateValidationResult validation = validateModifiedFile(type, modifiedBytes);
        if (!validation.valid()) {
            log.warn("Template mapping produced validation warnings: {}", validation.issues());
        }

        // ---- 5. Create Template and Version (the short transaction) ----
        Signature pinnedSignature = resolvedSignature;
        return StorageTransactionCleanup.inTransaction(transactionTemplate,
                () -> saveMapping(request, format, type, originalUpload, workingUpload, pinnedSignature, tempKey,
                        validation, cleanupRegistered));
        } catch (IOException | RuntimeException e) {
            // Failed before the rollback cleanup was registered: no transaction will delete the objects.
            if (!cleanupRegistered[0]) {
                for (String key : uploadedKeys) {
                    try {
                        fileStorageService.deleteFile(key);
                    } catch (Exception cleanupFailure) {
                        log.warn("Could not delete an uploaded template file after a failed create ({})",
                                cleanupFailure.getClass().getSimpleName());
                    }
                }
            }
            throw e;
        }
    }

    /** The short write transaction of {@link #createFromMapping}. */
    private CreateFromMappingResponse saveMapping(TemplateMappingRequest request, String format, String type,
            FileUploadResponse originalUpload, FileUploadResponse workingUpload, Signature resolvedSignature,
            String tempKey, TemplateValidationResult validation, boolean[] cleanupRegistered) {
        // First, so any failure below (including the commit) deletes both objects on rollback.
        StorageTransactionCleanup.deleteOnRollback(fileStorageService, originalUpload.storageKey(),
                "template original archive");
        StorageTransactionCleanup.deleteOnRollback(fileStorageService, workingUpload.storageKey(),
                "template working copy");
        cleanupRegistered[0] = true;

        var documentType = documentTypeRepository.findById(request.documentTypeId())
                .orElseThrow(() -> new RuntimeException("Document type not found"));

        Template template = templateRepository
                .findByDocumentTypeIdAndFormat(request.documentTypeId(), format)
                .orElseGet(() -> {
                    Template newTemplate = new Template();
                    newTemplate.setDocumentType(documentType);
                    newTemplate.setName(request.name());
                    newTemplate.setFormat(format);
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
            default -> throw new IllegalArgumentException("Unsupported type: " + type);
        });
        version.setStorageKey(workingUpload.storageKey());
        version.setOriginalStorageKey(originalUpload.storageKey());
        version.setDefinition(null);
        version.setActive(true);
        version.setSignature(resolvedSignature);

        TemplateVersion savedVersion = versionRepository.save(version);

        // ---- 6. Clean up temp file (only the validated key, only after the template was created) ----
        StorageTransactionCleanup.afterCommit(() -> deleteTempFile(tempKey));

        return new CreateFromMappingResponse(versionMapper.toResponse(savedVersion), validation);
    }

    /**
     * Opens a stored version's file so it can be checked: every non-blank cell with its location, which
     * of them hold tokens, and the validation result for those tokens.
     */
    @Transactional(readOnly = true)
    public com.almanara.edms.document.template.dto.TemplateVersionAnalysis describeVersion(UUID versionId)
            throws IOException {
        TemplateVersion version = versionRepository.findById(versionId)
                .orElseThrow(() -> new com.almanara.edms.common.exception.ResourceNotFoundException(
                        "Template version not found: " + versionId));
        if (version.getStorageKey() == null || version.getStorageKey().isBlank()) {
            throw new IllegalStateException("This version has no file attached.");
        }
        byte[] bytes = fileStorageService.downloadFile(version.getStorageKey()).content();
        var cells = new ArrayList<com.almanara.edms.document.template.dto.TemplateVersionAnalysis.TemplateCell>();
        switch (version.getSourceType()) {
            case UPLOADED_EXCEL -> {
                try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                    var formatter = new org.apache.poi.ss.usermodel.DataFormatter();
                    for (Sheet sheet : workbook) {
                        for (Row row : sheet) {
                            for (Cell cell : row) {
                                String text = formatter.formatCellValue(cell);
                                if (text == null || text.isBlank()) {
                                    continue;
                                }
                                cells.add(new com.almanara.edms.document.template.dto.TemplateVersionAnalysis.TemplateCell(
                                        sheet.getSheetName() + "!"
                                                + new CellReference(row.getRowNum(), cell.getColumnIndex()).formatAsString(),
                                        text, text.contains("{{")));
                            }
                        }
                    }
                    return new com.almanara.edms.document.template.dto.TemplateVersionAnalysis("EXCEL",
                            buildSheetInfos(workbook), cells, excelAnalyzer.analyze(workbook).validation());
                }
            }
            case UPLOADED_WORD -> {
                for (DetectedText text : wordAnalyzer.extractAllTexts(bytes)) {
                    cells.add(new com.almanara.edms.document.template.dto.TemplateVersionAnalysis.TemplateCell(
                            text.location(), text.text(), text.text().contains("{{")));
                }
                return new com.almanara.edms.document.template.dto.TemplateVersionAnalysis("WORD", List.of(), cells,
                        wordAnalyzer.validate(bytes));
            }
            default -> throw new IllegalStateException("Only uploaded Excel and Word versions can be opened.");
        }
    }

    /** A version's file (as stored, or rendered with sample data) plus a download name. */
    public record VersionFile(byte[] bytes, String fileName) {}

    @Transactional(readOnly = true)
    public VersionFile versionFile(UUID versionId, boolean preview, java.util.function.Function<UUID, byte[]> renderer) {
        TemplateVersion version = versionRepository.findById(versionId)
                .orElseThrow(() -> new com.almanara.edms.common.exception.ResourceNotFoundException(
                        "Template version not found: " + versionId));
        if (version.getStorageKey() == null || version.getStorageKey().isBlank()) {
            throw new IllegalStateException("This version has no file attached.");
        }
        String extension = version.getSourceType() == TemplateVersion.SourceType.UPLOADED_WORD ? ".docx" : ".xlsx";
        String name = version.getTemplate().getName() + "-v" + version.getVersionNumber()
                + (preview ? "-preview" : "") + extension;
        byte[] bytes = preview ? renderer.apply(versionId)
                : fileStorageService.downloadFile(version.getStorageKey()).content();
        return new VersionFile(bytes, name);
    }

    // ---------- Helper: Extension and MIME ---------- //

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
            case ".docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            default -> "application/octet-stream";
        };
    }

    // ---------- Validation Helper ---------- //

    private TemplateValidationResult validateModifiedFile(String type, byte[] modifiedBytes) throws IOException {
        return switch (type) {
            case "EXCEL" -> {
                try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(modifiedBytes))) {
                    yield excelAnalyzer.analyze(workbook).validation();
                }
            }
            case "WORD" -> wordAnalyzer.validate(modifiedBytes);
            default -> throw new IllegalArgumentException("Unsupported type: " + type);
        };
    }

    // ---------- Type Detection ---------- //

    private String normalizeType(String format, String contentType) {
        if (format != null) {
            String f = format.trim().toUpperCase();
            if (f.equals("EXCEL") || f.equals("XLSX") || f.equals("XLSM") || f.equals("XLS")
                    || f.equals("XLTX") || f.equals("XLTM"))
                return "EXCEL";
            if (f.equals("WORD") || f.equals("DOCX"))
                return "WORD";
        }
        if (contentType != null) {
            if (contentType.contains("wordprocessingml"))
                return "WORD";
            if (contentType.contains("spreadsheetml") || contentType.contains("excel"))
                return "EXCEL";
        }
        throw new IllegalArgumentException(
                "Could not determine file type from format=" + format + " and contentType=" + contentType);
    }

    // ---------- Excel Grid Layout ---------- //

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
     * Stores the uploaded file under {@code templates/_tmp-analysis/<user-segment>/<uuid><ext>}. The key is built
     * here from the authenticated user and a whitelisted extension only; the client's file name never reaches it.
     */
    private String storeTempFile(byte[] bytes, String type, String originalFilename) {
        String extension = ".docx";
        if ("EXCEL".equals(type)) {
            extension = tempExcelExtensionOf(originalFilename);
        }
        String storageKey = TEMP_ANALYSIS_FOLDER + "/" + currentUserSegment() + "/" + UUID.randomUUID() + extension;
        fileStorageService.uploadFileWithKey(bytes, storageKey, getMimeType(extension));
        return storageKey;
    }

    /** Whitelisted Excel extension of a client file name (case-insensitive), defaulting to .xlsx. */
    private static String tempExcelExtensionOf(String originalFilename) {
        if (originalFilename != null) {
            int separator = Math.max(originalFilename.lastIndexOf('/'), originalFilename.lastIndexOf('\\'));
            String name = originalFilename.substring(separator + 1);
            int dot = name.lastIndexOf('.');
            if (dot >= 0) {
                String extension = name.substring(dot).toLowerCase(Locale.ROOT);
                if (TEMP_EXTENSIONS.contains(extension) && !".docx".equals(extension)) {
                    return extension;
                }
            }
        }
        return ".xlsx";
    }

    /**
     * Accepts only {@code templates/_tmp-analysis/<current-user-segment>/<uuid><whitelisted-ext>}. Throws before
     * any storage call for anything else (other prefixes, traversal, another user's file, bad extension).
     */
    private String requireOwnTempKey(String fileId) {
        Pattern allowed = Pattern.compile(Pattern.quote(TEMP_ANALYSIS_FOLDER + "/" + currentUserSegment() + "/")
                + UUID_REGEX + "\\.(xlsx|xlsm|xltx|xltm|docx)");
        if (fileId == null || !allowed.matcher(fileId).matches()) {
            throw new IllegalArgumentException("Invalid fileId: it must come from this user's upload-and-analyze call.");
        }
        return fileId;
    }

    private static String currentUsername() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getName() == null || auth.getName().isBlank()
                || "anonymousUser".equals(auth.getName())) {
            throw new AccessDeniedException("Authentication required");
        }
        return auth.getName();
    }

    /** Stable, key-safe identifier of the authenticated user (a hash, so usernames cannot collide or inject). */
    private static String currentUserSegment() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getName() == null || auth.getName().isBlank()
                || "anonymousUser".equals(auth.getName())) {
            throw new AccessDeniedException("Authentication required");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(auth.getName().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] fetchTempFile(String fileId) {
        FileDownloadResponse download = fileStorageService.downloadFile(fileId);
        if (download == null) {
            throw new IllegalArgumentException("File not found or expired.");
        }
        return download.content();
    }

    private void deleteTempFile(String fileId) {
        try {
            fileStorageService.deleteFile(fileId);
        } catch (Exception e) {
            log.warn("Failed to delete temp analysis file ({})", e.getClass().getSimpleName());
        }
    }

    // ---------- Excel Modification ----------

    private byte[] modifyExcelWithPlaceholders(byte[] bytes, TemplateMappingRequest request,
            String signatureLocation) throws IOException {
        Map<String, String> mappingsPreview = request.mappings();
        log.info("Starting modifyExcelWithPlaceholders - mappings size: {}",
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
            List<BlockMapping> blocks = request.blockMappings() != null ? request.blockMappings() : List.of();
            boolean hasSignatureLocation = signatureLocation != null && !signatureLocation.isBlank();

            if (mappings.isEmpty() && collectionMappings.isEmpty() && runtimeMappings.isEmpty()
                    && blocks.isEmpty() && !hasSignatureLocation) {
                log.warn("No mappings provided – no placeholders will be written.");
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
                    validateSpecialToken(tableField);
                    String placeholder = "{{" + tableField + "}}";
                    writeExcelPlaceholder(workbook, location, placeholder);
                    writtenCount++;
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

                    String token = "{{collection:" + coll.tableName() + "." + coll.fieldName() + "|"
                            + escapedDelimiter + "}}";
                    writeExcelPlaceholder(workbook, location, token);
                    writtenCount++;
                } catch (Exception e) {
                    errors.add("Failed to write collection placeholder for " + textId + " at " + location + ": "
                            + e.getMessage());
                }
            }

            // ---- Runtime input mappings ----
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
                } catch (Exception e) {
                    errors.add("Failed to write runtime placeholder for " + textId + " at " + location + ": "
                            + e.getMessage());
                }
            }

            // ---- Repeating blocks ----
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

            // ---- Signature token ----
            if (hasSignatureLocation) {
                try {
                    writeExcelPlaceholder(workbook, signatureLocation, SignatureStamper.SIGNATURE_TOKEN);
                    writtenCount++;
                    log.info("Wrote {} at {}", SignatureStamper.SIGNATURE_TOKEN, signatureLocation);
                } catch (Exception e) {
                    errors.add("Failed to write signature token at " + signatureLocation
                            + ": " + e.getMessage());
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
                        "No placeholders were written! Errors: " + String.join("; ", errors));
            }

            if (!errors.isEmpty()) {
                log.warn("Some placeholders failed: {}", String.join("; ", errors));
            }

            log.info("Excel modification complete. Written {} placeholders.", writtenCount);
            workbook.write(out);
            return out.toByteArray();
        }
    }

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
            cell.removeFormula();
        }
        cell.setCellValue(placeholder);
    }

    // ---------- Word Modification ----------

    private byte[] modifyWordWithPlaceholders(byte[] bytes, TemplateMappingRequest request,
            String signatureLocation) throws IOException {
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

            // Signature token
            if (signatureLocation != null && !signatureLocation.isBlank()) {
                XWPFParagraph sigPara = wordAnalyzer.resolveParagraph(doc, signatureLocation);
                if (sigPara == null) {
                    errors.add("Invalid Word signature location: " + signatureLocation);
                } else {
                    writeParagraphPlaceholder(sigPara, SignatureStamper.SIGNATURE_TOKEN);
                    writtenCount++;
                    log.info("Wrote {} at {}", SignatureStamper.SIGNATURE_TOKEN, signatureLocation);
                }
            }

            if (writtenCount == 0 && !mappings.isEmpty()) {
                throw new IllegalStateException(
                        "No placeholders were written to the Word template. Errors: "
                                + String.join("; ", errors));
            }

            if (!errors.isEmpty()) {
                log.warn("Some Word placeholders failed: {}", String.join("; ", errors));
            }

            log.info("Word modification complete. Written {} placeholders.", writtenCount);
            doc.write(out);
            return out.toByteArray();
        }
    }

    private void writeParagraphPlaceholder(XWPFParagraph paragraph, String placeholder) {
        List<XWPFRun> runs = paragraph.getRuns();
        XWPFRun run = runs.isEmpty() ? paragraph.createRun() : runs.get(0);
        for (int i = runs.size() - 1; i >= 1; i--) {
            paragraph.removeRun(i);
        }
        run.setText(placeholder, 0);
    }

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

    private void validateTableField(String tableField) {
        if (tableField == null || tableField.isBlank()) {
            throw new IllegalArgumentException("Mapped field cannot be empty.");
        }

        // The `document` namespace is a virtual data source resolved at
        // render time by ExcelTemplateRenderer / WordFileTemplateRenderer —
        // it is NOT a JPA entity and has no entry in
        // DataFetcherService.TABLE_ENTITY_MAP. Validate it against the fixed
        // field set instead of trying to look it up as a table.
        if (tableField.startsWith("document.")) {
            String field = tableField.substring("document.".length());
            if (!java.util.Set.of("number", "typeCode", "typeName", "version").contains(field)) {
                throw new IllegalArgumentException(
                        "Unknown document field: " + field
                                + ". Valid: number, typeCode, typeName, version");
            }
            return;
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

    private void validateSpecialToken(String tokenValue) {
        if (tokenValue.startsWith("formula:")) {
            validateFormulaToken(tokenValue.substring("formula:".length()));
            return;
        }
        String stripped = tokenValue;
        if (tokenValue.startsWith("sum:") || tokenValue.startsWith("collection:")) {
            stripped = tokenValue.substring(tokenValue.indexOf(':') + 1);
        }
        validateTableField(stripped);
    }

    /**
     * {@code formula:<expression>}: each {@code @table.field} must be a valid
     * table field. Whether it resolves to exactly one repeating block (and the
     * formula itself) is checked when the document is rendered, after block
     * expansion — see ExcelTemplateRenderer.
     */
    private void validateFormulaToken(String expression) {
        if (expression.isBlank()) {
            throw new IllegalArgumentException("Formula token cannot be empty.");
        }
        Matcher ref = ExcelTemplateRenderer.FORMULA_FIELD_REF.matcher(expression);
        boolean any = false;
        while (ref.find()) {
            any = true;
            validateTableField(ref.group(1) + "." + ref.group(2));
        }
        if (!any) {
            throw new IllegalArgumentException("Formula token '" + expression
                    + "' must reference at least one @table.field; write plain formulas directly in Excel.");
        }
    }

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

    private CellAddress resolveMergedAnchor(Sheet sheet, int rowIndex, int columnIndex) {
        for (CellRangeAddress region : sheet.getMergedRegions()) {
            if (region.isInRange(rowIndex, columnIndex)) {
                return new CellAddress(region.getFirstRow(), region.getFirstColumn());
            }
        }
        return new CellAddress(rowIndex, columnIndex);
    }
}