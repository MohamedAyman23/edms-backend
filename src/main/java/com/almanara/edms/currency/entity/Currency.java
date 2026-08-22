package com.almanara.edms.currency.entity;

import com.almanara.edms.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.math.BigDecimal;

/**
 * Entity representing a currency.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "currencies")
public class Currency extends BaseEntity {

    /**
     * ISO currency code (e.g., "USD", "EGP").
     */
    @Column(name = "code", nullable = false, unique = true, length = 3)
    private String code;

    /**
     * Full name of the currency (e.g., "US Dollar").
     */
    @Column(name = "name", nullable = false, length = 100)
    private String name;

    /**
     * Exchange rate relative to the base currency (optional).
     */
    @Column(name = "exchange_rate")
    private BigDecimal exchangeRate;
}