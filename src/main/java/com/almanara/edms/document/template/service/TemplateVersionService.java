package com.almanara.edms.document.template.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.engine.dto.AnalyzedTemplate;
import com.almanara.edms.document.engine.dto.DocumentContext;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.parser.ExcelTemplateAnalyzer;
import com.almanara.edms.document.engine.renderer.ExcelTemplateRenderer;
import com.almanara.edms.document.engine.renderer.PoiResourceLimits;
import com.almanara.edms.document.engine.renderer.WordFileTemplateRenderer;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.SampleDataFactory;
import com.almanara.edms.document.template.dto.TemplateVersionRequest;
import com.almanara.edms.document.template.dto.TemplateVersionResponse;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.mapper.TemplateVersionMapper;
import com.almanara.edms.document.template.repository.TemplateRepository;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Service
@RequiredArgsConstructor
public class TemplateVersionService {

    private final TemplateVersionRepository versionRepository;
    private final TemplateRepository templateRepository;
    private final TemplateVersionMapper mapper;
    //private final DocumentTypeRepository documentTypeRepository;
    private final ObjectMapper objectMapper;
    private final DataFetcherService dataFetcherService;
    private final ExcelTemplateAnalyzer analyzer;
    private final ExcelTemplateRenderer excelTemplateRenderer;
    private final SampleDataFactory sampleDataFactory;
    private final FileStorageService fileStorageService;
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

        // A client-supplied storageKey must be a server-generated key of this template's document type.
        if (request.storageKey() != null && !request.storageKey().isBlank()) {
            TemplateStorageKeys.requireFor(request.storageKey(), template.getDocumentType().getId());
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

    /**
     * Previews a template version by rendering it with sample data.
     * Supports Excel and Word sources only.
     * @param versionId The ID of the version to preview.
     * @return The preview bytes (xlsx for Excel source, docx for Word source).
     */
    @Transactional(readOnly = true)
    public byte[] previewVersion(UUID versionId) {
        TemplateVersion version = versionRepository.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Template version not found"));

        return switch (version.getSourceType()) {
            case UPLOADED_EXCEL -> previewExcel(version);
            case UPLOADED_WORD -> previewWord(version);
            default -> throw new IllegalStateException(
                    "Preview only supports UPLOADED_EXCEL and UPLOADED_WORD versions. "
                            + "Source type was: " + version.getSourceType());
        };
    }

    private byte[] previewExcel(TemplateVersion version) {
        if (version.getStorageKey() == null) {
            throw new IllegalStateException("Template has no storage key.");
        }
        TemplateStorageKeys.require(version.getStorageKey());
        FileDownloadResponse file = fileStorageService.downloadFile(version.getStorageKey());
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(file.content()))) {
            AnalyzedTemplate analyzed = analyzer.analyze(workbook);
            var sample = sampleDataFactory.buildSampleContext(analyzed,
                    version.getTemplate().getDocumentType());
            byte[] preview = excelTemplateRenderer.renderBytes(file.content(), sample);
            validateExcelStructure(preview);
            return preview;
        } catch (IOException e) {
            if (PoiResourceLimits.isLimitViolation(e)) {
                throw new TemplateResourceLimitException("Excel template exceeds the allowed size limits.", e);
            }
            throw new RuntimeException("Failed to build Excel preview", e);
        }
    }

    private byte[] previewWord(TemplateVersion version) {
        if (version.getStorageKey() == null) {
            throw new IllegalStateException("Template has no storage key.");
        }
        TemplateStorageKeys.require(version.getStorageKey());
        FileDownloadResponse file = fileStorageService.downloadFile(version.getStorageKey());
        DocumentContext sampleContext = sampleDataFactory.buildSampleContextFromWord(
                file.content(), version.getTemplate().getDocumentType());
        return wordRenderer.renderBytes(file.content(), sampleContext);
    }

    /**
     * Validates the structure of a generated Excel file (used as a final
     * safety net before serving a preview).
     */
    private void validateExcelStructure(byte[] bytes) {
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            wb.getNumberOfSheets();
        } catch (IOException e) {
            throw new IllegalStateException("Generated Excel file is invalid/corrupt.", e);
        }
    }

    /**
     * Validates the fields in a template definition (DESIGNER JSON).
     * Retained because createDraft still accepts the DESIGNER source type.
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
}