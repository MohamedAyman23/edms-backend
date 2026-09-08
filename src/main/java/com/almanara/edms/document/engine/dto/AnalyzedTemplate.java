package com.almanara.edms.document.engine.dto;

import com.almanara.edms.document.engine.parser.TemplateCellToken;
import com.almanara.edms.document.template.dto.TemplateBlockInfo;
import com.almanara.edms.document.template.dto.TemplateValidationResult;

import java.util.List;

public record AnalyzedTemplate(
    List<TemplateCellToken> tokens,
    List<TemplateBlockInfo> repeatingBlocks,
    TemplateValidationResult validation
) {}