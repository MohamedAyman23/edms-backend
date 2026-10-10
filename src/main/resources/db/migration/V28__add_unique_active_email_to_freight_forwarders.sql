-- BR-039: at most one ACTIVE freight forwarder per e-mail. Exact string match, as the service check does it. NULL, empty and
-- blank e-mails are not constrained (the service skips them: Java String.isBlank(), i.e. only Character.isWhitespace
-- code points: U+0009-000D, U+001C-0020, U+1680, U+2000-2006, U+2008-200A, U+2028, U+2029, U+205F, U+3000; the
-- non-breaking spaces U+00A0, U+2007 and U+202F are NOT blank). Stored values are never trimmed or normalised.
-- Inactive rows may repeat an e-mail. Additive only. The statement fails if the table already holds active
-- duplicates: they must be resolved by a person first, this migration never changes or deletes rows.
CREATE UNIQUE INDEX uk_freight_forwarders_email_active
    ON edms.freight_forwarders (email)
    WHERE is_active = TRUE AND email IS NOT NULL
      AND email !~ '^[\u0009-\u000D\u001C-\u0020\u1680\u2000-\u2006\u2008-\u200A\u2028\u2029\u205F\u3000]*$';
