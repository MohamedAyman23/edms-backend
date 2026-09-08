package com.almanara.edms.certificatetype.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CertificateTypeRequest(
                @NotBlank @Size(max = 150) String name,
                @Size(max = 300) String description,
                @Size(max = 10) String userStatus) {
}
