package com.almanara.edms.incoterm;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.incoterm.dto.IncotermRequest;
import com.almanara.edms.incoterm.dto.IncotermResponse;
import com.almanara.edms.incoterm.entity.Incoterm;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

/**
 * Service for managing Incoterm entities.
 * Audit logging is handled centrally by AuditAspect – no manual calls needed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IncotermService extends AbstractCrudService<Incoterm, UUID, IncotermResponse, IncotermRequest> {

    private final IncotermRepository repository;
    private final IncotermMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Incoterm, UUID> repository() {
        return repository;
    }

    @Override
    protected IncotermMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Incoterm";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("code", "name");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("code", "name");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("code", "name", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return repository.hasActiveShipments(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge incoterm – it has active shipments. Archive or reassign shipments first.";
    }

    // ==================== UNIQUENESS VALIDATIONS (active‑only) ====================

    /**
     * Validates that the incoterm code is unique among ACTIVE incoterms.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateCodeUniqueness(String code, UUID excludeId) {
        if (code == null || code.isBlank()) return;

        repository.findByCode(code)
                .filter(incoterm -> incoterm.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Incoterm code already exists: " + code);
                    }
                });
    }

    /**
     * Validates that the incoterm name is unique among ACTIVE incoterms.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank()) return;

        repository.findByName(name)
                .filter(incoterm -> incoterm.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Incoterm name already exists: " + name);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public IncotermResponse create(IncotermRequest request) {
        log.debug("Creating new incoterm: {}", request.code());

        if (request.code() == null || request.code().isBlank()) {
            throw new BadRequestException("Code is required");
        }
        if (request.name() == null || request.name().isBlank()) {
            throw new BadRequestException("Name is required");
        }

        validateCodeUniqueness(request.code(), null);
        validateNameUniqueness(request.name(), null);

        Incoterm entity = mapper.toEntity(request);
        Incoterm saved = repository.save(entity);
        log.info("Incoterm created successfully: {} ({})", saved.getCode(), saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public IncotermResponse update(UUID id, IncotermRequest request) {
        log.debug("Updating incoterm: {}", id);

        Incoterm existing = getOrThrow(id);

        String newCode = request.code();
        if (newCode != null && !newCode.isBlank() && !newCode.equals(existing.getCode())) {
            validateCodeUniqueness(newCode, id);
        }

        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        Incoterm saved = repository.save(existing);
        log.info("Incoterm updated successfully: {} ({})", saved.getCode(), saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting incoterm: {}", id);
        Incoterm incoterm = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Incoterm soft-deleted successfully: {} ({})", incoterm.getCode(), incoterm.getName());
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public IncotermResponse findByCode(String code) {
        Incoterm entity = repository.findByCode(code)
                .orElseThrow(() -> new ResourceNotFoundException("Incoterm not found with code: " + code));
        return mapper.toResponse(entity);
    }

    @Transactional(readOnly = true)
    public IncotermResponse findByName(String name) {
        Incoterm entity = repository.findByName(name)
                .orElseThrow(() -> new ResourceNotFoundException("Incoterm not found with name: " + name));
        return mapper.toResponse(entity);
    }

    @Transactional(readOnly = true)
    public boolean existsByCode(String code) {
        return repository.existsByCode(code);
    }

    @Transactional(readOnly = true)
    public boolean existsByName(String name) {
        return repository.existsByName(name);
    }
}