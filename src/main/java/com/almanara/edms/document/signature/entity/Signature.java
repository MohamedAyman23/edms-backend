package com.almanara.edms.document.signature.entity;

import com.almanara.edms.common.entity.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A signature image owned by a single user. Supports both the "Upload Image"
 * and "Draw Signature" UI tabs — both produce a PNG/JPEG upload. Scoped by
 * {@code ownerUsername} (populated from the JWT principal at creation time),
 * not by a foreign key to the users table, so that a user can create/see
 * only their own signatures without a join.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "signatures")
public class Signature extends BaseEntity {

    @Column(name = "label", nullable = false, length = 100)
    private String label;

    /** R2 storage key of the signature image (PNG/JPEG). */
    @Column(name = "storage_key", nullable = false, length = 500)
    private String storageKey;

    @Column(name = "mime_type", length = 50)
    private String mimeType;

    @Column(name = "file_size")
    private Long fileSize;

    /**
     * Marks this signature as the owner's default. A partial unique index
     * in the DB enforces at most one default per active owner.
     */
    @Column(name = "is_default", nullable = false)
    private boolean defaultSignature = false;

    /** Owner's username (lowercase) — the authenticated principal at creation. */
    @Column(name = "owner_username", nullable = false, length = 100)
    private String ownerUsername;
}