package com.almanara.edms.customsbroker.entity;

import com.almanara.edms.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Entity representing a customs broker.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "customs_brokers")
public class CustomsBroker extends BaseEntity {

    /**
     * Company name of the customs broker.
     */
    @Column(name = "company_name", nullable = false, length = 200)
    private String companyName;

    /**
     * Contact details (phone, email, etc.).
     */
    @Column(name = "contact_details", length = 300)
    private String contactDetails;
}