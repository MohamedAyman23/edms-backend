package com.almanara.edms.bank.entity;

import com.almanara.edms.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;


@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "banks")
public class Bank extends BaseEntity {

    @Column(name = "bank_name", nullable = false, length = 200)
    private String bankName;

    /** The name on the account — e.g. "Almanara for Agricultural Crops".
     *  Different from beneficiaryName when the recipient differs from the
     *  account holder. */
    @Column(name = "account_name", length = 200)
    private String accountName;

    @Column(name = "branch", length = 150)
    private String branch;

    @Column(name = "swift_code", length = 20)
    private String swiftCode;

    @Column(name = "account_number", length = 50)
    private String accountNumber;

    @Column(name = "iban", length = 50)
    private String iban;

    @Column(name = "beneficiary_name", length = 200)
    private String beneficiaryName;

    /**
     * ISO 4217 currency code (USD, EUR, EGP, ...). Determines which
     * invoices can be paid into this account, and — with isPrimary —
     * which account is picked by default for invoices of that currency.
     */
    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "EGP";

    /**
     * At most one primary per currency, enforced by the partial unique
     * index uk_banks_primary_per_currency. Managed exclusively through
     * BankService.setAsPrimary() or the create/update flows in
     * BankService, never by direct entity mutation.
     */
    @Column(name = "is_primary", nullable = false)
    private boolean isPrimary = false;
}