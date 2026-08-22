package com.almanara.edms.paymentterm;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.paymentterm.dto.PaymentTermRequest;
import com.almanara.edms.paymentterm.dto.PaymentTermResponse;
import com.almanara.edms.paymentterm.entity.PaymentTerm;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentTermService extends AbstractCrudService<PaymentTerm, UUID, PaymentTermResponse, PaymentTermRequest> {

    private final PaymentTermRepository repository;
    private final PaymentTermMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<PaymentTerm, UUID> repository() {
        return repository;
    }

    @Override
    protected PaymentTermMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "PaymentTerm";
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
        // Repository check uses the name (foreign key in Customer.preferredPaymentTerms)
        return repository.findById(id)
                .map(entity -> repository.hasActiveCustomers(entity.getName()))
                .orElse(false);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge payment term – it is used as preferred payment term by active customers. " +
                "Reassign or archive those customers first.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    /**
     * Validates that the payment term name is unique among ACTIVE payment terms.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank()) return;

        repository.findByName(name)
                .filter(term -> term.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Payment term name already exists: " + name);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public PaymentTermResponse create(PaymentTermRequest request) {
        log.debug("Creating new payment term: {}", request.name());

        if (request.name() == null || request.name().isBlank()) {
            throw new IllegalArgumentException("Payment term name is required");
        }

        validateNameUniqueness(request.name(), null);

        PaymentTerm entity = mapper.toEntity(request);
        PaymentTerm saved = repository.save(entity);
        log.info("Payment term created successfully: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public PaymentTermResponse update(UUID id, PaymentTermRequest request) {
        log.debug("Updating payment term: {}", id);

        PaymentTerm existing = getOrThrow(id);

        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        PaymentTerm saved = repository.save(existing);
        log.info("Payment term updated successfully: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting payment term: {}", id);
        PaymentTerm term = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Payment term soft-deleted successfully: {}", term.getName());
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public PaymentTermResponse findByName(String name) {
        PaymentTerm entity = repository.findByName(name)
                .orElseThrow(() -> new ResourceNotFoundException("Payment term not found with name: " + name));
        return mapper.toResponse(entity);
    }

    @Transactional(readOnly = true)
    public boolean existsByName(String name) {
        return repository.existsByName(name);
    }
}