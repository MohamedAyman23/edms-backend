package com.almanara.edms.bank.entity;

import com.almanara.edms.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;


@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "banks")
public class Bank extends BaseEntity {

    @Column(name = "bank_name", nullable = false, length = 200)
    private String bankName;

    @Column(name = "branch", length = 150)
    private String branch;

    @Column(name = "swift_code", length = 20)
    private String swiftCode;

    @Column(name = "account_number", length = 50)
    private String accountNumber;

    @Column(name = "iban", length = 50)
    private String iban;

    @Column(name = "beneficiary_name", length = 200)
    private String beneficiaryName;
}
