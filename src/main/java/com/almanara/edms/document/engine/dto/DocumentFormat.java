package com.almanara.edms.document.engine.dto;

/**
 * Supported output formats for document generation.
 * Using an enum instead of a raw String prevents silent fallback
 * to PDF on typos or unsupported values.
 */
public enum DocumentFormat {
    PDF,
    EXCEL,
    WORD
    ;

    /**
     * Resolves a format string, defaulting to PDF when null/blank
     * (matching DocumentGenerationRequest's documented "defaults to PDF"
     * contract) — but failing  fast on anything else unrecognized. A
     * typo like "EXCLE" must not silently produce a PDF.
     */
    public static DocumentFormat fromString(String value) {
        if (value == null || value.isBlank()) {
            return PDF;
        }
        try {
            return DocumentFormat.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unsupported document format: " + value);
        }
    }
}