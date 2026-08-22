package com.almanara.edms.consignee.entity;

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
@Table(name = "consignees")
public class Consignee extends BaseEntity {

    @Column(name = "consignee_name", nullable = false, length = 200)
    private String consigneeName;

    @Column(name = "address", length = 500)
    private String address;

    @Column(name = "country", length = 100)
    private String country;

    @Column(name = "contact_details", length = 300)
    private String contactDetails;
}
