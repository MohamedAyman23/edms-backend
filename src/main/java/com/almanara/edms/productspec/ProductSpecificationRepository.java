package com.almanara.edms.productspec;

import com.almanara.edms.productspec.entity.ProductSpecification;
import com.almanara.edms.common.repository.BaseRepository;

import java.util.List;
import java.util.UUID;

public interface ProductSpecificationRepository extends BaseRepository<ProductSpecification, UUID> {

    // ==================== FINDERS ====================

    List<ProductSpecification> findByProductCode(String productCode);

    // ==================== EXISTENCE CHECKS ====================

    boolean existsByProductCode(String productCode);
}