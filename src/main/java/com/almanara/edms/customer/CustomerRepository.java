package com.almanara.edms.customer;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.customer.entity.Customer;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface CustomerRepository extends BaseRepository<Customer, UUID> {

        long countByActiveTrue();

        Optional<Customer> findByCustomerCode(String customerCode);

        Optional<Customer> findByEmail(String email);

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
}