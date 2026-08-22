package com.almanara.edms.company;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.company.dto.CompanyRequest;
import com.almanara.edms.company.dto.CompanyResponse;
import com.almanara.edms.company.entity.Company;
import com.almanara.edms.document.selection.DocumentSelectionRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class CompanyService extends AbstractCrudService<Company, UUID, CompanyResponse, CompanyRequest> {

    private final CompanyRepository repository;
    private final CompanyMapper mapper;
    private final DocumentSelectionRepository documentSelectionRepository;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Company, UUID> repository() {
        return repository;
    }

    @Override
    protected CompanyMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Company";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("companyName", "email");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("companyName", "email", "taxRegistrationNo");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("companyName", "email", "taxRegistrationNo", "commercialRegistrationNo");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        List<String> completedStatuses = List.of("ISSUED", "ARCHIVED");
        return documentSelectionRepository.existsInNonCompletedDocument("companies", id, completedStatuses);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge company – it is referenced in a draft, pending, or approved document. " +
                "Complete or delete those documents first.";
    }

    // ==================== UNIQUENESS VALIDATORS (active‑only) ====================

    /**
     * Validates that the given email is unique among ACTIVE companies.
     * Inactive (soft‑deleted) records are ignored so that a new company can be
     * created after the previous one was soft‑deleted.
     */
    private void validateEmailUniqueness(String email, UUID excludeId) {
        if (email == null || email.isBlank()) return;

        repository.findByEmail(email)
                .filter(company -> company.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Email already exists: " + email);
                    }
                });
    }

    /**
     * Validates that the given Tax Registration Number is unique among ACTIVE companies.
     */
    private void validateTaxRegistrationNoUniqueness(String taxRegistrationNo, UUID excludeId) {
        if (taxRegistrationNo == null || taxRegistrationNo.isBlank()) return;

        repository.findByTaxRegistrationNo(taxRegistrationNo)
                .filter(company -> company.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Tax registration number already exists: " + taxRegistrationNo);
                    }
                });
    }

    /**
     * Validates that the given Commercial Registration Number is unique among ACTIVE companies.
     */
    private void validateCommercialRegistrationNoUniqueness(String commercialRegistrationNo, UUID excludeId) {
        if (commercialRegistrationNo == null || commercialRegistrationNo.isBlank()) return;

        repository.findByCommercialRegistrationNo(commercialRegistrationNo)
                .filter(company -> company.isActive())
                .ifPresent(existing -> {
                    if (excludeId == null || !existing.getId().equals(excludeId)) {
                        throw new DuplicateResourceException("Commercial registration number already exists: " + commercialRegistrationNo);
                    }
                });
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public CompanyResponse create(CompanyRequest request) {
        log.debug("Creating new company: {}", request.companyName());

        if (request.companyName() == null || request.companyName().isBlank()) {
            throw new IllegalArgumentException("Company name is required");
        }

        // Enforce single active company rule
        if (repository.existsAny()) {
            throw new IllegalStateException("Company profile already exists. Use update instead of create.");
        }

        validateEmailUniqueness(request.email(), null);
        validateTaxRegistrationNoUniqueness(request.taxRegistrationNo(), null);
        validateCommercialRegistrationNoUniqueness(request.commercialRegistrationNo(), null);

        Company company = mapper.toEntity(request);
        Company saved = repository.save(company);
        log.info("Company created successfully: {}", saved.getCompanyName());

        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public CompanyResponse update(UUID id, CompanyRequest request) {
        log.debug("Updating company: {}", id);

        Company existing = getOrThrow(id);

        String newEmail = request.email();
        if (newEmail != null && !newEmail.isBlank() && !newEmail.equals(existing.getEmail())) {
            validateEmailUniqueness(newEmail, id);
        }

        String newTaxRegNo = request.taxRegistrationNo();
        if (newTaxRegNo != null && !newTaxRegNo.isBlank() && !newTaxRegNo.equals(existing.getTaxRegistrationNo())) {
            validateTaxRegistrationNoUniqueness(newTaxRegNo, id);
        }

        String newCommRegNo = request.commercialRegistrationNo();
        if (newCommRegNo != null && !newCommRegNo.isBlank() && !newCommRegNo.equals(existing.getCommercialRegistrationNo())) {
            validateCommercialRegistrationNoUniqueness(newCommRegNo, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        Company saved = repository.save(existing);
        log.info("Company updated successfully: {}", saved.getCompanyName());

        return mapper.toResponse(saved);
    }

    // ==================== DELETE (now with reference guard via super.delete()) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting company: {}", id);

        // Fetch the company before deletion so we can log its name.
        Company company = getOrThrow(id);

        log.warn("Soft-deleting company profile: {}. This may affect system functionality if no active company exists.",
                company.getCompanyName());

        // Call super.delete() which invokes isReferencedElsewhere() before setting active = false.
        super.delete(id);

        log.info("Company soft-deleted successfully: {}", company.getCompanyName());
    }

    // ==================== CUSTOM BUSINESS METHODS ====================

    /**
     * Retrieves the currently active company profile.
     */
    @Transactional(readOnly = true)
    public CompanyResponse getActiveCompany() {
        Company company = repository.findByActiveTrue()
                .orElseThrow(() -> new ResourceNotFoundException("No active company profile found"));
        return mapper.toResponse(company);
    }

    /**
     * Finds a company by its email address (includes inactive records – used only for
     * validation and internal logic; for public lookups, prefer getActiveCompany).
     */
    @Transactional(readOnly = true)
    public CompanyResponse findByEmail(String email) {
        Company company = repository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("Company not found with email: " + email));
        return mapper.toResponse(company);
    }
}