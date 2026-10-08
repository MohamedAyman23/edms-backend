package com.almanara.edms.email.message.entity;

import java.util.UUID;

import com.almanara.edms.common.entity.BaseEntity;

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

/**
 * A metadata snapshot of one attached file taken when the email was queued (never the bytes). The worker sends only
 * a file that still matches it, and records the SHA-256 of the bytes it sent.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "email_attachments")
public class EmailAttachment extends BaseEntity {

    public enum SourceType {
        DOCUMENT
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "email_id", nullable = false)
    private EmailMessage email;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false, length = 20)
    private SourceType sourceType;

    @Column(name = "document_id")
    private UUID documentId;

    @Column(name = "document_version", length = 20)
    private String documentVersion;

    @Column(name = "storage_key", nullable = false, length = 500)
    private String storageKey;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "mime_type", length = 100)
    private String mimeType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "sha256", length = 64)
    private String sha256;
}
