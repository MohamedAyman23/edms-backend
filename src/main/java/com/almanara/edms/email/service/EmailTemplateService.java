package com.almanara.edms.email.service;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.email.dto.EmailTemplateRequest;
import com.almanara.edms.email.dto.EmailTemplateResponse;
import com.almanara.edms.email.entity.EmailTemplate;
import com.almanara.edms.email.mapper.EmailTemplateMapper;
import com.almanara.edms.email.repository.EmailTemplateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailTemplateService
        extends AbstractCrudService<EmailTemplate, UUID, EmailTemplateResponse, EmailTemplateRequest> {

    private final EmailTemplateRepository repository;
    private final EmailTemplateMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<EmailTemplate, UUID> repository() {
        return repository;
    }

    @Override
    protected EmailTemplateMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "EmailTemplate";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("name");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("name", "subject", "description");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("name", "subject", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================
    // Email templates are not referenced by other entities (no FK dependencies).
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return false;
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    /**
     * Validates that the template name is unique among ACTIVE templates.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank()) return;

        repository.findByName(name)
                .filter(template -> template.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Email template name already exists: " + name);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public EmailTemplateResponse create(EmailTemplateRequest request) {
        log.debug("Creating email template: {}", request.name());

        if (request.name() == null || request.name().isBlank()) {
            throw new BadRequestException("Template name is required");
        }
        if (request.subject() == null || request.subject().isBlank()) {
            throw new BadRequestException("Subject is required");
        }
        if (request.body() == null || request.body().isBlank()) {
            throw new BadRequestException("Body is required");
        }

        validateNameUniqueness(request.name(), null);

        EmailTemplate entity = mapper.toEntity(request);
        EmailTemplate saved = repository.save(entity);
        log.info("Email template created: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public EmailTemplateResponse update(UUID id, EmailTemplateRequest request) {
        log.debug("Updating email template: {}", id);

        EmailTemplate existing = getOrThrow(id);

        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        EmailTemplate saved = repository.save(existing);
        log.info("Email template updated: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting email template: {}", id);
        EmailTemplate template = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() (currently false)
        log.info("Email template soft-deleted successfully: {}", template.getName());
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public EmailTemplate findByName(String name) {
        return repository.findByName(name)
                .orElseThrow(() -> new RuntimeException("Email template not found: " + name));
    }
}