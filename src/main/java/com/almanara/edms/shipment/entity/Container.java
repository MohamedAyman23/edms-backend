package com.almanara.edms.shipment.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.containertype.entity.ContainerType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "containers")
public class Container extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shipment_id", nullable = true)   // ⬅️ changed from false to true
    private Shipment shipment;

    @Column(name = "container_number", nullable = false, length = 20)
    private String containerNumber;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "container_type_id")
    private ContainerType containerType;

    @Column(name = "seal_number", length = 50)
    private String sealNumber;

    @Column(name = "gross_weight_kg", precision = 12, scale = 2)
    private BigDecimal grossWeight;

    @Column(name = "net_weight_kg", precision = 12, scale = 2)
    private BigDecimal netWeight;

    @Column(name = "volume_cbm", precision = 12, scale = 2)
    private BigDecimal volumeCbm;
}