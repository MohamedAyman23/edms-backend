package com.almanara.edms.company.entity;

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
@Table(name = "companies")
public class Company extends BaseEntity {

    @Column(name = "company_name", nullable = false, length = 200)
    private String companyName;

    @Column(name = "address", length = 500)
    private String address;

    @Column(name = "phone", length = 50)
    private String phone;

    @Column(name = "email", length = 150)
    private String email;

    @Column(name = "website", length = 200)
    private String website;

    @Column(name = "tax_registration_no", length = 100)
    private String taxRegistrationNo;

    @Column(name = "commercial_registration_no", length = 100)
    private String commercialRegistrationNo;

    @Column(name = "export_registration_no", length = 100)
    private String exportRegistrationNo;

    @Column(name = "logo_url", length = 500)
    private String logoUrl;
}
