package com.almanara.edms.document.generated.entity;

/**
 * Tracks the state of the async file-generation pipeline for a
 * GeneratedDocument. Deliberately separate from
 * {@link GeneratedDocument.DocumentStatus}: that enum is the
 * business approval workflow (DRAFT → PENDING_APPROVAL → ... → ARCHIVED),
 * while this one is purely "has the PDF/Excel file been produced yet".
 * A document can sit in DRAFT for days while its GenerationStatus moves
 * PENDING → QUEUED → GENERATING → COMPLETED within seconds.
 */
public enum GenerationStatus {
    /** No generation has ever been requested for this document. */
    PENDING,
    /** Generation requested; outbox row written, awaiting publish/consume. */
    QUEUED,
    /** A worker has picked up the message and is actively generating. */
    GENERATING,
    /** File generated and uploaded successfully. */
    COMPLETED,
    /** Permanently failed (business error) or exhausted all retry attempts. */
    FAILED
}