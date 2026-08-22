package com.almanara.edms.bank;

import com.almanara.edms.bank.entity.Bank;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface BankRepository extends BaseRepository<Bank, UUID> {

    // ==================== FINDERS ====================

    /**
     * Finds a bank by SWIFT code, regardless of active status.
     * Used for update checks.
     */
    Optional<Bank> findBySwiftCode(String swiftCode);

    /**
     * Finds a bank by IBAN, regardless of active status.
     * Used for update checks.
     */
    Optional<Bank> findByIban(String iban);

    /**
     * Finds a bank by account number, regardless of active status.
     * Used for update checks.
     */
    Optional<Bank> findByAccountNumber(String accountNumber);

    // ==================== UNIQUENESS CHECKS (active‑only) ====================

    /**
     * Checks whether an ACTIVE bank with the given SWIFT code exists.
     * Used for validation – allows reuse after soft‑delete.
     */
    @Query("SELECT CASE WHEN COUNT(b) > 0 THEN true ELSE false END " +
            "FROM Bank b WHERE b.swiftCode = :swiftCode AND b.active = true")
    boolean existsBySwiftCodeAndActiveTrue(@Param("swiftCode") String swiftCode);

    /**
     * Checks whether an ACTIVE bank with the given IBAN exists.
     */
    @Query("SELECT CASE WHEN COUNT(b) > 0 THEN true ELSE false END " +
            "FROM Bank b WHERE b.iban = :iban AND b.active = true")
    boolean existsByIbanAndActiveTrue(@Param("iban") String iban);

    /**
     * Checks whether an ACTIVE bank with the given account number exists.
     */
    @Query("SELECT CASE WHEN COUNT(b) > 0 THEN true ELSE false END " +
            "FROM Bank b WHERE b.accountNumber = :accountNumber AND b.active = true")
    boolean existsByAccountNumberAndActiveTrue(@Param("accountNumber") String accountNumber);
}