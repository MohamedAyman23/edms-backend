package com.almanara.edms.port.entity;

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
@Table(name = "ports")
public class Port extends BaseEntity {

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "country", length = 100)
    private String country;

    @Column(name = "unlocode", nullable = false, unique = true, length = 10)
    private String unlocode;

    @Column(name = "port_type", nullable = false, length = 10)
    private String portType;
}
