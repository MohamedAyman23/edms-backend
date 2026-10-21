package com.almanara.edms.document.generated.entity;

import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.document.template.entity.TemplateVersion;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.document.engine.dto.TableData;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.Map;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "generated_documents")
public class GeneratedDocument extends BaseEntity {

    @Column(name = "document_number", nullable = false, unique = true, length = 50)
    private String documentNumber;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "document_type_id", nullable = false)
    private DocumentType documentType;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_version_id")
    private TemplateVersion templateVersion;

    /** Parent shipment; synced documents resolve shipment data through it. Null for documents not tied to one. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shipment_id")
    private Shipment shipment;

    @Column(name = "status", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private DocumentStatus status = DocumentStatus.DRAFT;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "storage_key", nullable = false, length = 500)
    private String storageKey;

    @Column(name = "file_size")
    private Long fileSize;

    @Column(name = "mime_type", length = 100)
    private String mimeType;

    @Column(name = "document_version", nullable = false, length = 20)
    private String documentVersion = "V1.0";

    @Column(name = "generation_status", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private GenerationStatus generationStatus = GenerationStatus.PENDING;

    @Column(name = "generation_attempts", nullable = false)
    private int generationAttempts = 0;

    @Column(name = "generation_error", length = 1000)
    private String generationError;

    @Convert(converter = RuntimeValuesConverter.class)
    @Column(name = "runtime_values", columnDefinition = "TEXT")
    private Map<String, String> runtimeValues;

    /**
     * True while the document's data is read live from the records it selects.
     * Once false (one-way, see GeneratedDocumentService#unsync) the document
     * renders from {@link #dataSnapshot} instead.
     */
    @Column(name = "synced", nullable = false)
    private boolean synced = true;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "data_snapshot", columnDefinition = "jsonb")
    private List<TableData> dataSnapshot;

    /** True only for a document created by the bulk path. Server-owned: never set from a request or the mapper. */
    @Column(name = "bulk_generated", nullable = false)
    private boolean bulkGenerated = false;

    public enum DocumentStatus {
        DRAFT,
        PROCESSING,
        COMPLETED,
        PENDING_APPROVAL,
        APPROVED,
        ISSUED,
        CANCELLED,
        ARCHIVED,
        FAILED,
        SENT,
        PAID,
        REJECTED,
        REVOKED,
        EXPIRED,
        ON_HOLD
    }

    public void bumpMinorVersion() {
        if (documentVersion == null || documentVersion.isBlank()) {
            documentVersion = "V1.0";
            return;
        }
        String clean = documentVersion.replace("V", "").trim();
        String[] parts = clean.split("\\.");
        int major, minor;
        try {
            major = Integer.parseInt(parts[0]);
            minor = parts.length > 1 ? Integer.parseInt(parts[1]) + 1 : 1;
        } catch (NumberFormatException e) {
            major = 1;
            minor = 0;
        }
        documentVersion = "V" + major + "." + minor;
    }

    public void bumpMajorVersion() {
        if (documentVersion == null || documentVersion.isBlank()) {
            documentVersion = "V1.0";
            return;
        }
        String clean = documentVersion.replace("V", "").trim();
        String[] parts = clean.split("\\.");
        int major;
        try {
            major = Integer.parseInt(parts[0]) + 1;
        } catch (NumberFormatException e) {
            major = 1;
        }
        documentVersion = "V" + major + ".0";
    }
}