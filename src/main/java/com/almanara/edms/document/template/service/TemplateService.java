package com.almanara.edms.document.template.service;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.document.template.dto.*;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.template.mapper.TemplateMapper;
import com.almanara.edms.document.template.mapper.TemplateVersionMapper;
import com.almanara.edms.document.template.repository.TemplateRepository;
import com.almanara.edms.document.template.repository.TemplateVersionRepository;
import com.almanara.edms.document.type.DocumentTypeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class TemplateService extends AbstractCrudService<Template, UUID, TemplateResponse, TemplateRequest> {

    private final TemplateRepository repository;
    private final TemplateMapper mapper;
    private final DocumentTypeRepository documentTypeRepository;
    private final TemplateVersionRepository versionRepository;
    private final TemplateVersionMapper versionMapper;

    @Override
    protected BaseRepository<Template, UUID> repository() {
        return repository;
    }

    @Override
    protected TemplateMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Template";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("name", "documentType.id", "format");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("name");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("name", "format", "createdAt", "updatedAt");
    }

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return repository.hasPublishedVersions(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge template – it has published versions. Archive versions first.";
    }

    @Override
    @Transactional
    public TemplateResponse create(TemplateRequest requested) {
        log.debug("Creating template: {}", requested.name());

        TemplateRequest request = withNormalizedFormat(requested);

        var documentType = documentTypeRepository.findById(request.documentTypeId())
                .orElseThrow(() -> new ResourceNotFoundException("Document type not found"));

        if (repository.existsByDocumentTypeIdAndFormat(request.documentTypeId(), request.format())) {
            throw new DuplicateResourceException("A template for this document type and format already exists.");
        }

        Template entity = mapper.toEntity(request);
        entity.setDocumentType(documentType);
        Template saved = repository.save(entity);
        log.info("Template created: {}", saved.getName());
        return mapper.toResponse(saved);
    }

    @Override
    @Transactional
    public TemplateResponse update(UUID id, TemplateRequest requested) {
        log.debug("Updating template: {}", id);

        TemplateRequest request = withNormalizedFormat(requested);

        Template existing = getOrThrow(id);

        boolean identityChanged = !existing.getDocumentType().getId().equals(request.documentTypeId())
                || !existing.getFormat().equals(request.format());

        // A template's document type and format are fixed once it has any version (its files, mappings and
        // storage keys belong to that identity); only name changes are allowed from then on.
        if (identityChanged && versionRepository.existsByTemplateId(id)) {
            throw new ConflictException(
                    "Cannot change the document type or format of a template that already has versions.");
        }

        if (identityChanged) {
            if (repository.existsByDocumentTypeIdAndFormat(request.documentTypeId(), request.format())) {
                throw new DuplicateResourceException("A template for this document type and format already exists.");
            }
        }

        var documentType = documentTypeRepository.findById(request.documentTypeId())
                .orElseThrow(() -> new ResourceNotFoundException("Document type not found"));

        mapper.updateEntityFromRequest(request, existing);
        existing.setDocumentType(documentType);
        Template saved = repository.save(existing);
        log.info("Template updated: {}", saved.getName());
        return mapper.toResponse(saved);
    }

    @Transactional
    public CreateTemplateWithVersionResponse createWithVersion(CreateTemplateWithVersionRequest request) {
        log.debug("Creating template with version: {}", request.name());

        // BR-030(b): format and source type are checked before anything is looked up, saved or stored.
        String format = TemplateFormatRules.normalizeFormat(request.format());
        TemplateFormatRules.requireSourceType(format, request.sourceType());

        var documentType = documentTypeRepository.findById(request.documentTypeId())
                .orElseThrow(() -> new ResourceNotFoundException("Document type not found"));

        if (repository.existsByDocumentTypeIdAndFormat(request.documentTypeId(), format)) {
            throw new DuplicateResourceException("A template for this document type and format already exists.");
        }

        // Validate a client-supplied storageKey before anything is persisted.
        if (request.sourceType() == TemplateVersion.SourceType.UPLOADED_EXCEL
                && request.storageKey() != null && !request.storageKey().isBlank()) {
            TemplateStorageKeys.requireFor(request.storageKey(), documentType.getId());
        }

        Template template = new Template();
        template.setDocumentType(documentType);
        template.setName(request.name());
        template.setFormat(format);
        template.setActive(true);
        Template savedTemplate = repository.save(template);

        TemplateVersion version = new TemplateVersion();
        version.setTemplate(savedTemplate);
        version.setVersionNumber(1);
        version.setStatus(TemplateVersion.Status.DRAFT);
        version.setSourceType(request.sourceType());
        version.setActive(true);

        switch (request.sourceType()) {
            case UPLOADED_EXCEL -> {
                if (request.storageKey() == null || request.storageKey().isBlank()) {
                    throw new BadRequestException("Storage key is required for sourceType = UPLOADED_EXCEL");
                }
                version.setStorageKey(request.storageKey());
                version.setDefinition(null);
            }
            default -> throw new BadRequestException("Invalid sourceType");
        }

        TemplateVersion savedVersion = versionRepository.save(version);

        log.info("Created template '{}' with draft version 1 for document type: {}",
                request.name(), documentType.getCode());

        return new CreateTemplateWithVersionResponse(
                mapper.toResponse(savedTemplate),
                versionMapper.toResponse(savedVersion));
    }

    /** BR-030(b): the format is accepted in any case and stored upper case; an unknown one is a 400. */
    private static TemplateRequest withNormalizedFormat(TemplateRequest request) {
        return new TemplateRequest(request.documentTypeId(), request.name(),
                TemplateFormatRules.normalizeFormat(request.format()));
    }
}