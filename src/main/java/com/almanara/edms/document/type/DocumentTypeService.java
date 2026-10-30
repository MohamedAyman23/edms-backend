package com.almanara.edms.document.type;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration.ResetPolicy;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.template.repository.TemplateRepository;
import com.almanara.edms.document.type.dto.DocumentTypeRequest;
import com.almanara.edms.document.type.dto.DocumentTypeResponse;
import com.almanara.edms.document.type.entity.DocumentType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentTypeService extends AbstractCrudService<DocumentType, UUID, DocumentTypeResponse, DocumentTypeRequest> {

    private final DocumentTypeRepository repository;
    private final DocumentTypeMapper mapper;
    private final DocumentCodeGenerator codeGenerator;
    private final NumberingService numberingService;
    private final TemplateRepository templateRepository;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<DocumentType, UUID> repository() { return repository; }

    @Override
    protected DocumentTypeMapper mapper() { return mapper; }

    @Override
    protected String entityName() { return "DocumentType"; }

    @Override
    protected Set<String> filterableFields() { return Set.of("code", "name"); }

    @Override
    protected Set<String> searchableFields() { return Set.of("code", "name", "description"); }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("code", "name", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return repository.hasNumberingConfiguration(id)
                || repository.hasDocumentTemplates(id)
                || repository.hasGeneratedDocuments(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge document type – numbers have been issued from it, or it has templates or generated documents.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    private void validateCodeUniqueness(String code, UUID excludeId) {
        if (code == null || code.isBlank()) return;

        repository.findByCode(code)
                .filter(docType -> docType.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Document type code already exists: " + code);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public DocumentTypeResponse create(DocumentTypeRequest request) {
        String code = request.code();
        if (code == null || code.isBlank()) {
            code = codeGenerator.generateCode("DT");
        }
        validateCodeUniqueness(code, null);

        DocumentType entity = mapper.toEntity(request);
        entity.setCode(code);
        DocumentType saved = repository.save(entity);
        applyNumberingAndTemplate(saved, request);

        // Audit is handled by AuditAspect
        return enrichOne(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public DocumentTypeResponse update(UUID id, DocumentTypeRequest request) {
        DocumentType existing = getOrThrow(id);
        String newCode = request.code();

        if (newCode != null && !newCode.isBlank() && !newCode.equals(existing.getCode())) {
            validateCodeUniqueness(newCode, id);
            existing.setCode(newCode);
        }

        mapper.updateEntityFromRequest(request, existing);
        applyNumberingAndTemplate(existing, request);
        DocumentType saved = repository.save(existing);

        // Audit is handled by AuditAspect
        return enrichOne(saved);
    }

    // ==================== NUMBERING (PASS-THROUGH) + DEFAULT TEMPLATE ====================

    /**
     * Numbering fields are pass-throughs to the type's NumberingConfiguration: a null field leaves it unchanged and
     * nothing here clears or deactivates it (spec 010 D3/Q4). The default template is independent of numbering and
     * is cleared when omitted (D4/Q4).
     */
    private void applyNumberingAndTemplate(DocumentType type, DocumentTypeRequest request) {
        numberingService.applyDocumentTypeNumbering(type, request.numberingPrefix(), request.numberingSuffix(),
                request.numberingPadding(), request.numberingSequenceStart(), parseResetPolicy(request.resetPolicy()),
                parseNumberFormat(request.numberingFormat()));

        if (request.defaultTemplateId() == null) {
            type.setDefaultTemplate(null);
            return;
        }
        Template template = templateRepository.findById(request.defaultTemplateId())
                .filter(Template::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Template not found: " + request.defaultTemplateId()));
        if (!template.getDocumentType().getId().equals(type.getId())) {
            throw new BadRequestException("The default template must be a template of this document type.");
        }
        type.setDefaultTemplate(template);
    }

    private static ResetPolicy parseResetPolicy(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return ResetPolicy.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Invalid reset policy: " + value + ". Must be one of NEVER, YEARLY, MONTHLY.");
        }
    }

    private static NumberingConfiguration.NumberFormat parseNumberFormat(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return NumberingConfiguration.NumberFormat.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Invalid numbering format: " + value + ". Must be one of COMPACT, DASHED.");
        }
    }

    // ==================== RESPONSES: NUMBERING READ FROM NumberingConfiguration ====================

    @Override
    protected List<DocumentTypeResponse> enrich(List<DocumentType> entities) {
        Map<UUID, NumberingConfiguration> configurations = numberingService.findActiveByDocumentTypeIds(
                entities.stream().map(DocumentType::getId).toList());
        return entities.stream()
                .map(type -> withNumbering(mapper.toResponse(type), configurations.get(type.getId())))
                .toList();
    }

    @Override
    protected DocumentTypeResponse enrichOne(DocumentType entity) {
        return enrich(List.of(entity)).get(0);
    }

    /** Without an active configuration: no prefix or suffix, and the values a new configuration starts from. */
    private static DocumentTypeResponse withNumbering(DocumentTypeResponse r, NumberingConfiguration c) {
        return new DocumentTypeResponse(r.id(), r.code(), r.name(), r.description(),
                c == null ? null : c.getPrefix(),
                c == null ? null : c.getSuffix(),
                c == null ? NumberingConfiguration.DEFAULT_PADDING : c.getPadding(),
                c == null ? NumberingConfiguration.DEFAULT_SEQUENCE_START : c.getSequenceStart(),
                (c == null ? NumberingConfiguration.DEFAULT_RESET_POLICY : c.getResetPolicy()).name(),
                (c == null ? NumberingConfiguration.DEFAULT_NUMBER_FORMAT : c.getNumberFormat()).name(),
                r.defaultTemplateId(), r.defaultTemplateName(), r.active(),
                r.createdAt(), r.updatedAt(), r.createdBy(), r.updatedBy());
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting document type: {}", id);
        DocumentType docType = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Document type soft-deleted successfully: {}", docType.getCode());
    }

}