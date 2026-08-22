package com.almanara.edms.product.entity;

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
@Table(name = "products")
public class Product extends BaseEntity {

    @Column(name = "product_code", nullable = false, unique = true, length = 50)
    private String productCode;

    @Column(name = "product_name", nullable = false, length = 200)
    private String productName;

    @Column(name = "category", length = 100)
    private String category;

    @Column(name = "hs_code", length = 20)
    private String hsCode;

    @Column(name = "country_of_origin", length = 100)
    private String countryOfOrigin;

    @Column(name = "brand", length = 100)
    private String brand;

    @Column(name = "default_packing", length = 100)
    private String defaultPacking;

    @Column(name = "unit_of_measure", length = 20)
    private String unitOfMeasure;

    @Column(name = "description", length = 1000)
    private String description;
}
