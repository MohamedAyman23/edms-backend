package com.almanara.edms.inspectioncompany.entity;

import com.almanara.edms.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Entity representing an inspection company.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "inspection_companies")
public class InspectionCompany extends BaseEntity {

    /**
     * Company name (unique).
     */
    @Column(name = "name", nullable = false, unique = true, length = 200)
    private String name;

    /**
     * Contact details (phone, email, address, etc.).
     */
    @Column(name = "contact_details", length = 300)
    private String contactDetails;
}