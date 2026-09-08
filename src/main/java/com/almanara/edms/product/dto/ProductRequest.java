package com.almanara.edms.product.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ProductRequest(
                // productCode is now optional – service will auto-generate if not provided
                @Size(max = 50) String productCode,

                @NotBlank @Size(max = 200) String productName,

                @Size(max = 100) String category,

                @Size(max = 20) String hsCode,

                @Size(max = 100) String countryOfOrigin,

                @Size(max = 100) String brand,

                @Size(max = 100) String defaultPacking,

                @Size(max = 20) String unitOfMeasure,

                @Size(max = 1000) String description,

                @Size(max = 10) String userStatus) {
}