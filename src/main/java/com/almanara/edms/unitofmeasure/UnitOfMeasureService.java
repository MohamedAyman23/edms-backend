package com.almanara.edms.unitofmeasure;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.unitofmeasure.dto.UnitOfMeasureRequest;
import com.almanara.edms.unitofmeasure.dto.UnitOfMeasureResponse;
import com.almanara.edms.unitofmeasure.entity.UnitOfMeasure;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.Pageable;

import java.util.Set;
import java.util.UUID;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class UnitOfMeasureService
        extends AbstractCrudService<UnitOfMeasure, UUID, UnitOfMeasureResponse, UnitOfMeasureRequest> {

    private final UnitOfMeasureRepository repository;
    private final UnitOfMeasureMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<UnitOfMeasure, UUID> repository() {
        return repository;
    }

    @Override
    protected UnitOfMeasureMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "UnitOfMeasure";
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
        // Repository check uses the code (foreign key in Product.unitOfMeasure)
        return repository.findById(id)
                .map(entity -> repository.hasActiveProducts(entity.getCode()))
                .orElse(false);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge unit of measure – it is used by active products. " +
                "Reassign or archive those products first.";
    }

    // ==================== UNIQUENESS VALIDATIONS (active‑only) ====================

    private void validateCodeUniqueness(String code, UUID excludeId) {
        if (code == null || code.isBlank()) {
            throw new BadRequestException("Unit code is required");
        }

        repository.findByCode(code)
                .filter(unit -> unit.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Unit code already exists: " + code);
                    }
                });
    }

    private void validateNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank()) {
            throw new BadRequestException("Unit name is required");
        }

        repository.findByName(name)
                .filter(unit -> unit.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Unit name already exists: " + name);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "units", allEntries = true)
    public UnitOfMeasureResponse create(UnitOfMeasureRequest request) {
        log.debug("Creating unit of measure: {}", request.code());

        validateCodeUniqueness(request.code(), null);
        validateNameUniqueness(request.name(), null);

        UnitOfMeasure entity = mapper.toEntity(request);
        UnitOfMeasure saved = repository.save(entity);
        log.info("Unit of measure created: {} ({})", saved.getCode(), saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "units", allEntries = true)
    public UnitOfMeasureResponse update(UUID id, UnitOfMeasureRequest request) {
        log.debug("Updating unit of measure: {}", id);

        UnitOfMeasure existing = getOrThrow(id);

        String newCode = request.code();
        if (newCode != null && !newCode.isBlank() && !newCode.equals(existing.getCode())) {
            validateCodeUniqueness(newCode, id);
        }

        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        UnitOfMeasure saved = repository.save(existing);
        log.info("Unit of measure updated: {} ({})", saved.getCode(), saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    @CacheEvict(value = "units", allEntries = true)
    public void delete(UUID id) {
        log.debug("Soft-deleting unit of measure: {}", id);
        UnitOfMeasure unit = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Unit of measure soft-deleted: {} ({})", unit.getCode(), unit.getName());
    }


    // ==================== CUSTOM READ METHODS (Cached) ====================

    @Override
    @Cacheable(value = "units", key = "#id", unless = "#result == null")
    public UnitOfMeasureResponse findById(UUID id) {
        return super.findById(id);
    }

    @Override
    @Cacheable(
            value = "unitPages",
            key = "T(com.almanara.edms.common.cache.ListCacheKey).of(#filters, #search, #pageable)",
            unless = "#result == null")
    public PageResponse<UnitOfMeasureResponse> findAll(
            List<String> filters, String search, Pageable pageable) {
        return super.findAll(filters, search, pageable);
    }

    @Cacheable(value = "units", key = "#code", unless = "#result == null")
    public UnitOfMeasureResponse findByCode(String code) {
        UnitOfMeasure entity = repository.findByCode(code)
                .orElseThrow(() -> new ResourceNotFoundException("Unit not found with code: " + code));
        return mapper.toResponse(entity);
    }

    @Cacheable(value = "units", key = "#name", unless = "#result == null")
    public UnitOfMeasureResponse findByName(String name) {
        UnitOfMeasure entity = repository.findByName(name)
                .orElseThrow(() -> new ResourceNotFoundException("Unit not found with name: " + name));
        return mapper.toResponse(entity);
    }
}