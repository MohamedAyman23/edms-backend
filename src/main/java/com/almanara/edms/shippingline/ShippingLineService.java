package com.almanara.edms.shippingline;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.shippingline.dto.ShippingLineRequest;
import com.almanara.edms.shippingline.dto.ShippingLineResponse;
import com.almanara.edms.shippingline.entity.ShippingLine;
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
public class ShippingLineService
        extends AbstractCrudService<ShippingLine, UUID, ShippingLineResponse, ShippingLineRequest> {

    private final ShippingLineRepository repository;
    private final ShippingLineMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<ShippingLine, UUID> repository() {
        return repository;
    }

    @Override
    protected ShippingLineMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "ShippingLine";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("companyName");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("companyName", "contact", "website");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("companyName", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return repository.hasActiveShipments(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge shipping line – it has active shipments. Archive or reassign shipments first.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    private void validateCompanyNameUniqueness(String companyName, UUID excludeId) {
        if (companyName == null || companyName.isBlank()) {
            throw new IllegalArgumentException("Company name is required");
        }

        repository.findByCompanyName(companyName)
                .filter(shippingLine -> shippingLine.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Shipping line company name already exists: " + companyName);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "shippingLines", allEntries = true)
    public ShippingLineResponse create(ShippingLineRequest request) {
        log.debug("Creating shipping line: {}", request.companyName());

        validateCompanyNameUniqueness(request.companyName(), null);

        ShippingLine entity = mapper.toEntity(request);
        ShippingLine saved = repository.save(entity);
        log.info("Shipping line created: {}", saved.getCompanyName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "shippingLines", allEntries = true)
    public ShippingLineResponse update(UUID id, ShippingLineRequest request) {
        log.debug("Updating shipping line: {}", id);

        ShippingLine existing = getOrThrow(id);

        String newName = request.companyName();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getCompanyName())) {
            validateCompanyNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        ShippingLine saved = repository.save(existing);
        log.info("Shipping line updated: {}", saved.getCompanyName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    @CacheEvict(value = "shippingLines", allEntries = true)
    public void delete(UUID id) {
        log.debug("Soft-deleting shipping line: {}", id);
        ShippingLine shippingLine = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Shipping line soft-deleted: {}", shippingLine.getCompanyName());
    }

    // ==================== CUSTOM READ METHODS (Cached) ====================

    @Override
    @Cacheable(value = "shippingLines", key = "#id", unless = "#result == null")
    public ShippingLineResponse findById(UUID id) {
        return super.findById(id);
    }

    @Override
    @Cacheable(
            value = "shippingLines",
            key = "T(com.almanara.edms.common.cache.ListCacheKey).of(#filters, #search, #pageable)",
            unless = "#result == null")
    public PageResponse<ShippingLineResponse> findAll(
            List<String> filters, String search, org.springframework.data.domain.Pageable pageable) {
        return super.findAll(filters, search, pageable);
    }

    @Cacheable(value = "shippingLines", key = "#companyName", unless = "#result == null")
    public ShippingLineResponse findByCompanyName(String companyName) {
        ShippingLine entity = repository.findByCompanyName(companyName)
                .orElseThrow(() -> new ResourceNotFoundException("Shipping line not found with name: " + companyName));
        return mapper.toResponse(entity);
    }
}