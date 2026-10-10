package com.almanara.edms.customer.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.customer.entity.Customer;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.Optional;
import java.util.UUID;

public interface CustomerRepository extends BaseRepository<Customer, UUID> {

        long countByActiveTrue();

        Optional<Customer> findByCustomerCode(String customerCode);

        Optional<Customer> findByEmail(String email);

        // Inactive (soft-deleted) rows may share an email with an active one: prefer the active row, never fail on two.
        Optional<Customer> findFirstByEmailOrderByActiveDescCreatedAtAsc(String email);

        boolean existsByEmailAndActiveTrueAndIdNot(String email, UUID id);

        Optional<Customer> findByPhone(String phone);

        // --- Check existence across ALL records (active + inactive) for code ---
        boolean existsByCustomerCode(String customerCode);

        // --- Active-only checks for email and phone ---
        @Query("SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END " +
                        "FROM Customer c WHERE c.email = :email AND c.active = true")
        boolean existsByEmailAndActiveTrue(@Param("email") String email);

        @Query("SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END " +
                        "FROM Customer c WHERE c.phone = :phone AND c.active = true")
        boolean existsByPhoneAndActiveTrue(@Param("phone") String phone);

        @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END " +
                        "FROM Shipment s WHERE s.customer.id = :customerId AND s.active = true")
        boolean hasActiveShipments(@Param("customerId") UUID customerId);

        @Query("""
                        SELECT COUNT(o.id) AS totalOrders,
                                COALESCE(SUM(o.totalAmount), 0) AS totalOrderValue
                                FROM Order o
                                WHERE o.customer.id = :customerId
                                AND o.active = true
                                """)
        CustomerStatisticsProjection findOrderStatistics(@Param("customerId") UUID customerId);

        @Query("""
                        SELECT
                            c.id AS id,
                            c.customerCode AS customerCode,
                            c.companyName AS companyName,
                            c.country AS country,
                            c.city AS city,
                            c.email AS email,
                            c.phone AS phone,
                            c.preferredCurrency AS preferredCurrency,
                            COUNT(o.id) AS totalOrders,
                            COALESCE(SUM(o.totalAmount), 0) AS totalOrderValue,
                            c.createdAt AS createdAt,
                            c.updatedAt AS updatedAt
                        FROM Customer c
                        LEFT JOIN Order o
                            ON o.customer.id = c.id
                            AND o.active = true
                        WHERE c.active = true
                        GROUP BY
                            c.id,
                            c.customerCode,
                            c.companyName,
                            c.country,
                            c.city,
                            c.email,
                            c.phone,
                            c.preferredCurrency,
                            c.createdAt,
                            c.updatedAt
                        """)
        Page<CustomerWithStatisticsProjection> findAllWithStatistics(Pageable pageable);
}