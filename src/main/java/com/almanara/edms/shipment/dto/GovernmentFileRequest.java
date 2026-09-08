package com.almanara.edms.shipment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record GovernmentFileRequest(
        @NotBlank @Size(max = 255) String fileName,
        @NotBlank String fileType, // PDF, WORD, EXCEL, TEXT
        String description
) {}