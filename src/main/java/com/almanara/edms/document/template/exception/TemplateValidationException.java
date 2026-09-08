package com.almanara.edms.document.template.exception;

import com.almanara.edms.document.template.dto.TemplateValidationResult;
import lombok.Getter;

@Getter
public class TemplateValidationException extends RuntimeException {

    private final TemplateValidationResult result;

    public TemplateValidationException(TemplateValidationResult result) {
        super(result.issues().stream()
                .filter(i -> !i.valid())
                .map(i -> i.cellReference() + " — " + i.message())
                .reduce((a, b) -> a + "; " + b)
                .orElse("Template validation failed"));
        this.result = result;
    }
}