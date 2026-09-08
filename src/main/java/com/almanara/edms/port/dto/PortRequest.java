package com.almanara.edms.port.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PortRequest(
                @NotBlank @Size(max = 150) String name,
                @Size(max = 100) String country,
                @NotBlank @Size(max = 10) String unlocode,
                @NotBlank @Size(max = 10) String portType,
                @Size(max = 10) String userStatus) {
}
