package com.almanara.edms.document.template.service;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.engine.dto.AnalyzedTemplate;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.parser.ExcelTemplateAnalyzer;
import com.almanara.edms.document.engine.parser.PdfTemplateAnalyzer;
import com.almanara.edms.document.engine.parser.WordTemplateAnalyzer;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.PdfFileTemplateRenderer;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.SampleDataFactory;
import com.almanara.edms.document.template.dto.ImportTemplateResponse;
import com.almanara.edms.document.template.dto.TemplateValidationResult;
import com.almanara.edms.document.template.dto.TemplateVersionRequest;
import com.almanara.edms.document.template.dto.TemplateVersionResponse;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.exception.TemplateValidationException;
import com.almanara.edms.document.template.mapper.TemplateVersionMapper;
import com.almanara.edms.document.template.repository.TemplateRepository;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.dto.FileUploadResponse;
import com.almanara.edms.file.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class TemplateVersionService {

    private final TemplateVersionRepository versionRepository;
    private final TemplateRepository templateRepository;
    private final TemplateVersionMapper mapper;
    private final DocumentTypeRepository documentTypeRepository;
    private final ObjectMapper objectMapper;
    private final DataFetcherService dataFetcherService;
    private final ExcelTemplateAnalyzer analyzer;
    private final ExcelTemplateRenderer excelTemplateRenderer;
    private final SampleDataFactory sampleDataFactory;
    private final FileStorageService fileStorageService;
    private final PdfTemplateAnalyzer pdfAnalyzer;
    private final PdfFileTemplateRenderer pdfFileTemplateRenderer;
    private final WordTemplateAnalyzer wordAnalyzer;
    private final WordFileTemplateRenderer wordRenderer;

    /**
     * Creates a new draft version of a template.
     * @param templateId The ID of the template.
     * @param request The request containing the details for the new version.
     * @return The response containing the details of the created version.
     */
    @Transactional
    public TemplateVersionResponse createDraft(UUID templateId, TemplateVersionRequest request) {
        log.debug("Creating draft version for template: {}", templateId);

        Template template = templateRepository.findById(templateId)
                .orElseThrow(() -> new ResourceNotFoundException("Template not found"));

        if (request.sourceType() == TemplateVersion.SourceType.DESIGNER) {
            validateDefinitionFields(request.definition());
        }

        int nextVersion = versionRepository.findMaxVersionNumber(templateId).orElse(0) + 1;

        TemplateVersion version = mapper.toEntity(request);
        version.setTemplate(template);
        version.setVersionNumber(nextVersion);
        version.setStatus(TemplateVersion.Status.DRAFT);
        version.setActive(true);

        TemplateVersion saved = versionRepository.save(version);
        log.info("Draft version {} created for template: {}", nextVersion, templateId);
        return mapper.toResponse(saved);
    }

    /**
     * Publishes a template version.
     * @param versionId The ID of the version to publish.
     * @return The response containing the details of the published version.
     */
    @Transactional
    @PreAuthorize("hasAuthority('TEMPLATE_PUBLISH')")
    public TemplateVersionResponse publish(UUID versionId) {
        log.debug("Publishing template version: {}", versionId);

        TemplateVersion version = versionRepository.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Template version not found"));

        if (version.getStatus() != TemplateVersion.Status.DRAFT) {
            throw new IllegalStateException("Only DRAFT versions can be published.");
        }

        version.setStatus(TemplateVersion.Status.PUBLISHED);
        version.setPublishedAt(Instant.now());

        Template template = version.getTemplate();
        template.setPublishedVersion(version);
        templateRepository.save(template);

        TemplateVersion saved = versionRepository.save(version);
        log.info("Template version {} published", versionId);
        return mapper.toResponse(saved);
    }

    /**
     * Gets all versions of a template.
     * @param templateId The ID of the template.
     * @return A list of all versions of the template.
     */
    @Transactional(readOnly = true)
    public List<TemplateVersionResponse> getVersionsForTemplate(UUID templateId) {
        return versionRepository.findByTemplateIdOrderByVersionDesc(templateId)
                .stream().map(mapper::toResponse).collect(Collectors.toList());
    }

    /**
     * Gets the latest published version of a template for a given document type and format.
     * @param documentTypeId The ID of the document type.
     * @param format The format of the template.
     * @return The response containing the details of the latest published version.
     */
    @Transactional(readOnly = true)
    public TemplateVersionResponse getLatestPublishedVersion(UUID documentTypeId, String format) {
        TemplateVersion version = versionRepository
                .findLatestPublishedVersionByDocumentTypeAndFormat(documentTypeId, format)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No published template found for document type and format"));
        return mapper.toResponse(version);
    }

    /**
     * Gets a specific template version by its ID.
     * @param versionId The ID of the version to retrieve.
     * @return The response containing the details of the requested version.
     */
    @Transactional(readOnly = true)
    public TemplateVersionResponse getVersion(UUID versionId) {
        return mapper.toResponse(versionRepository.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Template version not found")));
    }

    /**
     * Deletes a draft template version.
     * @param versionId The ID of the version to delete.
     */
    @Transactional
    public void deleteDraft(UUID versionId) {
        TemplateVersion version = versionRepository.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Template version not found"));

        if (version.getStatus() != TemplateVersion.Status.DRAFT) {
            throw new IllegalStateException("Only DRAFT versions can be deleted.");
        }

        versionRepository.delete(version);
        log.info("Draft version {} deleted", versionId);
    }

    // ---- Upload (Excel) flow ----

    /**
     * Validates an Excel template.
     * @param file The Excel file to validate.
     * @return The result of the validation.
     * @throws IOException If an error occurs while reading the file.
     */
    @Transactional(readOnly = true)
    public TemplateValidationResult validateExcelTemplate(MultipartFile file) throws IOException {
        return validateExcelBytes(file.getBytes());
    }

    /**
     * Imports an Excel template.
     * @param documentTypeId The ID of the document type.
     * @param name The name of the template.
     * @param format The format of the template.
     * @param file The Excel file to import.
     * @return The response containing the details of the imported template.
     * @throws IOException If an error occurs while reading the file.
     */
    @Transactional
    public ImportTemplateResponse importFromExcel(UUID documentTypeId, String name, String format, MultipartFile file)
            throws IOException {
        log.debug("Importing Excel template for document type: {}", documentTypeId);

        var documentType = documentTypeRepository.findById(documentTypeId)
                .orElseThrow(() -> new ResourceNotFoundException("Document type not found"));

        if (templateRepository.existsByDocumentTypeIdAndFormat(documentTypeId, format)) {
            throw new DuplicateResourceException("A template for this document type and format already exists.");
        }

        byte[] bytes = file.getBytes();
        TemplateValidationResult validation = validateExcelBytes(bytes);
        if (!validation.valid()) {
            throw new TemplateValidationException(validation);
        }

        FileUploadResponse upload = fileStorageService.uploadFile(
                bytes, file.getOriginalFilename(), file.getContentType(), "templates/" + documentTypeId);

        Template template = new Template();
        template.setDocumentType(documentType);
        template.setName(name);
        template.setFormat(format);
        template.setActive(true);
        Template savedTemplate = templateRepository.save(template);

        TemplateVersion version = new TemplateVersion();
        version.setTemplate(savedTemplate);
        version.setVersionNumber(1);
        version.setStatus(TemplateVersion.Status.DRAFT);
        version.setSourceType(TemplateVersion.SourceType.UPLOADED_EXCEL);
        version.setStorageKey(upload.storageKey());
        version.setDefinition(null);
        version.setActive(true);

        TemplateVersion savedVersion = versionRepository.save(version);
        log.info("Imported Excel template '{}' for document type '{}' — {} tokens validated",
                name, documentType.getCode(), validation.tokensFound());

        return new ImportTemplateResponse(mapper.toResponse(savedVersion), validation);
    }

    /**
     * Previews a template version.
     * @param versionId The ID of the version to preview.
     * @return The preview of the template version.
     */
    @Transactional(readOnly = true)
    public byte[] previewVersion(UUID versionId) {
        TemplateVersion version = versionRepository.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Template version not found"));

        if (version.getSourceType() != TemplateVersion.SourceType.UPLOADED_EXCEL || version.getStorageKey() == null) {
            throw new IllegalStateException("Preview currently only supports UPLOADED_XLSX versions.");
        }

        FileDownloadResponse file = fileStorageService.downloadFile(version.getStorageKey());
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(file.content()))) {
            AnalyzedTemplate analyzed = analyzer.analyze(workbook);
            var sample = sampleDataFactory.buildSampleContext(analyzed, version.getTemplate().getDocumentType());
            byte[] preview = excelTemplateRenderer.renderBytes(file.content(), sample);
            validateExcelStructure(preview); // <-- NEW: validate before returning
            return preview;
        } catch (IOException e) {
            throw new RuntimeException("Failed to build preview", e);
        }
    }

    /**
     * Validates the structure of an Excel file.
     * @param bytes The bytes of the Excel file.
     * @return The result of the validation.
     * @throws IOException If an error occurs while reading the file.
     */
    private TemplateValidationResult validateExcelBytes(byte[] bytes) throws IOException {
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            return analyzer.analyze(workbook).validation();
        }
    }

    // ---- Structural validation for generated Excel bytes ----
    /**
     * Validates the structure of an Excel file.
     * @param bytes The bytes of the Excel file.
     */
    private void validateExcelStructure(byte[] bytes) {
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            wb.getNumberOfSheets();
        } catch (IOException e) {
            throw new IllegalStateException("Generated Excel file is invalid/corrupt.", e);
        }
    }
    // -----------------------------------------------------------------

    // ---- Upload (PDF) flow ----
    /**
     * Validates a PDF template.
     * @param file The PDF file to validate.
     * @return The result of the validation.
     * @throws IOException If an error occurs while reading the file.
     */
    @Transactional(readOnly = true)
    public TemplateValidationResult validatePdfTemplate(MultipartFile file) throws IOException {
        try (InputStream is = file.getInputStream()) {
            return pdfAnalyzer.analyze(is);
        }
    }

    /**
     * Imports a PDF template.
     * @param documentTypeId The ID of the document type.
     * @param name The name of the template.
     * @param format The format of the template.
     * @param file The PDF file to import.
     * @return The response containing the details of the imported template.
     * @throws IOException If an error occurs while reading the file.
     */
    @Transactional
    public ImportTemplateResponse importFromPdf(UUID documentTypeId, String name, String format, MultipartFile file)
            throws IOException {
        log.debug("Importing PDF template for document type: {}", documentTypeId);

        var documentType = documentTypeRepository.findById(documentTypeId)
                .orElseThrow(() -> new ResourceNotFoundException("Document type not found"));

        if (templateRepository.existsByDocumentTypeIdAndFormat(documentTypeId, format)) {
            throw new DuplicateResourceException("A template for this document type and format already exists.");
        }

        try (InputStream is = file.getInputStream()) {
            TemplateValidationResult validation = pdfAnalyzer.analyze(is);
            if (!validation.valid()) {
                throw new TemplateValidationException(validation);
            }
        }

        byte[] bytes = file.getBytes();
        FileUploadResponse upload = fileStorageService.uploadFile(
                bytes, file.getOriginalFilename(), file.getContentType(), "templates/pdf/" + documentTypeId);

        Template template = new Template();
        template.setDocumentType(documentType);
        template.setName(name);
        template.setFormat(format);
        template.setActive(true);
        Template savedTemplate = templateRepository.save(template);

        TemplateVersion version = new TemplateVersion();
        version.setTemplate(savedTemplate);
        version.setVersionNumber(1);
        version.setStatus(TemplateVersion.Status.DRAFT);
        version.setSourceType(TemplateVersion.SourceType.UPLOADED_PDF);
        version.setStorageKey(upload.storageKey());
        version.setDefinition(null);
        version.setActive(true);

        TemplateVersion savedVersion = versionRepository.save(version);
        log.info("Imported PDF template '{}' for document type '{}'", name, documentType.getCode());

        TemplateValidationResult validationResult;
        try (InputStream is = new ByteArrayInputStream(bytes)) {
            validationResult = pdfAnalyzer.analyze(is);
        }
        return new ImportTemplateResponse(mapper.toResponse(savedVersion), validationResult);
    }

    /**
     * Previews a PDF template version.
     * @param versionId The ID of the version to preview.
     * @return The preview of the PDF template version.
     * @throws ResourceNotFoundException If the version is not found.
     */
    @Transactional(readOnly = true)
    public byte[] previewPdfVersion(UUID versionId) {
        TemplateVersion version = versionRepository.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Version not found"));
        if (version.getSourceType() != TemplateVersion.SourceType.UPLOADED_PDF) {
            throw new IllegalStateException("Preview only supports UPLOADED_PDF versions.");
        }
        FileDownloadResponse file = fileStorageService.downloadFile(version.getStorageKey());
        var sampleContext = sampleDataFactory.buildSampleContextFromPdf(file.content(),
                version.getTemplate().getDocumentType());
        return pdfFileTemplateRenderer.renderBytes(file.content(), sampleContext);
    }

    // ---- Designer JSON validation ----

    /**
     * Validates the fields in a template definition.
     * @param definitionJson The JSON string representing the template definition.
     */
    private void validateDefinitionFields(String definitionJson) {
        try {
            JsonNode root = objectMapper.readTree(definitionJson);
            JsonNode elements = root.path("elements");
            if (!elements.isArray()) {
                throw new IllegalArgumentException("Definition must contain an 'elements' array.");
            }

            for (JsonNode element : elements) {
                String type = element.path("type").asString("");
                if ("TABLE".equalsIgnoreCase(type)) {
                    String tableName = element.path("tableName").asString("");
                    if (tableName.isBlank()) {
                        throw new IllegalArgumentException("Table element missing 'tableName'.");
                    }

                    JsonNode fieldsNode = element.path("fields");
                    if (!fieldsNode.isArray() || fieldsNode.isEmpty()) {
                        throw new IllegalArgumentException("Table '" + tableName + "' has no fields defined.");
                    }

                    List<String> fields = new ArrayList<>();
                    for (JsonNode field : fieldsNode) {
                        fields.add(field.asString(""));
                    }
                    dataFetcherService.validateFieldNames(tableName, fields);
                }
            }
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Invalid JSON definition: " + e.getMessage(), e);
        }
    }

    // ---- Word (DOCX) flow ----

    /**
     * Validates a Word template.
     * @param file The Word file to validate.
     * @return The result of the validation.
     * @throws IOException If an error occurs while reading the file.
     */
    @Transactional(readOnly = true)
    public TemplateValidationResult validateWordTemplate(MultipartFile file) throws IOException {
        byte[] bytes = file.getBytes();
        return wordAnalyzer.validate(bytes);
    }

    /**
     * Imports a Word template.
     * @param documentTypeId The ID of the document type.
     * @param name The name of the template.
     * @param format The format of the template.
     * @param file The Word file to import.
     * @return The response containing the details of the imported template.
     * @throws IOException If an error occurs while reading the file.
     */
    @Transactional
    public ImportTemplateResponse importFromWord(UUID documentTypeId, String name, String format, MultipartFile file)
            throws IOException {
        log.debug("Importing Word template for document type: {}", documentTypeId);

        var documentType = documentTypeRepository.findById(documentTypeId)
                .orElseThrow(() -> new ResourceNotFoundException("Document type not found"));

        if (templateRepository.existsByDocumentTypeIdAndFormat(documentTypeId, format)) {
            throw new DuplicateResourceException("A template for this document type and format already exists.");
        }

        // Validate
        byte[] bytes = file.getBytes();
        TemplateValidationResult validation = wordAnalyzer.validate(bytes);
        if (!validation.valid()) {
            throw new TemplateValidationException(validation);
        }

        // Upload to R2
        FileUploadResponse upload = fileStorageService.uploadFile(
                bytes,
                file.getOriginalFilename(),
                file.getContentType(),
                "templates/word/" + documentTypeId);

        // Create Template
        Template template = new Template();
        template.setDocumentType(documentType);
        template.setName(name);
        template.setFormat(format);
        template.setActive(true);
        Template savedTemplate = templateRepository.save(template);

        // Create Version
        TemplateVersion version = new TemplateVersion();
        version.setTemplate(savedTemplate);
        version.setVersionNumber(1);
        version.setStatus(TemplateVersion.Status.DRAFT);
        version.setSourceType(TemplateVersion.SourceType.UPLOADED_WORD);
        version.setStorageKey(upload.storageKey());
        version.setDefinition(null);
        version.setActive(true);

        TemplateVersion savedVersion = versionRepository.save(version);
        log.info("Imported Word template '{}' for document type '{}'", name, documentType.getCode());

        // Re-validate to get the result object for response
        TemplateValidationResult validationResult = wordAnalyzer.validate(bytes);
        return new ImportTemplateResponse(mapper.toResponse(savedVersion), validationResult);
    }

    /**
     * Previews a Word template version.
     * @param versionId The ID of the version to preview.
     * @return The preview of the Word template version.
     * @throws ResourceNotFoundException If the version is not found.
     */
    @Transactional(readOnly = true)
    public byte[] previewWordVersion(UUID versionId) {
        TemplateVersion version = versionRepository.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Version not found"));
        if (version.getSourceType() != TemplateVersion.SourceType.UPLOADED_WORD) {
            throw new IllegalStateException("Preview only supports UPLOADED_WORD versions.");
        }
        FileDownloadResponse file = fileStorageService.downloadFile(version.getStorageKey());
        // Build sample data (use existing sampleDataFactory or create a simple one)
        DocumentContext sampleContext = sampleDataFactory.buildSampleContextFromWord(file.content(),
                version.getTemplate().getDocumentType());
        return wordRenderer.renderBytes(file.content(), sampleContext);
    }

}