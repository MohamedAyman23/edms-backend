package com.almanara.edms.product;

import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.product.dto.ProductRequest;
import com.almanara.edms.product.dto.ProductResponse;
import com.almanara.edms.product.entity.Product;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Year;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Service for managing Product entities.
 * Audit logging is handled centrally by AuditAspect – no manual audit calls
 * needed.
 *
 * <p>
 * Key design decisions:
 * <ul>
 * <li><b>Product Code:</b> unique across ALL records (active + inactive) –
 * never reused.</li>
 * <li><b>Product Name:</b> unique only among ACTIVE records – allows reuse
 * after soft‑delete.</li>
 * <li><b>Code generation:</b> format PRD-YY-MM-X_XX, sequence per month, never
 * resets.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductService extends AbstractCrudService<Product, UUID, ProductResponse, ProductRequest> {

    private final ProductRepository repository;
    private final ProductMapper mapper;
    private final DocumentSelectionRepository documentSelectionRepository;
    private final SequenceNumberService sequenceNumberService;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<Product, UUID> repository() {
        return repository;
    }

    @Override
    protected ProductMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "Product";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("productCode", "category", "countryOfOrigin", "hsCode");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("productCode", "productName", "hsCode", "category", "brand");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("productCode", "productName", "category", "brand", "hsCode", "countryOfOrigin",
                "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD (shared by delete() and purge()) ====================

    /**
     * Prevents deletion/purge if:
     * - The product has active specifications, OR
     * - The product is referenced in a non‑completed document.
     * Completed statuses (ISSUED, ARCHIVED) do not block deletion.
     */
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        List<String> completedStatuses = List.of("ISSUED", "ARCHIVED");
        return repository.findById(id)
                .map(product -> repository.hasActiveSpecifications(product.getProductCode())
                        || documentSelectionRepository.existsInNonCompletedDocument("products", id, completedStatuses))
                .orElse(false);
    }

    @Override
    protected String referencedElsewhereMessage(UUID id) {
        return "Cannot delete or purge product – it has active specifications or is referenced in a draft/pending/approved document. "
                +
                "Archive or reassign those records first.";
    }

    // ==================== CODE GENERATION ====================

    /**
     * Generates a product code in the format: PRD-YY-MM-X_XX
     * where YY = last two digits of year, MM = month, X_XX = 3‑digit sequence per
     * month.
     *
     * <p>
     * The sequence is stored in the sequence_numbers table with key "product_YYMM".
     * It only increments, never decrements or resets, so numbers are never reused.
     */
    private String generateProductCode() {
        int year = Year.now().getValue() % 100; // last two digits, e.g., 26
        int month = YearMonth.now().getMonthValue(); // 1-12
        String yearMonth = String.format("%02d%02d", year, month); // e.g., "2608"
        long seq = sequenceNumberService.getNextSequenceForKey("product_" + yearMonth);
        return String.format("PRD-%02d-%02d-%03d", year, month, seq);
    }

    // ==================== UNIQUENESS VALIDATIONS ====================

    /**
     * Validates that the product code is unique across ALL records (active +
     * inactive).
     * This prevents reuse of a code after soft‑delete.
     */
    private void validateProductCodeUniqueness(String productCode, UUID excludeId) {
        if (productCode == null || productCode.isBlank())
            return;

        if (excludeId == null) {
            // Create: check if any record (active or inactive) has this code
            if (repository.existsByProductCode(productCode)) {
                throw new DuplicateResourceException("Product code already exists: " + productCode);
            }
        } else {
            // Update: check if any OTHER record (active or inactive) has this code
            repository.findByProductCode(productCode)
                    .filter(existing -> !existing.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("Product code already exists: " + productCode);
                    });
        }
    }

    /**
     * Validates that the product name is unique only among ACTIVE products.
     * Inactive (soft‑deleted) records are ignored, allowing name reuse.
     */
    private void validateProductNameUniqueness(String productName, UUID excludeId) {
        if (productName == null || productName.isBlank())
            return;

        if (excludeId == null) {
            // Create: check if an ACTIVE product has this name
            if (repository.existsByProductNameAndActiveTrue(productName)) {
                throw new DuplicateResourceException("Product name already exists: " + productName);
            }
        } else {
            // Update: check if an ACTIVE product OTHER than this one has this name
            repository.findByProductName(productName)
                    .filter(product -> product.isActive() && !product.getId().equals(excludeId))
                    .ifPresent(existing -> {
                        throw new DuplicateResourceException("Product name already exists: " + productName);
                    });
        }
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public ProductResponse create(ProductRequest request) {
        log.debug("Creating new product: {}", request.productName());

        if (request.productName() == null || request.productName().isBlank()) {
            throw new IllegalArgumentException("Product name is required");
        }
        validateProductNameUniqueness(request.productName(), null);

        // Auto‑generate code if not provided
        String productCode = request.productCode();
        if (productCode == null || productCode.isBlank()) {
            productCode = generateProductCode();
            log.debug("Auto-generated product code: {}", productCode);
        }

        // Validate uniqueness
        validateProductCodeUniqueness(productCode, null);
        

        Product entity = mapper.toEntity(request);
        entity.setProductCode(productCode);

        Product saved = repository.save(entity);
        log.info("Product created successfully: {} ({})", saved.getProductName(), saved.getProductCode());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public ProductResponse update(UUID id, ProductRequest request) {
        log.debug("Updating product: {}", id);

        Product existing = getOrThrow(id);

        String newCode = request.productCode();
        if (newCode != null && !newCode.isBlank() && !newCode.equals(existing.getProductCode())) {
            validateProductCodeUniqueness(newCode, id);
            existing.setProductCode(newCode);
        }

        String newName = request.productName();
        if (newName != null && !newName.isBlank() && !newName.equals(existing.getProductName())) {
            validateProductNameUniqueness(newName, id);
        }

        mapper.updateEntityFromRequest(request, existing);
        Product saved = repository.save(existing);
        log.info("Product updated successfully: {} ({})", saved.getProductName(), saved.getProductCode());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (soft‑delete) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting product: {}", id);
        Product product = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() automatically, then sets active=false
        log.info("Product soft-deleted successfully: {} ({})", product.getProductName(), product.getProductCode());
    }

    // purge() is handled by the base class – no override needed

    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public ProductResponse findByProductCode(String productCode) {
        Product entity = repository.findByProductCode(productCode)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with code: " + productCode));
        return mapper.toResponse(entity);
    }

    @Transactional(readOnly = true)
    public ProductResponse findByProductName(String productName) {
        Product entity = repository.findByProductName(productName)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with name: " + productName));
        return mapper.toResponse(entity);
    }

    @Transactional(readOnly = true)
    public boolean existsByProductCode(String productCode) {
        return repository.existsByProductCode(productCode);
    }

    @Transactional(readOnly = true)
    public boolean existsByProductName(String productName) {
        return repository.existsByProductNameAndActiveTrue(productName);
    }
}