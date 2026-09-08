package com.almanara.edms.document.template.dto;

import java.util.List;

/**
 * Represents a database table available for mapping, with its list of field names.
 */
public record AvailableTable(
        String name,
        List<String> fields
) {}