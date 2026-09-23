package com.almanara.edms.finance.document.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record FinancialDocumentResponse(
        UUID id,
        UUID documentId,
        String documentRole,

        String counterpartyType,
        UUID counterpartyId,
        String counterpartyName,

        BigDecimal amount,
        String currency,
        BigDecimal fxRateToBase,
        BigDecimal baseAmount,

        BigDecimal vatRate,
        BigDecimal vatAmount,

        LocalDate documentDate,
        LocalDate dueDate,
        String externalReference,

        boolean active,
        Instant createdAt,
        Instant updatedAt,
        String createdBy,
        String updatedBy
) {}