package com.almanara.edms.supplier;

import java.time.Year;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.supplier.dto.SupplierRequest;
import com.almanara.edms.supplier.dto.SupplierResponse;
import com.almanara.edms.supplier.entity.Supplier;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Service for managing Supplier entities.
 * Audit logging is handled centrally by AuditAspect – no manual audit calls needed.
 *
 * <p>Key design decisions:
 * <ul>
 *   <li><b>Supplier Code:</b> unique across ALL records (active + inactive) – never reused.</li>
 *   <li><b>Email:</b> unique only among ACTIVE records – allows reuse after soft‑delete.</li>
 *   <li><b>Code generation:</b> format SUP-YY-MM-X_XX, sequence per month, never resets.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SupplierService extends AbstractCrudService<Supplier, UUID, SupplierResponse, SupplierRequest> {

    private final SupplierRepository repository;
    private final SupplierMapper mapper;
    private final DocumentSelectionRepository documentSelectionRepository;
    private final SequenceNumberService sequenceNumberService;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Supplier, UUID> repository() {
        return repository;
    }

    @Override
    protected SupplierMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Supplier";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("supplierCode", "email");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("supplierCode", "companyName", "email", "productsSupplied");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("supplierCode", "companyName", "email", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    /**
     * Prevents deletion/purge if the supplier is referenced in a non‑completed document.
     * Completed statuses (ISSUED, ARCHIVED) do not block deletion.
     */
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        List<String> completedStatuses = List.of("ISSUED", "ARCHIVED");
        return documentSelectionRepository.existsInNonCompletedDocument("suppliers", id, completedStatuses);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge supplier – it is referenced in a draft, pending, or approved document. " +
                "Complete or delete those documents first.";
    }

    // ==================== CODE GENERATION ====================

    /**
     * Generates a supplier code in the format: SUP-YY-MM-XX_X
     * where YY = last two digits of year, MM = month, X X X = 3‑digit sequence per month.
     *
     * <p>The sequence is stored in the sequence_numbers table with key "supplier_YYMM".
     * It only increments, never decrements or resets, so numbers are never reused.
     */
    private String generateSupplierCode() {
        int year = Year.now().getValue() % 100;          // last two digits, e.g., 26
        int month = YearMonth.now().getMonthValue();     // 1-12
        String yearMonth = String.format("%02d%02d", year, month); // e.g., "2608"
        long seq = sequenceNumberService.getNextSequenceForKey("supplier_" + yearMonth);
        return String.format("SUP-%02d-%02d-%03d", year, month, seq);
    }

    // ==================== UNIQUENESS VALIDATIONS ====================

    /**
     * Validates that the supplier code is unique across ALL records (active + inactive).
     * This prevents reuse of a code after soft‑delete.
     */
    private void validateSupplierCodeUniqueness(String supplierCode, UUID excludeId) {
        if (supplierCode == null || supplierCode.isBlank()) return;

        if (excludeId == null) {
            // Create: check if any record (active or inactive) has this code
            if (repository.existsBySupplierCode(supplierCode)) {
                throw new DuplicateResourceException("Supplier code already exists: " + supplierCode);
            }
        } else {
            // Update: check if any OTHER record (active or inactive) has this code
            repository.findBySupplierCode(supplierCode)
                    .filter(existing -> !existing.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("Supplier code already exists: " + supplierCode);
                    });
        }
    }

    /**
     * Validates that the email is unique only among ACTIVE suppliers.
     * Inactive (soft‑deleted) records are ignored, allowing email reuse.
     */
    private void validateEmailUniqueness(String email, UUID excludeId) {
        if (email == null || email.isBlank()) return;

        if (excludeId == null) {
            // Create: check if an ACTIVE supplier has this email
            if (repository.existsByEmailAndActiveTrue(email)) {
                throw new DuplicateResourceException("Email already exists: " + email);
            }
        } else {
            // Update: check if an ACTIVE supplier OTHER than this one has this email
            repository.findByEmail(email)
                    .filter(supplier -> supplier.isActive() && !supplier.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("Email already exists: " + email);
                    });
        }
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "suppliers", allEntries = true)
    public SupplierResponse create(SupplierRequest request) {
        log.debug("Creating new supplier: {}", request.companyName());

        if (request.companyName() == null || request.companyName().isBlank()) {
            throw new IllegalArgumentException("Company name is required");
        }


        validateEmailUniqueness(request.email(), null);

        // Auto‑generate code if not provided
        String supplierCode = request.supplierCode();
        if (supplierCode == null || supplierCode.isBlank()) {
            supplierCode = generateSupplierCode();
            log.debug("Auto-generated supplier code: {}", supplierCode);
        }

        // Validate uniqueness
        validateSupplierCodeUniqueness(supplierCode, null);

        Supplier supplier = mapper.toEntity(request);
        supplier.setSupplierCode(supplierCode);

        Supplier saved = repository.save(supplier);
        log.info("Supplier created successfully: {} ({})", saved.getCompanyName(), saved.getSupplierCode());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    @CacheEvict(value = "suppliers", allEntries = true)
    public SupplierResponse update(UUID id, SupplierRequest request) {
        log.debug("Updating supplier: {}", id);

        Supplier existing = getOrThrow(id);

        String newCode = request.supplierCode();
        if (newCode != null && !newCode.isBlank() && !newCode.equals(existing.getSupplierCode())) {
            validateSupplierCodeUniqueness(newCode, id);
            existing.setSupplierCode(newCode);
        }

        String newEmail = request.email();
        if (newEmail != null && !newEmail.isBlank() && !newEmail.equals(existing.getEmail())) {
            validateEmailUniqueness(newEmail, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        Supplier saved = repository.save(existing);
        log.info("Supplier updated successfully: {} ({})", saved.getCompanyName(), saved.getSupplierCode());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (soft‑delete) ====================

    @Override
    @Transactional
    @CacheEvict(value = "suppliers", allEntries = true)
    public void delete(UUID id) {
        log.debug("Soft-deleting supplier: {}", id);
        Supplier supplier = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically, then sets active=false
        log.info("Supplier soft-deleted successfully: {} ({})", supplier.getCompanyName(), supplier.getSupplierCode());
    }

    // ==================== CUSTOM BUSINESS METHODS (Cached) ====================

    @Override
    @Cacheable(value = "suppliers", key = "#id", unless = "#result == null")
    public SupplierResponse findById(UUID id) {
        return super.findById(id);
    }

    @Override
    @Cacheable(
            value = "suppliers",
            key = "T(com.almanara.edms.common.cache.ListCacheKey).of(#filters, #search, #pageable)",
            unless = "#result == null")
    public PageResponse<SupplierResponse> findAll(
            List<String> filters, String search, org.springframework.data.domain.Pageable pageable) {
        return super.findAll(filters, search, pageable);
    }

    /**
     * Finds a supplier by its code (active or inactive).
     * Cached for performance.
     */
    @Cacheable(value = "suppliers", key = "#supplierCode", unless = "#result == null")
    public SupplierResponse findBySupplierCode(String supplierCode) {
        Supplier supplier = repository.findBySupplierCode(supplierCode)
                .orElseThrow(() -> new ResourceNotFoundException("Supplier not found with code: " + supplierCode));
        return mapper.toResponse(supplier);
    }

    /**
     * Finds a supplier by its email (active or inactive).
     * Cached for performance.
     */
    @Cacheable(value = "suppliers", key = "#email", unless = "#result == null")
    public SupplierResponse findByEmail(String email) {
        Supplier supplier = repository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("Supplier not found with email: " + email));
        return mapper.toResponse(supplier);
    }
}