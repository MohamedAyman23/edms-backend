package com.almanara.edms.paymentterm;

import com.almanara.edms.paymentterm.entity.PaymentTerm;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PaymentTermRepository extends BaseRepository<PaymentTerm, UUID> {

    // ==================== FINDERS ====================

    Optional<PaymentTerm> findByName(String name);

    // ==================== EXISTENCE CHECKS ====================

    boolean existsByName(String name);

    // ==================== BUSINESS RULE VALIDATIONS ====================

    /**
     * Check if payment term has any active customers (for delete validation).
     * Uses EXISTS for performance – stops at first match.
     */
    @Query("SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END " +
            "FROM Customer c " +
            "WHERE c.preferredPaymentTerms = :paymentTermName AND c.active = true")
    boolean hasActiveCustomers(@Param("paymentTermName") String paymentTermName);
}