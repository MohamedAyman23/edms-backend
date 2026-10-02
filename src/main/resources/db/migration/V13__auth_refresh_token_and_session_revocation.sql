-- Rename to the next free Flyway version, e.g. V42__auth_refresh_tokens_and_session_revocation.sql
-- Assumes schema "edms", table edms.users and edms.password_reset_tokens (adjust names if yours differ).

-- 1) "Revoke everything issued before this instant" marker per user (kills live access JWTs)
ALTER TABLE edms.users ADD COLUMN IF NOT EXISTS tokens_valid_after TIMESTAMPTZ;

-- 2) Opaque, hashed, rotating refresh tokens grouped in families
CREATE TABLE edms.refresh_tokens (
    id                UUID PRIMARY KEY,
    user_id           UUID         NOT NULL REFERENCES edms.users (id) ON DELETE CASCADE,
    family_id         UUID         NOT NULL,
    token_hash        VARCHAR(64)  NOT NULL UNIQUE,   -- SHA-256 hex; raw token is never stored
    created_at        TIMESTAMPTZ  NOT NULL,
    expires_at        TIMESTAMPTZ  NOT NULL,          -- idle expiry
    family_expires_at TIMESTAMPTZ  NOT NULL,          -- absolute session cap
    rotated_at        TIMESTAMPTZ,                    -- set when exchanged for a new token
    revoked_at        TIMESTAMPTZ,                    -- logout / reuse detection / user disabled
    user_agent        VARCHAR(255),
    ip_address        VARCHAR(45)
);
CREATE INDEX idx_refresh_tokens_user    ON edms.refresh_tokens (user_id);
CREATE INDEX idx_refresh_tokens_family  ON edms.refresh_tokens (family_id);
CREATE INDEX idx_refresh_tokens_expires ON edms.refresh_tokens (expires_at);

-- 3) Password-reset tokens: store hashes only. Existing rows hold raw tokens -> retire them.
ALTER TABLE edms.password_reset_tokens RENAME COLUMN token TO token_hash;
UPDATE edms.password_reset_tokens SET used = TRUE;