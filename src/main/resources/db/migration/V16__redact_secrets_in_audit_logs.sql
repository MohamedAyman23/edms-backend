-- ============================================================
-- V16__redact_secrets_in_audit_logs.sql
--
-- AUTH-01: audit_logs.old_value / new_value used to hold the full
-- serialized request or entity, including user passwords (plaintext
-- in UserRequest) and password hashes (User.passwordHash).
-- AuditLogService now redacts these keys when writing; this removes
-- what was already stored.
--
-- Only the VALUE of a matching "key": "string" pair is replaced by
-- "[REDACTED]". Every other byte of the row is left untouched, and the
-- text is never cast to jsonb, so rows that are not valid JSON cannot
-- make the migration fail. Keep the key list in sync with
-- AuditLogService.SENSITIVE_KEYS.
--
-- This does NOT undo the exposure: passwords that were readable by
-- AUDIT_READ holders must still be rotated.
-- ============================================================

UPDATE audit_logs
SET old_value = regexp_replace(
        old_value,
        '("(?:password|newpassword|passwordhash|tokenhash|token|secret|secretkey|accesskey|clientsecret)"\s*:\s*)"(?:[^"\\]|\\.)*"',
        '\1"[REDACTED]"',
        'gi')
WHERE old_value ~* '"(?:password|newpassword|passwordhash|tokenhash|token|secret|secretkey|accesskey|clientsecret)"\s*:\s*"';

UPDATE audit_logs
SET new_value = regexp_replace(
        new_value,
        '("(?:password|newpassword|passwordhash|tokenhash|token|secret|secretkey|accesskey|clientsecret)"\s*:\s*)"(?:[^"\\]|\\.)*"',
        '\1"[REDACTED]"',
        'gi')
WHERE new_value ~* '"(?:password|newpassword|passwordhash|tokenhash|token|secret|secretkey|accesskey|clientsecret)"\s*:\s*"';
