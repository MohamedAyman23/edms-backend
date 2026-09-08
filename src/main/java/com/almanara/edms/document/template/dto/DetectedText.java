package com.almanara.edms.document.template.dto;

/**
 * Represents a static text detected in a template file (Excel cell or PDF form field).
 * Used by the UI Mapper to allow users to map static text to database fields.
 */
public record DetectedText(
        String id,           // Unique identifier, e.g., "text0"
        String text,         // The actual static text value
        String location      // Excel: "Sheet1!B4", PDF: field name
) {}