package com.almanara.edms.notifyparty;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.notifyparty.dto.NotifyPartyRequest;
import com.almanara.edms.notifyparty.dto.NotifyPartyResponse;
import com.almanara.edms.notifyparty.entity.NotifyParty;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

/**
 * Service for managing NotifyParty entities.
 * Audit logging is handled centrally by AuditAspect – no manual calls needed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotifyPartyService extends AbstractCrudService<NotifyParty, UUID, NotifyPartyResponse, NotifyPartyRequest> {

    private final NotifyPartyRepository repository;
    private final NotifyPartyMapper mapper;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<NotifyParty, UUID> repository() {
        return repository;
    }

    @Override
    protected NotifyPartyMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "NotifyParty";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("country", "notifyPartyName");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("notifyPartyName", "country", "contactDetails");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("notifyPartyName", "country", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return repository.hasActiveShipments(id);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge notify party – it has active shipments. Archive or reassign shipments first.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    /**
     * Validates that the notify party name is unique among ACTIVE notify parties.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateNotifyPartyNameUniqueness(String notifyPartyName, UUID excludeId) {
        if (notifyPartyName == null || notifyPartyName.isBlank()) return;

        repository.findByNotifyPartyName(notifyPartyName)
                .filter(party -> party.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Notify party name already exists: " + notifyPartyName);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public NotifyPartyResponse create(NotifyPartyRequest request) {
        log.debug("Creating new notify party: {}", request.notifyPartyName());

        if (request.notifyPartyName() == null || request.notifyPartyName().isBlank()) {
            throw new IllegalArgumentException("Notify party name is required");
        }

        validateNotifyPartyNameUniqueness(request.notifyPartyName(), null);

        NotifyParty entity = mapper.toEntity(request);
        NotifyParty saved = repository.save(entity);
        log.info("Notify party created successfully: {}", saved.getNotifyPartyName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public NotifyPartyResponse update(UUID id, NotifyPartyRequest request) {
        log.debug("Updating notify party: {}", id);

        NotifyParty existing = getOrThrow(id);

        String newName = request.notifyPartyName();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getNotifyPartyName())) {
            validateNotifyPartyNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        NotifyParty saved = repository.save(existing);
        log.info("Notify party updated successfully: {}", saved.getNotifyPartyName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting notify party: {}", id);
        NotifyParty party = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Notify party soft-deleted successfully: {}", party.getNotifyPartyName());
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public NotifyPartyResponse findByNotifyPartyName(String notifyPartyName) {
        NotifyParty entity = repository.findByNotifyPartyName(notifyPartyName)
                .orElseThrow(() -> new ResourceNotFoundException("Notify party not found with name: " + notifyPartyName));
        return mapper.toResponse(entity);
    }

    @Transactional(readOnly = true)
    public boolean existsByNotifyPartyName(String notifyPartyName) {
        return repository.existsByNotifyPartyName(notifyPartyName);
    }
}