package com.almanara.edms.product;

import com.almanara.edms.product.entity.Product;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Repository for Product entities.
 */
public interface ProductRepository extends BaseRepository<Product, UUID> {

        /**
         * Counts active products (legacy – no longer used for code generation).
         *
         * @return the number of active products
         */
        long countByActiveTrue();

        /**
         * Finds a product by its unique product code.
         * Returns the entity regardless of active status.
         *
         * @param productCode the product code
         * @return Optional containing the found product
         */
        Optional<Product> findByProductCode(String productCode);

        /**
         * Finds a product by its name.
         *
         * @param productName the product name
         * @return Optional containing the found product
         */
        Optional<Product> findByProductName(String productName);

        // ========== UNIQUENESS CHECKS ==========

        /**
         * Checks whether a product with the given code exists.
         * Checks ALL records (active + inactive) to prevent code reuse after
         * soft‑delete.
         *
         * @param productCode the product code
         * @return true if exists (active or inactive)
         */
        boolean existsByProductCode(String productCode);

        /**
         * Checks whether a product with the given name exists.
         * Checks only ACTIVE records – allows name reuse after soft‑delete.
         *
         * @param productName the product name
         * @return true if an active product with this name exists
         */
        @Query("SELECT CASE WHEN COUNT(p) > 0 THEN true ELSE false END " +
                        "FROM Product p WHERE p.productName = :productName AND p.active = true")
        boolean existsByProductNameAndActiveTrue(@Param("productName") String productName);

        // ========== REFERENCE CHECKS (for deletion/purge guard) ==========

        /**
         * Checks if the product has any active product specifications.
         * Used by isReferencedElsewhere() to block deletion if active specs exist.
         *
         * @param productCode the product code
         * @return true if there is at least one active specification for this product
         */
        @Query("SELECT CASE WHEN COUNT(ps) > 0 THEN true ELSE false END " +
                        "FROM ProductSpecification ps " +
                        "WHERE ps.productCode = :productCode AND ps.active = true")
        boolean hasActiveSpecifications(@Param("productCode") String productCode);
}