package com.almanara.edms.productspec.entity;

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
@Table(name = "product_specifications")
public class ProductSpecification extends BaseEntity {

    @Column(name = "product_code", nullable = false, length = 50)
    private String productCode;

    @Column(name = "grade", length = 50)
    private String grade;

    @Column(name = "size", length = 50)
    private String size;

    @Column(name = "crop_year", length = 10)
    private String cropYear;

    @Column(name = "moisture", length = 20)
    private String moisture;

    @Column(name = "purity", length = 20)
    private String purity;

    @Column(name = "broken_percent", length = 20)
    private String brokenPercent;

    @Column(name = "defects", length = 200)
    private String defects;

    @Column(name = "color", length = 50)
    private String color;

    @Column(name = "brix", length = 20)
    private String brix;

    @Column(name = "storage_temperature", length = 50)
    private String storageTemperature;
}
