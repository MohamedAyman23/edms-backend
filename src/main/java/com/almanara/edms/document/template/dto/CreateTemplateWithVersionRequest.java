package com.almanara.edms.document.template.dto;

import com.almanara.edms.document.template.entity.TemplateVersion;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CreateTemplateWithVersionRequest(
    @NotNull UUID documentTypeId,
    @NotBlank @Size(max = 100) String name,
    @NotBlank @Size(max = 10) String format,  // PDF | EXCEL
    @NotNull TemplateVersion.SourceType sourceType,  // DESIGNER | UPLOADED_XLSX
    String definition,        // required if sourceType = DESIGNER
    String storageKey         // required if sourceType = UPLOADED_XLSX
) {}