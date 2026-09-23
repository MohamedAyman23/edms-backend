package com.almanara.edms.bank;

import com.almanara.edms.bank.entity.Bank;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface BankRepository extends BaseRepository<Bank, UUID> {

        // ==================== FINDERS ====================

        Optional<Bank> findBySwiftCode(String swiftCode);

        Optional<Bank> findByIban(String iban);

        Optional<Bank> findByAccountNumber(String accountNumber);

        // ==================== UNIQUENESS CHECKS (active‑only) ====================

        @Query("SELECT CASE WHEN COUNT(b) > 0 THEN true ELSE false END " +
                        "FROM Bank b WHERE b.swiftCode = :swiftCode AND b.active = true")
        boolean existsBySwiftCodeAndActiveTrue(@Param("swiftCode") String swiftCode);

        @Query("SELECT CASE WHEN COUNT(b) > 0 THEN true ELSE false END " +
                        "FROM Bank b WHERE b.iban = :iban AND b.active = true")
        boolean existsByIbanAndActiveTrue(@Param("iban") String iban);

        @Query("SELECT CASE WHEN COUNT(b) > 0 THEN true ELSE false END " +
                        "FROM Bank b WHERE b.accountNumber = :accountNumber AND b.active = true")
        boolean existsByAccountNumberAndActiveTrue(@Param("accountNumber") String accountNumber);

        // ==================== PRIMARY-ACCOUNT HANDLING ====================

        /**
         * The active primary account for a currency, if any. Used by the
         * document generation engine to resolve {{banks.*}} tokens for
         * invoices in that currency.
         */
        Optional<Bank> findByCurrencyAndIsPrimaryTrueAndActiveTrue(String currency);

        /**
         * Clears the primary flag on every active account in the given
         * currency, except {@code excludeId}. Pass null to clear all of them.
         *
         * clearAutomatically = true is required — this is a bulk JPQL UPDATE,
         * which writes directly to the database and bypasses Hibernate's
         * first-level (session) cache. Without clearing, an immediately-
         * following findById() on the same bank would return the stale pre-
         * update instance.
         *
         * Called by BankService before saving a new/updated primary so the
         * partial unique index uk_banks_primary_per_currency doesn't trip.
         */
        @Modifying(clearAutomatically = true)
        @Query("UPDATE Bank b SET b.isPrimary = false " +
                        "WHERE b.currency = :currency AND b.isPrimary = true " +
                        "AND b.active = true " +
                        "AND (:excludeId IS NULL OR b.id <> :excludeId)")
        int clearOtherPrimaries(@Param("currency") String currency,
                        @Param("excludeId") UUID excludeId);
}