package com.almanara.edms.inspectioncompany;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.inspectioncompany.dto.InspectionCompanyRequest;
import com.almanara.edms.inspectioncompany.dto.InspectionCompanyResponse;
import com.almanara.edms.inspectioncompany.entity.InspectionCompany;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Service for managing InspectionCompany entities.
 * Audit logging is handled centrally by AuditAspect – no manual calls needed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InspectionCompanyService
        extends AbstractCrudService<InspectionCompany, UUID, InspectionCompanyResponse, InspectionCompanyRequest> {

    private final InspectionCompanyRepository repository;
    private final InspectionCompanyMapper mapper;
    private final DocumentSelectionRepository documentSelectionRepository;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<InspectionCompany, UUID> repository() {
        return repository;
    }

    @Override
    protected InspectionCompanyMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "InspectionCompany";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("name");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("name", "contactDetails");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("name", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        List<String> completedStatuses = List.of("ISSUED", "ARCHIVED");
        return documentSelectionRepository.existsInNonCompletedDocument("inspection_companies", id, completedStatuses);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge inspection company – it is referenced in a draft, pending, or approved document. " +
                "Complete or delete those documents first.";
    }

    // ==================== UNIQUENESS VALIDATION (active‑only) ====================

    /**
     * Validates that the inspection company name is unique among ACTIVE inspection companies.
     * Inactive (soft‑deleted) records are ignored.
     */
    private void validateNameUniqueness(String name, UUID excludeId) {
        if (name == null || name.isBlank()) return;

        repository.findByName(name)
                .filter(company -> company.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Inspection company name already exists: " + name);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public InspectionCompanyResponse create(InspectionCompanyRequest request) {
        log.debug("Creating new inspection company: {}", request.name());

        if (request.name() == null || request.name().isBlank()) {
            throw new IllegalArgumentException("Name is required");
        }

        validateNameUniqueness(request.name(), null);

        InspectionCompany entity = mapper.toEntity(request);
        InspectionCompany saved = repository.save(entity);
        log.info("Inspection company created successfully: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public InspectionCompanyResponse update(UUID id, InspectionCompanyRequest request) {
        log.debug("Updating inspection company: {}", id);

        InspectionCompany existing = getOrThrow(id);

        String newName = request.name();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getName())) {
            validateNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        InspectionCompany saved = repository.save(existing);
        log.info("Inspection company updated successfully: {}", saved.getName());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting inspection company: {}", id);
        InspectionCompany company = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically
        log.info("Inspection company soft-deleted successfully: {}", company.getName());
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public InspectionCompanyResponse findByName(String name) {
        InspectionCompany entity = repository.findByName(name)
                .orElseThrow(() -> new ResourceNotFoundException("Inspection company not found with name: " + name));
        return mapper.toResponse(entity);
    }

    @Transactional(readOnly = true)
    public boolean existsByName(String name) {
        return repository.existsByName(name);
    }
}