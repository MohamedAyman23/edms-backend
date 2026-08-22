package com.almanara.edms.containertype;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.containertype.dto.ContainerTypeRequest;
import com.almanara.edms.containertype.dto.ContainerTypeResponse;
import com.almanara.edms.containertype.entity.ContainerType;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class ContainerTypeService
        extends AbstractCrudService<ContainerType, UUID, ContainerTypeResponse, ContainerTypeRequest> {

    private final ContainerTypeRepository repository;
    private final ContainerTypeMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<ContainerType, UUID> repository() {
        return repository;
    }

    @Override
    protected ContainerTypeMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "ContainerType";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("code", "description");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("code", "description");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("code", "description", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge())
    // ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return repository.hasActiveContainers(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge container type with active containers. Archive or delete containers first.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    /**
     * Validates that the container type code is unique among ACTIVE container
     * types.
     * Inactive (soft‑deleted) records are ignored so that a new container type can
     * be
     * created after the previous one was soft‑deleted.
     */
    private void validateCodeUniqueness(String code, UUID excludeId) {
        if (code == null || code.isBlank())
            return;

        repository.findByCode(code)
                .filter(containerType -> containerType.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Container type code already exists: " + code);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public ContainerTypeResponse create(ContainerTypeRequest request) {
        log.debug("Creating new container type: {}", request.code());

        if (request.code() == null || request.code().isBlank()) {
            throw new IllegalArgumentException("Container type code is required");
        }

        validateCodeUniqueness(request.code(), null);

        ContainerType containerType = mapper.toEntity(request);
        ContainerType saved = repository.save(containerType);
        log.info("Container type created successfully: {}", saved.getCode());

        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public ContainerTypeResponse update(UUID id, ContainerTypeRequest request) {
        log.debug("Updating container type: {}", id);

        ContainerType existing = getOrThrow(id);

        String newCode = request.code();
        if (newCode != null && !newCode.isBlank() && !newCode.equals(existing.getCode())) {
            validateCodeUniqueness(newCode, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        ContainerType saved = repository.save(existing);
        log.info("Container type updated successfully: {}", saved.getCode());

        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard)
    // ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting container type: {}", id);
        ContainerType containerType = getOrThrow(id); // for logging
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Container type soft-deleted successfully: {}", containerType.getCode());
    }

    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public ContainerTypeResponse findByCode(String code) {
        ContainerType containerType = repository.findByCode(code)
                .orElseThrow(() -> new ResourceNotFoundException("Container type not found with code: " + code));
        return mapper.toResponse(containerType);
    }

    @Transactional(readOnly = true)
    public boolean existsByCode(String code) {
        return repository.existsByCode(code);
    }
}