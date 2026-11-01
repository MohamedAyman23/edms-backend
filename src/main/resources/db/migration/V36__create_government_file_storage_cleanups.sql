-- ============================================================
-- V36__create_government_file_storage_cleanups.sql
--
-- Durable deletion of Government File storage objects (owner
-- decision 2026-10-31). A purge records one row per object in the
-- same transaction that deletes the file rows, so a rollback leaves
-- both the rows and the objects, and a commit always leaves a record
-- of every object still to delete. The object is deleted after the
-- commit and retried until it is gone; a row is only COMPLETED when
-- the store confirmed the delete, or when the object turned out to
-- be still referenced by a government file (an upload whose outcome
-- was unknown and did commit).
--
-- No foreign keys: the file and shipment rows are gone by design.
-- ============================================================

SET search_path TO edms;

CREATE TABLE government_file_storage_cleanups (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    storage_key VARCHAR(500) NOT NULL,
    government_file_id UUID,
    shipment_id UUID,
    reason VARCHAR(30) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    outcome VARCHAR(30),
    attempts INT NOT NULL DEFAULT 0,
    last_error VARCHAR(1000),
    last_attempt_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_gf_cleanups_status CHECK (status IN ('PENDING', 'FAILED', 'COMPLETED')),
    CONSTRAINT ck_gf_cleanups_reason CHECK (reason IN ('GOVERNMENT_FILE_PURGE', 'SHIPMENT_PURGE', 'UPLOAD_ROLLED_BACK',
                                                       'UPLOAD_OUTCOME_UNKNOWN')),
    CONSTRAINT ck_gf_cleanups_outcome CHECK (outcome IS NULL OR outcome IN ('DELETED', 'STILL_REFERENCED')),
    CONSTRAINT ck_gf_cleanups_completed CHECK ((status = 'COMPLETED') = (outcome IS NOT NULL AND completed_at IS NOT NULL))
);

-- The retry job reads the open rows that are due.
CREATE INDEX idx_gf_cleanups_open_due ON government_file_storage_cleanups (next_attempt_at)
    WHERE status <> 'COMPLETED';

-- A cleanup checks whether any government file still references its object.
CREATE INDEX idx_gov_files_storage_key ON government_files (storage_key);
