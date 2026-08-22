package com.almanara.edms.packingtype;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.packingtype.dto.PackingTypeRequest;
import com.almanara.edms.packingtype.dto.PackingTypeResponse;
import com.almanara.edms.packingtype.entity.PackingType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

/**
 * Service for managing PackingType entities.
 * Audit logging is handled centrally by AuditAspect – no manual calls needed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PackingTypeService extends AbstractCrudService<PackingType, UUID, PackingTypeResponse, PackingTypeRequest> {

    private final PackingTypeRepository repository;
    private final PackingTypeMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<PackingType, UUID> repository() {
        return repository;
    }

    @Override
    protected PackingTypeMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "PackingType";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("name");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("name", "description");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("name", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        // The repository check uses the name (foreign key in Product.defaultPacking)
        // so we need to fetch the entity first to get its name.
        return repository.findById(id)
                .map(entity -> repository.hasActiveProducts(entity.getName()))
                .orElse(false);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge packing type – it is used as default packing by active products. " +
                "Reassign or archive those products first.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    /**
     * Validates that the packing type name is unique among ACTIVE packing types.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank()) return;

        repository.findByName(name)
                .filter(packingType -> packingType.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Packing type name already exists: " + name);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public PackingTypeResponse create(PackingTypeRequest request) {
        log.debug("Creating new packing type: {}", request.name());

        if (request.name() == null || request.name().isBlank()) {
            throw new IllegalArgumentException("Packing type name is required");
        }

        validateNameUniqueness(request.name(), null);

        PackingType entity = mapper.toEntity(request);
        PackingType saved = repository.save(entity);
        log.info("Packing type created successfully: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public PackingTypeResponse update(UUID id, PackingTypeRequest request) {
        log.debug("Updating packing type: {}", id);

        PackingType existing = getOrThrow(id);

        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        PackingType saved = repository.save(existing);
        log.info("Packing type updated successfully: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting packing type: {}", id);
        PackingType packingType = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Packing type soft-deleted successfully: {}", packingType.getName());
    }

    // purge() is handled by the base class – no override needed

    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public PackingTypeResponse findByName(String name) {
        PackingType entity = repository.findByName(name)
                .orElseThrow(() -> new ResourceNotFoundException("Packing type not found with name: " + name));
        return mapper.toResponse(entity);
    }

    @Transactional(readOnly = true)
    public boolean existsByName(String name) {
        return repository.existsByName(name);
    }
}