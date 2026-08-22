package com.almanara.edms.unitofmeasure;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.unitofmeasure.entity.UnitOfMeasure;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UnitOfMeasureRepository extends BaseRepository<UnitOfMeasure, UUID> {

    // ==================== FINDERS ====================

    Optional<UnitOfMeasure> findByCode(String code);

    Optional<UnitOfMeasure> findByName(String name);

    // ==================== EXISTENCE CHECKS ====================

    boolean existsByCode(String code);

    boolean existsByName(String name);

    // ==================== BUSINESS RULE VALIDATIONS ====================

    /**
     * Check if unit of measure has any active products (for delete validation).
     * Uses EXISTS for performance – stops at first match.
     */
    @Query("SELECT CASE WHEN COUNT(p) > 0 THEN true ELSE false END " +
            "FROM Product p " +
            "WHERE p.unitOfMeasure = :unitCode AND p.active = true")
    boolean hasActiveProducts(@Param("unitCode") String unitCode);
}