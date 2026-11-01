-- ============================================================
-- V38__harden_government_file_storage_cleanups.sql
--
-- Government File storage cleanup hardening (owner approval
-- 2026-10-31; findings H1, M1, M2, L5, L6 of the release review).
--
-- * UPLOAD_INTENT: an upload records its storage key here, in a
--   transaction of its own, before it writes the object, and removes
--   the record in the transaction that commits the file row. A record
--   left behind (crash, timeout, rollback) is cleaned up after the
--   upload lease, when no write of that upload can still be in flight.
-- * claim_token: a worker claims a due cleanup in a short transaction
--   (token set, next_attempt_at moved to the end of the claim lease),
--   calls the store without holding a transaction or connection, and
--   records the result only under the same token.
-- * deleted_at, late_objects: an object an upload may have written is
--   deleted, then checked again after a delay and deleted again if a
--   late write brought it back; completed only once it is found gone.
-- * Retention deletes COMPLETED rows by completed_at (partial index).
-- ============================================================

SET search_path TO edms;

ALTER TABLE government_file_storage_cleanups
    ADD COLUMN claim_token UUID,
    ADD COLUMN deleted_at TIMESTAMPTZ,
    ADD COLUMN late_objects INT NOT NULL DEFAULT 0,
    DROP CONSTRAINT ck_gf_cleanups_reason,
    ADD CONSTRAINT ck_gf_cleanups_reason CHECK (reason IN ('GOVERNMENT_FILE_PURGE', 'SHIPMENT_PURGE',
                                                           'UPLOAD_ROLLED_BACK', 'UPLOAD_OUTCOME_UNKNOWN',
                                                           'UPLOAD_INTENT')),
    ADD CONSTRAINT ck_gf_cleanups_claim CHECK (claim_token IS NULL OR status <> 'COMPLETED'),
    ADD CONSTRAINT ck_gf_cleanups_late_objects CHECK (late_objects >= 0);

-- Retention and the "last completion" signal read COMPLETED rows by completion time.
CREATE INDEX idx_gf_cleanups_completed_at ON government_file_storage_cleanups (completed_at)
    WHERE status = 'COMPLETED';
