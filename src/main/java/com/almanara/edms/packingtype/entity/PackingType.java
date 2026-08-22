package com.almanara.edms.packingtype.entity;

import com.almanara.edms.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Entity representing a packing type (e.g., "Carton", "Bag").
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "packing_types")
public class PackingType extends BaseEntity {

    /**
     * Unique name of the packing type.
     */
    @Column(name = "name", nullable = false, unique = true, length = 100)
    private String name;

    /**
     * Optional description of the packing type.
     */
    @Column(name = "description", length = 300)
    private String description;
}