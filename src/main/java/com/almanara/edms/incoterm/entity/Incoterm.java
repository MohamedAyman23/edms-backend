package com.almanara.edms.incoterm.entity;

import com.almanara.edms.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Entity representing an Incoterm (International Commercial Term).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "incoterms")
public class Incoterm extends BaseEntity {

    /**
     * Incoterm code (e.g., "FOB", "CIF", "EXW").
     */
    @Column(name = "code", nullable = false, unique = true, length = 5)
    private String code;

    /**
     * Full name of the Incoterm (e.g., "Free On Board").
     */
    @Column(name = "name", nullable = false, length = 150)
    private String name;
}