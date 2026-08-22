package com.almanara.edms.freightforwarder;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.freightforwarder.dto.FreightForwarderRequest;
import com.almanara.edms.freightforwarder.dto.FreightForwarderResponse;
import com.almanara.edms.freightforwarder.entity.FreightForwarder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

/**
 * Service for managing FreightForwarder entities.
 * Audit logging is handled centrally by AuditAspect – no manual calls needed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FreightForwarderService extends AbstractCrudService<FreightForwarder, UUID, FreightForwarderResponse, FreightForwarderRequest> {

    private final FreightForwarderRepository repository;
    private final FreightForwarderMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<FreightForwarder, UUID> repository() {
        return repository;
    }

    @Override
    protected FreightForwarderMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "FreightForwarder";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("companyName", "email");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("companyName", "contactPerson", "email", "phone");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("companyName", "email", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return repository.hasActiveShipments(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge freight forwarder – it has active shipments. Archive or delete shipments first.";
    }

    // ==================== UNIQUENESS VALIDATIONS (active‑only) ====================

    /**
     * Validates that the company name is unique among ACTIVE freight forwarders.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateCompanyNameUniqueness(String companyName, UUID excludeId) {
        if (companyName == null || companyName.isBlank()) return;

        repository.findByCompanyName(companyName)
                .filter(forwarder -> forwarder.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Freight forwarder company name already exists: " + companyName);
                    }
                });
    }

    /**
     * Validates that the email is unique among ACTIVE freight forwarders.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateEmailUniqueness(String email, UUID excludeId) {
        if (email == null || email.isBlank()) return;

        repository.findByEmail(email)
                .filter(forwarder -> forwarder.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Email already exists: " + email);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public FreightForwarderResponse create(FreightForwarderRequest request) {
        log.debug("Creating new freight forwarder: {}", request.companyName());

        if (request.companyName() == null || request.companyName().isBlank()) {
            throw new IllegalArgumentException("Company name is required");
        }

        validateCompanyNameUniqueness(request.companyName(), null);
        validateEmailUniqueness(request.email(), null);

        FreightForwarder entity = mapper.toEntity(request);
        FreightForwarder saved = repository.save(entity);
        log.info("Freight forwarder created successfully: {}", saved.getCompanyName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public FreightForwarderResponse update(UUID id, FreightForwarderRequest request) {
        log.debug("Updating freight forwarder: {}", id);

        FreightForwarder existing = getOrThrow(id);

        String newName = request.companyName();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getCompanyName())) {
            validateCompanyNameUniqueness(newName, id);
        }

        String newEmail = request.email();
        if (newEmail != null && !newEmail.isBlank() && !newEmail.equals(existing.getEmail())) {
            validateEmailUniqueness(newEmail, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        FreightForwarder saved = repository.save(existing);
        log.info("Freight forwarder updated successfully: {}", saved.getCompanyName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting freight forwarder: {}", id);
        FreightForwarder forwarder = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Freight forwarder soft-deleted successfully: {}", forwarder.getCompanyName());
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public FreightForwarderResponse findByCompanyName(String companyName) {
        FreightForwarder entity = repository.findByCompanyName(companyName)
                .orElseThrow(() -> new ResourceNotFoundException("Freight forwarder not found with company name: " + companyName));
        return mapper.toResponse(entity);
    }

    @Transactional(readOnly = true)
    public FreightForwarderResponse findByEmail(String email) {
        FreightForwarder entity = repository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("Freight forwarder not found with email: " + email));
        return mapper.toResponse(entity);
    }

    @Transactional(readOnly = true)
    public boolean existsByCompanyName(String companyName) {
        return repository.existsByCompanyName(companyName);
    }

    @Transactional(readOnly = true)
    public boolean existsByEmail(String email) {
        return repository.existsByEmail(email);
    }
}