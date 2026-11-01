package com.almanara.edms.shipment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/**
 * A Government File storage object that may have to be deleted (V36, V38). A purge writes one in the transaction that
 * removes the file row; an upload writes one ({@link Reason#UPLOAD_INTENT}) before it writes the object and removes it
 * in the transaction that commits the file row. Whatever is left is worked off by the cleanup worker: claimed in a
 * short transaction ({@link #claimToken}, {@link #nextAttemptAt} as the claim lease), the store called without a
 * transaction, the result recorded under the same claim. An object an upload may have written is deleted, then
 * checked again after a delay ({@link #deletedAt}) and deleted again if a late write brought it back
 * ({@link #lateObjects}).
 */
@Entity
@Table(name = "government_file_storage_cleanups")
@Getter
@Setter
@NoArgsConstructor
public class GovernmentFileStorageCleanup {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "storage_key", nullable = false, length = 500)
    private String storageKey;

    @Column(name = "government_file_id")
    private UUID governmentFileId;

    @Column(name = "shipment_id")
    private UUID shipmentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false, length = 30)
    private Reason reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", length = 30)
    private Outcome outcome;

    @Column(name = "attempts", nullable = false)
    private int attempts = 0;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "last_attempt_at")
    private Instant lastAttemptAt;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    /** Set while a worker holds the claim; the result of an attempt is only recorded under the same token. */
    @Column(name = "claim_token")
    private UUID claimToken;

    /** When the store last confirmed a delete; for upload objects, the start of the verification delay. */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** How often the object was found again after a confirmed delete (a late write) and deleted again. */
    @Column(name = "late_objects", nullable = false)
    private int lateObjects = 0;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * UPLOAD_INTENT: written before an upload's object write (V38). UPLOAD_ROLLED_BACK and UPLOAD_OUTCOME_UNKNOWN were
     * written after the fact by the V36 design and are still worked off, like an intent.
     */
    public enum Reason {
        GOVERNMENT_FILE_PURGE, SHIPMENT_PURGE, UPLOAD_ROLLED_BACK, UPLOAD_OUTCOME_UNKNOWN, UPLOAD_INTENT;

        /** An object an upload wrote, or may still have been writing: deleted, then verified gone after a delay. */
        public boolean isUpload() {
            return this == UPLOAD_ROLLED_BACK || this == UPLOAD_OUTCOME_UNKNOWN || this == UPLOAD_INTENT;
        }
    }

    /** PENDING: not attempted yet; FAILED: the last attempt failed and is retried; COMPLETED: nothing left to do. */
    public enum Status {
        PENDING, FAILED, COMPLETED
    }

    /** DELETED: the store confirmed the delete; STILL_REFERENCED: a government file uses the object, kept. */
    public enum Outcome {
        DELETED, STILL_REFERENCED
    }
}
