package com.almanara.edms.shippingmark;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.shippingmark.dto.ShippingMarkTemplateRequest;
import com.almanara.edms.shippingmark.dto.ShippingMarkTemplateResponse;
import com.almanara.edms.shippingmark.entity.ShippingMarkTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ShippingMarkTemplateService extends
        AbstractCrudService<ShippingMarkTemplate, UUID, ShippingMarkTemplateResponse, ShippingMarkTemplateRequest> {

    private final ShippingMarkTemplateRepository repository;
    private final ShippingMarkTemplateMapper mapper;
    private final DocumentSelectionRepository documentSelectionRepository;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<ShippingMarkTemplate, UUID> repository() {
        return repository;
    }

    @Override
    protected ShippingMarkTemplateMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "ShippingMarkTemplate";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("name", "customerCode");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("name", "customerCode", "content");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("name", "customerCode", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        List<String> completedStatuses = List.of("ISSUED", "ARCHIVED");
        return documentSelectionRepository.existsInNonCompletedDocument("shipping_marks", id, completedStatuses);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge shipping mark template – it is referenced in a draft, pending, or approved document. " +
                "Complete or delete those documents first.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    private void validateNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Template name is required");
        }

        repository.findByName(name)
                .filter(template -> template.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Shipping mark template name already exists: " + name);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "shippingMarks", allEntries = true)
    public ShippingMarkTemplateResponse create(ShippingMarkTemplateRequest request) {
        log.debug("Creating shipping mark template: {}", request.name());

        validateNameUniqueness(request.name(), null);

        ShippingMarkTemplate entity = mapper.toEntity(request);
        ShippingMarkTemplate saved = repository.save(entity);
        log.info("Shipping mark template created: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "shippingMarks", allEntries = true)
    public ShippingMarkTemplateResponse update(UUID id, ShippingMarkTemplateRequest request) {
        log.debug("Updating shipping mark template: {}", id);

        ShippingMarkTemplate existing = getOrThrow(id);

        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        ShippingMarkTemplate saved = repository.save(existing);
        log.info("Shipping mark template updated: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    @CacheEvict(value = "shippingMarks", allEntries = true)
    public void delete(UUID id) {
        log.debug("Soft-deleting shipping mark template: {}", id);
        ShippingMarkTemplate template = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Shipping mark template soft-deleted: {}", template.getName());
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Cacheable(value = "shippingMarks", key = "#name", unless = "#result == null")
    public ShippingMarkTemplateResponse findByName(String name) {
        ShippingMarkTemplate entity = repository.findByName(name)
                .orElseThrow(() -> new ResourceNotFoundException("Shipping mark template not found with name: " + name));
        return mapper.toResponse(entity);
    }

    @Cacheable(value = "shippingMarks", key = "'customer:' + #customerCode", unless = "#result == null || #result.isEmpty()")
    public List<ShippingMarkTemplateResponse> findByCustomerCode(String customerCode) {
        List<ShippingMarkTemplate> entities = repository.findByCustomerCode(customerCode);
        return entities.stream()
                .map(mapper::toResponse)
                .collect(Collectors.toList());
    }

    @Cacheable(value = "shippingMarks", key = "'standard'", unless = "#result == null || #result.isEmpty()")
    public List<ShippingMarkTemplateResponse> findStandardMarks() {
        List<ShippingMarkTemplate> entities = repository.findByCustomerCodeIsNull();
        return entities.stream()
                .map(mapper::toResponse)
                .collect(Collectors.toList());
    }

    @Override
    @Cacheable(value = "shippingMarks", key = "#id", unless = "#result == null")
    public ShippingMarkTemplateResponse findById(UUID id) {
        return super.findById(id);
    }

    @Override
    @Cacheable(
            value = "shippingMarks",
            key = "T(com.almanara.edms.common.cache.ListCacheKey).of(#filters, #search, #pageable)",
            unless = "#result == null")
    public PageResponse<ShippingMarkTemplateResponse> findAll(
            List<String> filters, String search, org.springframework.data.domain.Pageable pageable) {
        return super.findAll(filters, search, pageable);
    }
}