-- BR-021: PasswordResetToken extends BaseEntity, which maps created_by, updated_at and updated_by; the V1 table
-- never had them, so Hibernate schema validation failed and inserts referenced missing columns. Additive only.
ALTER TABLE edms.password_reset_tokens
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(100),
    ADD COLUMN IF NOT EXISTS updated_by VARCHAR(100);
