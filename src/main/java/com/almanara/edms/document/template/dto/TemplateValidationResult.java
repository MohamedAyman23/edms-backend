package com.almanara.edms.document.template.dto;

import java.util.List;

public record TemplateValidationResult(
    boolean valid,
    int tokensFound,
    List<TemplateTokenIssue> issues,
    List<TemplateBlockInfo> repeatingBlocks
) {}