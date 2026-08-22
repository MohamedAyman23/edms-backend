package com.almanara.edms.document.engine.dto;

import java.util.UUID;

/**
 * Intermediate result of loading + rendering a document's data, produced
 * inside a read-only transaction (see DocumentGenerationTransactionService).
 * html is null when format == EXCEL, since Excel generation reads directly
 * from `context` and never needs the Thymeleaf-rendered HTML.
 */
public record RenderedDocument(
    UUID documentId,
    String documentTypeCode,
    DocumentContext context,
    String html
) {}