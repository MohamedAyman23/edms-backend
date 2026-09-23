package com.almanara.edms.bank.dto;

public record BankResponse(
        java.util.UUID id,
        String bankName,
        String accountName,
        String branch,
        String swiftCode,
        String accountNumber,
        String iban,
        String beneficiaryName,
        String currency,
        boolean isPrimary,
        String userStatus,
        boolean active,
        java.time.Instant createdAt,
        java.time.Instant updatedAt,
        String createdBy,
        String updatedBy) {
}