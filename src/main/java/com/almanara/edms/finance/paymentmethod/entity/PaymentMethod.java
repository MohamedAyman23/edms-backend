package com.almanara.edms.finance.paymentmethod.entity;

import com.almanara.edms.common.entity.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * User-defined payment method. The table starts empty — each tenant
 * populates it with the methods that match their business (Bank
 * Transfer, Letter of Credit, Cheque, Cash, Wire, etc.).
 *
 * Referenced from `payments.payment_method_id` and
 * `expenses.payment_method_id`.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "payment_methods")
public class PaymentMethod extends BaseEntity {

    @Column(name = "code", nullable = false, unique = true, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "description", length = 500)
    private String description;

    /**
     * When true, the payments/expenses form shows a required Reference
     * Number field (Bank Transfer needs a transfer ref; Cash does not).
     */
    @Column(name = "requires_reference", nullable = false)
    private boolean requiresReference = false;

    /** Display ordering in dropdowns. Lower number appears first. */
    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder = 0;
}