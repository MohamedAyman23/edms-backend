package com.almanara.edms.document.selection.dto;

import java.util.List;
import java.util.UUID;

public record DocumentSelectionsByDocumentResponse(
        UUID documentId,
        List<DocumentSelectionResponse> selections
) {}