package com.almanara.edms.supplier.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SupplierRequest(
                // supplierCode is now optional – service will auto-generate if not provided
                @Size(max = 50) String supplierCode,

                @NotBlank @Size(max = 200) String companyName,

                @Size(max = 500) String address,

                @Size(max = 150) String contactPerson,

                @Size(max = 50) String phone,

                @Size(max = 150) String email,

                @Size(max = 500) String productsSupplied,

                @Size(max = 10) String userStatus) {
}