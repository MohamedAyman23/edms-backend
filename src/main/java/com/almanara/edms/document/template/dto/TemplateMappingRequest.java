package com.almanara.edms.document.template.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record TemplateMappingRequest(
        @NotBlank String fileId,
        @NotBlank String type,
        @NotBlank String name,
        @NotNull UUID documentTypeId,
        @NotBlank String format,
        Map<String, String> mappings,
        Map<String, String> locationMap,
        List<BlockMapping> blockMappings,
        Map<String, CollectionMapping> collectionMappings,
        Map<String, RuntimeMapping> runtimeMappings
) {}