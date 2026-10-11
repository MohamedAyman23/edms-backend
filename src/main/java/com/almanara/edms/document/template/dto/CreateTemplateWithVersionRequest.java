package com.almanara.edms.document.template.dto;

import com.almanara.edms.document.template.entity.TemplateVersion;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CreateTemplateWithVersionRequest(
    @NotNull UUID documentTypeId,
    @NotBlank @Size(max = 100) String name,
    @NotBlank @Size(max = 10) String format,  // PDF | EXCEL | WORD, any case (stored upper case)
    @NotNull TemplateVersion.SourceType sourceType,  // UPLOADED_EXCEL | UPLOADED_WORD, suiting the format; this endpoint stores UPLOADED_EXCEL only
    String definition,        // unused: DESIGNER is no longer accepted
    String storageKey         // required: a server-generated templates/ key (UPLOADED_EXCEL)
) {}