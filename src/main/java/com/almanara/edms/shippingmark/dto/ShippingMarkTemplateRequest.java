package com.almanara.edms.shippingmark.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ShippingMarkTemplateRequest(
                @NotBlank @Size(max = 150) String name,
                @Size(max = 50) String customerCode,
                @Size(max = 2000) String content,
                @Size(max = 10) String userStatus) {
}
