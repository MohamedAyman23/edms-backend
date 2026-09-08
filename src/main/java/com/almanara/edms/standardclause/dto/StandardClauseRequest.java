package com.almanara.edms.standardclause.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;


public record StandardClauseRequest(
        @NotBlank @Size(max = 200)
        String title,
        @Size(max = 100)
        String category,
        @NotBlank @Size(max = 4000)
        String content,
        @Size(max = 10)
        String userStatus
) {
}
