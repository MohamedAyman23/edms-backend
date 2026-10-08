package com.almanara.edms.document.type.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration.ResetPolicy;
import com.almanara.edms.document.template.entity.Template;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

    // ----- Numbering scheme: the source of truth for how this type's documents are numbered -----

    /** Null while the type has no numbering scheme (and so cannot auto-number documents). */
    @Column(name = "numbering_prefix", length = 10)
    private String numberingPrefix;

    @Column(name = "numbering_suffix", length = 10)
    private String numberingSuffix;

    @Column(name = "numbering_padding", nullable = false)
    private Integer numberingPadding = 6;

    @Column(name = "numbering_sequence_start", nullable = false)
    private Long numberingSequenceStart = 1L;

    @Column(name = "reset_policy", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private ResetPolicy resetPolicy = ResetPolicy.NEVER;

    /** Template used first when generating a document of this type (must belong to this type). */
    // Not serialised: the audit trail snapshots entities outside a session, where a lazy proxy can't be read.
    @com.fasterxml.jackson.annotation.JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "default_template_id")
    private Template defaultTemplate;

    public boolean hasNumberingScheme() {
        return numberingPrefix != null && !numberingPrefix.isBlank();
    }
}