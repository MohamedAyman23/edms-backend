package com.almanara.edms.certificatetype;

import com.almanara.edms.certificatetype.dto.CertificateTypeRequest;
import com.almanara.edms.certificatetype.dto.CertificateTypeResponse;
import com.almanara.edms.certificatetype.entity.CertificateType;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CertificateTypeService
        extends AbstractCrudService<CertificateType, UUID, CertificateTypeResponse, CertificateTypeRequest> {

    private final CertificateTypeRepository repository;
    private final CertificateTypeMapper mapper;
    private final DocumentSelectionRepository documentSelectionRepository;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<CertificateType, UUID> repository() {
        return repository;
    }

    @Override
    protected CertificateTypeMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "CertificateType";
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
        return Set.of("name", "description", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        List<String> completedStatuses = List.of("ISSUED", "ARCHIVED");
        return documentSelectionRepository.existsInNonCompletedDocument("certificate_types", id, completedStatuses);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge certificate type – it is referenced in a draft, pending, or approved document. " +
                "Complete or delete those documents first.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    /**
     * Validates that the certificate type name is unique among ACTIVE certificate types.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank()) return;

        repository.findByName(name)
                .filter(certificateType -> certificateType.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Certificate type name already exists: " + name);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public CertificateTypeResponse create(CertificateTypeRequest request) {
        log.debug("Creating new certificate type: {}", request.name());

        if (request.name() == null || request.name().isBlank()) {
            throw new IllegalArgumentException("Certificate type name is required");
        }

        validateNameUniqueness(request.name(), null);

        CertificateType certificateType = mapper.toEntity(request);
        CertificateType saved = repository.save(certificateType);
        log.info("Certificate type created successfully: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public CertificateTypeResponse update(UUID id, CertificateTypeRequest request) {
        log.debug("Updating certificate type: {}", id);

        CertificateType existing = getOrThrow(id);

        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        CertificateType saved = repository.save(existing);
        log.info("Certificate type updated successfully: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting certificate type: {}", id);
        CertificateType certType = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Certificate type soft-deleted successfully: {}", certType.getName());
    }

    // purge() is handled by the base class – no override needed.

    // ==================== CUSTOM BUSINESS METHODS ====================

    /**
     * Finds a certificate type by its name (active only).
     */
    @Transactional(readOnly = true)
    public CertificateTypeResponse findByName(String name) {
        CertificateType certificateType = repository.findByName(name)
                .filter(ct -> ct.isActive())
                .orElseThrow(() -> new ResourceNotFoundException("Certificate type not found with name: " + name));
        return mapper.toResponse(certificateType);
    }

    /**
     * Checks if an active certificate type with the given name exists.
     */
    @Transactional(readOnly = true)
    public boolean existsByName(String name) {
        return repository.findByName(name)
                .filter(certificateType -> certificateType.isActive())
                .isPresent();
    }
}