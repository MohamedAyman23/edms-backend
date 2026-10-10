package com.almanara.edms.supplier;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.supplier.entity.Supplier;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for Supplier entities.
 */
public interface SupplierRepository extends BaseRepository<Supplier, UUID> {

    /**
     * Counts active suppliers (used for code generation).
     *
     * @return the number of active suppliers
     */
    long countByActiveTrue();

    /**
     * Finds a supplier by its unique supplier code.
     *
     * @param supplierCode the supplier code
     * @return Optional containing the found entity, or empty if not found
     */
    Optional<Supplier> findBySupplierCode(String supplierCode);

    /**
     * Finds a supplier by its email address.
     *
     * @param email the email
     * @return Optional containing the found entity, or empty if not found
     */
    Optional<Supplier> findByEmail(String email);

    // Inactive (soft-deleted) rows may share an email with an active one: prefer the active row, never fail on two.
    Optional<Supplier> findFirstByEmailOrderByActiveDescCreatedAtAsc(String email);

    boolean existsByEmailAndActiveTrueAndIdNot(String email, UUID id);

    /**
     * Checks whether a supplier with the given code exists.
     *
     * @param supplierCode the supplier code
     * @return true if exists, false otherwise
     */
    boolean existsBySupplierCode(String supplierCode);

    /**
     * Checks whether a supplier with the given email exists.
     *
     * @param email the email
     * @return true if exists, false otherwise
     */
    boolean existsByEmail(String email);

    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END " +
            "FROM Supplier s WHERE s.supplierCode = :supplierCode AND s.active = true")
    boolean existsBySupplierCodeAndActiveTrue(@Param("supplierCode") String supplierCode);

    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END " +
            "FROM Supplier s WHERE s.email = :email AND s.active = true")
    boolean existsByEmailAndActiveTrue(@Param("email") String email);

}