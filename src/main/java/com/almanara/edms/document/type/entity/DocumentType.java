package com.almanara.edms.document.type.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.document.template.entity.Template;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "document_types")
public class DocumentType extends BaseEntity {

    @Column(name = "code", nullable = false, unique = true, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "description", length = 300)
    private String description;

    // Numbering lives only in NumberingConfiguration (spec 010 D3). The numbering_* and reset_policy columns that
    // V22 added to document_types are deliberately not mapped; a later, gated migration removes them.

    /** Template used first when generating a document of this type (must belong to this type). */
    // Not serialised: the audit trail snapshots entities outside a session, where a lazy proxy can't be read.
    @com.fasterxml.jackson.annotation.JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "default_template_id")
    private Template defaultTemplate;

    /**
     * Part of the set a shipment's bulk document generation falls back to (spec 011 DEF). Server-owned: it is
     * changed only through {@code PUT /document-types/shipment-defaults}, never by the type's own request.
     */
    @Column(name = "shipment_default", nullable = false)
    private boolean shipmentDefault = false;
}