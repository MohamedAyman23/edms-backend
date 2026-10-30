package com.almanara.edms.document.numbering.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record NumberingConfigurationRequest(
    @NotNull UUID documentTypeId,
    @NotBlank @Size(max = 10) String prefix,
    @Size(max = 10) String suffix,
    @Min(1) Long sequenceStart,
    @Min(1) Integer padding,
    String resetPolicy,  // NEVER, YEARLY, MONTHLY
    String numberFormat  // COMPACT (default of a new configuration) or DASHED; omitted or blank keeps the stored one
) {}