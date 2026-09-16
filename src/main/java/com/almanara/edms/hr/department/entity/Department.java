package com.almanara.edms.hr.department.entity;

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
@Table(name = "departments")
public class Department extends BaseEntity {

    @Column(name = "code", nullable = false, unique = true, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "description", length = 500)
    private String description;

    /**
     * Department head. Raw UUID (not @ManyToOne) to keep the entity
     * graph free of a cyclic Employee↔Department dependency.
     */
    @Column(name = "manager_id")
    private java.util.UUID managerId;
}