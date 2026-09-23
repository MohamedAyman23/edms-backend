package com.almanara.edms.bank.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record BankRequest(
        @NotBlank @Size(max = 200) String bankName,
        @Size(max = 200) String accountName,
        @Size(max = 150) String branch,
        @Size(max = 20) String swiftCode,
        @Size(max = 50) String accountNumber,
        @Size(max = 50) String iban,
        @Size(max = 200) String beneficiaryName,

        /** ISO 4217 currency code. Required — the primary-per-currency
         *  rule needs it, and the Bank Accounts form always sends it. */
        @NotBlank @Size(min = 3, max = 3) String currency,

        /** When true on create or update, the service clears any existing
         *  primary for the same currency before persisting this one. Null
         *  is treated as false. */
        Boolean isPrimary,

        @Size(max = 10) String userStatus) {
}