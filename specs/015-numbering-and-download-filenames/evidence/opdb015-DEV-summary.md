# OPDB-015 read-only audit of the DEV database (2026-10-27): summary

**Scope: DEV only.** This summarizes one read-only run of
[opdb015-readonly.sql](opdb015-readonly.sql) against the DEV database. It does not establish production
readiness, and it says nothing about any other database.

## Raw audit

- File: `opdb015-DEV-20261027T1442Z.txt`, 5,521 bytes, SHA-256
  `2eaeda47e60ab07354824c794dbb4bc027c0d6ebe00fe0c52fbb316f891656d3`.
- It contains operational DEV values (numbering configuration, type codes, prefixes, sequence counters, document
  counts, database details and Flyway checksums), so it is not committed. It is retained locally as an untracked file
  in this directory and preserved outside Git as a byte-identical copy.
- This summary repeats none of those values.

## Safeguards shown in the raw audit

- `default_transaction_read_only` was `on` before the transaction and `transaction_read_only` was `on` inside it.
- The checks ran inside `BEGIN` … `ROLLBACK`.
- `current_database()` reported the DEV database; the server is not a standby.
- The completion marker (`OPDB-015 finished: read-only transaction, rolled back, no other command run`) is present.

## Outcomes (VERIFIED for the DEV database only)

- Flyway history (F1-F5): the highest successful version is 32; there is no row for version 33 or above, no failed
  row and no row without a numeric version.
- Objects (O1-O3): no V34 objects, no `bulk_generation_*` tables, and
  `generated_documents_document_number_key UNIQUE (document_number)` is present.
- Numbering (N1-N4): every configuration is listed in the raw audit (U1). At least one configuration has issued
  numbers and the others are unissued. No configurations share a stem, no prefix or suffix has surrounding blanks,
  and no COMPACT stems overlap.
- Registered numbers (R2): none are outside the new manual-number rule.

## Limitations

- **N5, N5b and R1 were not exercised.** No DASHED code list was supplied (none is approved, D15-07), so the run used
  an empty `codes` value: N5 and R1 returned 0 rows by construction. N5b did not run at all: it runs only when the
  V34 `number_format` column exists, which it does not on this database. The 0-row results do not show that no
  conflict exists. **U11 stays open.**
- No before/after fingerprint was taken; only one session was authorized.
- No other database was checked. The owner's 2026-10-21 statement that no production, staging or UAT database exists
  was not re-checked.
- Session settings (timeouts, `ON_ERROR_STOP`, psql exit status, container handling) are recorded in plan §3, not in
  the raw audit.
