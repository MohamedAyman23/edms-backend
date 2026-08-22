package com.almanara.edms.shipment.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.containertype.entity.ContainerType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * Entity representing a shipping container.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "containers")
public class Container extends BaseEntity {

    /**
     * The shipment this container belongs to.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shipment_id", nullable = false)
    private Shipment shipment;

    /**
     * Unique container number.
     */
    @Column(name = "container_number", nullable = false, length = 20)
    private String containerNumber;

    /**
     * Type of container (e.g., 20ft, 40ft).
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "container_type_id")
    private ContainerType containerType;

    /**
     * Seal number on the container.
     */
    @Column(name = "seal_number", length = 50)
    private String sealNumber;

    /**
     * Weight in kilograms.
     */
    @Column(name = "weight_kg", precision = 12, scale = 2)
    private BigDecimal weightKg;

    /**
     * Volume in cubic meters.
     */
    @Column(name = "volume_cbm", precision = 12, scale = 2)
    private BigDecimal volumeCbm;
}