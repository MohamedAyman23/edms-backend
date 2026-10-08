package com.almanara.edms.shippingterm;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.shippingterm.dto.ShippingTermRequest;
import com.almanara.edms.shippingterm.dto.ShippingTermResponse;
import com.almanara.edms.shippingterm.entity.ShippingTerm;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class ShippingTermService
        extends AbstractCrudService<ShippingTerm, UUID, ShippingTermResponse, ShippingTermRequest> {

    private final ShippingTermRepository repository;
    private final ShippingTermMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<ShippingTerm, UUID> repository() {
        return repository;
    }

    @Override
    protected ShippingTermMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "ShippingTerm";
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
        return repository.hasActiveShipments(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge shipping term – it has active shipments. Archive or reassign shipments first.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    private void validateNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Shipping term name is required");
        }

        repository.findByName(name)
                .filter(term -> term.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Shipping term name already exists: " + name);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "shippingTerms", allEntries = true)
    public ShippingTermResponse create(ShippingTermRequest request) {
        log.debug("Creating shipping term: {}", request.name());

        validateNameUniqueness(request.name(), null);

        ShippingTerm entity = mapper.toEntity(request);
        ShippingTerm saved = repository.save(entity);
        log.info("Shipping term created: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "shippingTerms", allEntries = true)
    public ShippingTermResponse update(UUID id, ShippingTermRequest request) {
        log.debug("Updating shipping term: {}", id);

        ShippingTerm existing = getOrThrow(id);

        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        ShippingTerm saved = repository.save(existing);
        log.info("Shipping term updated: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    @CacheEvict(value = "shippingTerms", allEntries = true)
    public void delete(UUID id) {
        log.debug("Soft-deleting shipping term: {}", id);
        ShippingTerm term = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Shipping term soft-deleted: {}", term.getName());
    }


    // ==================== CUSTOM READ METHODS (Cached) ====================

    @Override
    @Cacheable(value = "shippingTerms", key = "#id", unless = "#result == null")
    public ShippingTermResponse findById(UUID id) {
        return super.findById(id);
    }

    @Override
    @Cacheable(
            value = "shippingTerms",
            key = "T(com.almanara.edms.common.cache.ListCacheKey).of(#filters, #search, #pageable)",
            unless = "#result == null")
    public PageResponse<ShippingTermResponse> findAll(
            List<String> filters, String search, org.springframework.data.domain.Pageable pageable) {
        return super.findAll(filters, search, pageable);
    }

    @Cacheable(value = "shippingTerms", key = "#name", unless = "#result == null")
    public ShippingTermResponse findByName(String name) {
        ShippingTerm entity = repository.findByName(name)
                .orElseThrow(() -> new ResourceNotFoundException("Shipping term not found with name: " + name));
        return mapper.toResponse(entity);
    }
}