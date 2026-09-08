package com.almanara.edms.document.template.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.document.type.entity.DocumentType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "templates")
public class Template extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "document_type_id", nullable = false)
    private DocumentType documentType;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "format", nullable = false, length = 10)
    private String format; // PDF | EXCEL

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "published_version_id")
    private TemplateVersion publishedVersion;
}