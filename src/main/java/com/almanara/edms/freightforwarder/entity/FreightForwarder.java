package com.almanara.edms.freightforwarder.entity;

import com.almanara.edms.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Entity representing a freight forwarder.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "freight_forwarders")
public class FreightForwarder extends BaseEntity {

    /**
     * Company name.
     */
    @Column(name = "company_name", nullable = false, length = 200)
    private String companyName;

    /**
     * Contact person name.
     */
    @Column(name = "contact_person", length = 150)
    private String contactPerson;

    /**
     * Email address.
     */
    @Column(name = "email", length = 150)
    private String email;

    /**
     * Phone number.
     */
    @Column(name = "phone", length = 50)
    private String phone;
}