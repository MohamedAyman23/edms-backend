package com.almanara.edms.finance.expensecategory.entity;

import java.math.BigDecimal;

import com.almanara.edms.common.entity.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * User-defined expense category. The table starts empty — each tenant
 * populates it with the categories that match their business
 * (Shipping, Customs, Container Rental, Salaries, Utilities, etc.).
 *
 * References from `expenses.category_id`. Historical expense rows
 * snapshot the category name at time of creation, so renaming a
 * category does not silently change what old expenses say.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "expense_categories")
public class ExpenseCategory extends BaseEntity {

    @Column(name = "code", nullable = false, unique = true, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "description", length = 500)
    private String description;

    /**
     * Optional accounting hint. When set, new expenses of this category
     * prefill the VAT rate field. Null means the user always enters it.
     * No tax engine — this is a default, not a calculation.
     */
    @Column(name = "default_vat_rate", precision = 5, scale = 2)
    private BigDecimal defaultVatRate;

    /** Display ordering in dropdowns. Lower number appears first. */
    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder = 0;
}