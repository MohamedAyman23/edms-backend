package com.almanara.edms.consignee;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.consignee.dto.ConsigneeRequest;
import com.almanara.edms.consignee.dto.ConsigneeResponse;
import com.almanara.edms.consignee.entity.Consignee;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class ConsigneeService extends AbstractCrudService<Consignee, UUID, ConsigneeResponse, ConsigneeRequest> {

    private final ConsigneeRepository repository;
    private final ConsigneeMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Consignee, UUID> repository() {
        return repository;
    }

    @Override
    protected ConsigneeMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Consignee";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("consigneeName", "country");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("consigneeName", "country", "contactDetails");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("consigneeName", "country", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    /**
     * Prevents deletion/purge of a consignee that is still referenced by any active
     * shipment.
     * (Soft‑deleted shipments are ignored because they are considered archived.)
     */
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return repository.hasActiveShipments(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge consignee – it has active shipments. Archive or delete those shipments first.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    /**
     * Validates that the consignee name is unique among ACTIVE consignees.
     * Inactive (soft‑deleted) records are ignored so that a new consignee can be
     * created after the previous one was soft‑deleted.
     */
    private void validateConsigneeNameUniqueness(String consigneeName, UUID excludeId) {
        if (consigneeName == null || consigneeName.isBlank())
            return;

        repository.findByConsigneeName(consigneeName)
                .filter(consignee -> consignee.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Consignee name already exists: " + consigneeName);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public ConsigneeResponse create(ConsigneeRequest request) {
        log.debug("Creating new consignee: {}", request.consigneeName());

        if (request.consigneeName() == null || request.consigneeName().isBlank()) {
            throw new IllegalArgumentException("Consignee name is required");
        }

        validateConsigneeNameUniqueness(request.consigneeName(), null);

        Consignee consignee = mapper.toEntity(request);
        Consignee saved = repository.save(consignee);
        log.info("Consignee created successfully: {}", saved.getConsigneeName());

        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public ConsigneeResponse update(UUID id, ConsigneeRequest request) {
        log.debug("Updating consignee: {}", id);

        Consignee existing = getOrThrow(id);

        String newName = request.consigneeName();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getConsigneeName())) {
            validateConsigneeNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        Consignee saved = repository.save(existing);
        log.info("Consignee updated successfully: {}", saved.getConsigneeName());

        return mapper.toResponse(saved);
    }

    // ==================== DELETE (now uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting consignee: {}", id);
        Consignee consignee = getOrThrow(id); // only for logging
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Consignee soft-deleted successfully: {}", consignee.getConsigneeName());
    }

    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public ConsigneeResponse findByConsigneeName(String consigneeName) {
        Consignee consignee = repository.findByConsigneeName(consigneeName)
                .orElseThrow(() -> new ResourceNotFoundException("Consignee not found with name: " + consigneeName));
        return mapper.toResponse(consignee);
    }

    @Transactional(readOnly = true)
    public boolean existsByConsigneeName(String consigneeName) {
        return repository.existsByConsigneeName(consigneeName);
    }
}