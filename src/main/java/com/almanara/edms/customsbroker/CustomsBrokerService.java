package com.almanara.edms.customsbroker;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.customsbroker.dto.CustomsBrokerRequest;
import com.almanara.edms.customsbroker.dto.CustomsBrokerResponse;
import com.almanara.edms.customsbroker.entity.CustomsBroker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

/**
 * Service for managing CustomsBroker entities.
 * Audit logging is handled centrally by AuditAspect – no manual calls needed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomsBrokerService
        extends AbstractCrudService<CustomsBroker, UUID, CustomsBrokerResponse, CustomsBrokerRequest> {

    private final CustomsBrokerRepository repository;
    private final CustomsBrokerMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<CustomsBroker, UUID> repository() {
        return repository;
    }

    @Override
    protected CustomsBrokerMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "CustomsBroker";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("companyName");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("companyName", "contactDetails");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("companyName", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================
    // No direct references from Shipment or other entities at this time.
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return false;
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    /**
     * Validates that the company name is unique among ACTIVE customs brokers.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateCompanyNameUniqueness(String companyName, UUID excludeId) {
        if (companyName == null || companyName.isBlank()) return;

        repository.findByCompanyName(companyName)
                .filter(broker -> broker.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Customs broker company name already exists: " + companyName);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public CustomsBrokerResponse create(CustomsBrokerRequest request) {
        log.debug("Creating new customs broker: {}", request.companyName());

        if (request.companyName() == null || request.companyName().isBlank()) {
            throw new IllegalArgumentException("Company name is required");
        }

        validateCompanyNameUniqueness(request.companyName(), null);

        CustomsBroker customsBroker = mapper.toEntity(request);
        CustomsBroker saved = repository.save(customsBroker);
        log.info("Customs broker created successfully: {}", saved.getCompanyName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public CustomsBrokerResponse update(UUID id, CustomsBrokerRequest request) {
        log.debug("Updating customs broker: {}", id);

        CustomsBroker existing = getOrThrow(id);

        String newName = request.companyName();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getCompanyName())) {
            validateCompanyNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        CustomsBroker saved = repository.save(existing);
        log.info("Customs broker updated successfully: {}", saved.getCompanyName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting customs broker: {}", id);
        CustomsBroker broker = getOrThrow(id); // for logging
        super.delete(id); // calls isReferencedElsewhere() (currently false)
        log.info("Customs broker soft-deleted successfully: {}", broker.getCompanyName());
        // Audit is handled by AuditAspect
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public CustomsBrokerResponse findByCompanyName(String companyName) {
        CustomsBroker customsBroker = repository.findByCompanyName(companyName)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Customs broker not found with company name: " + companyName));
        return mapper.toResponse(customsBroker);
    }

    @Transactional(readOnly = true)
    public boolean existsByCompanyName(String companyName) {
        return repository.existsByCompanyName(companyName);
    }
}