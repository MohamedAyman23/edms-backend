package com.almanara.edms.productspec;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.common.service.AbstractCrudService;
import com.almanara.edms.product.ProductRepository;
import com.almanara.edms.productspec.dto.ProductSpecificationRequest;
import com.almanara.edms.productspec.dto.ProductSpecificationResponse;
import com.almanara.edms.productspec.entity.ProductSpecification;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ProductSpecificationService extends AbstractCrudService<ProductSpecification, UUID, ProductSpecificationResponse, ProductSpecificationRequest> {

    private final ProductSpecificationRepository repository;
    private final ProductSpecificationMapper mapper;
    private final ProductRepository productRepository;

    // ==================== BASE CLASS OVERRIDES ====================

    @Override
    protected BaseRepository<ProductSpecification, UUID> repository() {
        return repository;
    }

    @Override
    protected ProductSpecificationMapper mapper() {
        return mapper;
    }

    @Override
    protected String entityName() {
        return "ProductSpecification";
    }

    @Override
    protected Set<String> filterableFields() {
        return Set.of("productCode", "grade", "cropYear");
    }

    @Override
    protected Set<String> searchableFields() {
        return Set.of("productCode", "grade", "cropYear", "size");
    }

    @Override
    protected Set<String> sortableFields() {
        return Set.of("productCode", "grade", "cropYear", "size", "createdAt", "updatedAt");
    }

    // ==================== REFERENCE GUARD ====================
    // ProductSpecification has no references from other entities.
    @Override
    protected boolean isReferencedElsewhere(UUID id) {
        return false;
    }

    // ==================== PRIVATE HELPERS ====================

    /**
     * Validate that the product exists and is active.
     */
    private void validateProductExists(String productCode) {
        if (productCode == null || productCode.isBlank()) {
            throw new IllegalArgumentException("Product code is required");
        }
        if (!productRepository.existsByProductCode(productCode)) {
            throw new ResourceNotFoundException("Product not found with code: " + productCode);
        }
    }

    // ==================== CREATE ====================

    @Override
    @Transactional
    public ProductSpecificationResponse create(ProductSpecificationRequest request) {
        log.debug("Creating new product specification for product: {}", request.productCode());

        validateProductExists(request.productCode());

        ProductSpecification entity = mapper.toEntity(request);
        ProductSpecification saved = repository.save(entity);
        log.info("Product specification created for product: {}", saved.getProductCode());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== UPDATE ====================

    @Override
    @Transactional
    public ProductSpecificationResponse update(UUID id, ProductSpecificationRequest request) {
        log.debug("Updating product specification: {}", id);

        ProductSpecification existing = getOrThrow(id);

        String newProductCode = request.productCode();
        if (newProductCode != null && !newProductCode.isBlank() && !newProductCode.equals(existing.getProductCode())) {
            validateProductExists(newProductCode);
        }

        mapper.updateEntityFromRequest(request, existing);
        ProductSpecification saved = repository.save(existing);
        log.info("Product specification updated for product: {}", saved.getProductCode());

        // Audit is handled by AuditAspect
        return mapper.toResponse(saved);
    }

    // ==================== DELETE (uses base implementation with reference guard) ====================

    @Override
    @Transactional
    public void delete(UUID id) {
        log.debug("Soft-deleting product specification: {}", id);
        ProductSpecification spec = getOrThrow(id);
        super.delete(id); // calls isReferencedElsewhere() (currently false)
        log.info("Product specification soft-deleted for product: {}", spec.getProductCode());
    }


    // ==================== CUSTOM BUSINESS METHODS ====================

    @Transactional(readOnly = true)
    public List<ProductSpecificationResponse> findByProductCode(String productCode) {
        List<ProductSpecification> entities = repository.findByProductCode(productCode);
        return entities.stream()
                .map(mapper::toResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public boolean existsByProductCode(String productCode) {
        return repository.existsByProductCode(productCode);
    }
}