package com.almanara.edms.document.template.entity;

import java.time.Instant;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.document.signature.entity.Signature;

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
@Table(name = "template_versions")
public class TemplateVersion extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_id", nullable = false)
    private Template template;

    @Column(name = "version_number", nullable = false)
    private Integer versionNumber;

    @Column(name = "status", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private Status status = Status.DRAFT;

    @Column(name = "source_type", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private SourceType sourceType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "definition", columnDefinition = "jsonb")
    private String definition;

    @Column(name = "storage_key", length = 500)
    private String storageKey;

    @Column(name = "original_storage_key", length = 500)
    private String originalStorageKey;

    @Column(name = "published_at")
    private Instant publishedAt;

    /**
     * Optional signature to stamp on documents generated from this version.
     * Nullable — a template version with no signature simply doesn't stamp
     * anything, even if the user selected a signature at generation time.
     * The FK is ON DELETE SET NULL (see V6 migration), so purging a
     * signature doesn't break templates — it just clears the reference.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "signature_id")
    private Signature signature;

    public enum Status {
        DRAFT, PUBLISHED
    }

    public enum SourceType {
        DESIGNER,
        UPLOADED_EXCEL,
        UPLOADED_WORD,
        UPLOADED_PDF
    }
}