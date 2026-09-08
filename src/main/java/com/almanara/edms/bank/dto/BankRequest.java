package com.almanara.edms.bank.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record BankRequest(
                @NotBlank @Size(max = 200) String bankName,
                @Size(max = 150) String branch,
                @Size(max = 20) String swiftCode,
                @Size(max = 50) String accountNumber,
                @Size(max = 50) String iban,
                @Size(max = 200) String beneficiaryName,
                @Size(max = 10) String userStatus) {
}
