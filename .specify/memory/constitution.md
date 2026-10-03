# Almanara EDMS Constitution

Stable engineering invariants. Feature-specific design belongs in `specs/`; agent working rules in `CLAUDE.md`.

## Core Principles

### I. Modular Boundaries
- No new cross-module dependencies. Existing cycles and `common` → feature imports are debt: never deepen them.
- Feature-specific types do not belong in `common`.

### II. Data Integrity & Migrations
- Schema changes only through a new Flyway migration; an applied migration is never edited. Entities and
  migrations must match (`ddl-auto=validate`).
- Number a migration above every existing version, including untracked files, and call out deployment-order
  dependencies: a version below one already applied is silently skipped.
- Delete is soft and purge is hard; referenced master data is never removed; queries and counts respect
  soft-delete semantics deliberately.
- Migrations preserve business data. Issued document and number sequences never repeat.

### III. Security & Secrets
- Every endpoint requires appropriate authorization; user-owned data also requires ownership checks.
- No secrets or credential defaults in source or configuration. Configuration comes from the environment, and a
  missing secret fails startup.
- Audit logs never persist secrets.
- Expected application and authentication errors map to their proper 4xx status, never HTTP 500.
- Exposing a table or record source to document generation is a security decision; never expose security or user
  tables.
- No speculative tenancy. Do not add tenant assumptions; keep cache keys, storage keys and queries centrally
  constructed so scoping can be added later.

### IV. Time, Concurrency & Counters
- Time-dependent logic uses an injected `Clock`, never the server default time zone.
- Counters that need uniqueness or ordering are updated atomically in one statement, never read-modify-write.
  Check-then-act paths that must happen once are serialized.

### V. Document Engine Safety
Generation, templates, numbering and signatures are high-risk; changes there get extra scrutiny.
- Generation status changes follow the defined allowed transitions.
- Renderers are two-pass: expand repeating blocks first, then fill using the coordinates recorded during
  expansion, never recomputed from template metadata.
- Excel formulas are copied and shifted with POI's parser and shifter, never by regex or heuristics; block
  aggregates use explicit formula tokens.
- External processes (LibreOffice) have enforced timeouts and never block on their output.

### VI. Testing & Verification
- Every defect fix has regression coverage that would have failed before the fix.
- Document-engine changes add focused tests that build the template in memory and cover multiple blocks,
  multi-row blocks and zero records.
- Prefer plain unit tests. Use Testcontainers where behavior depends on a real database or database-specific SQL.
- Tests protect behavior; the order in which tests and code are written is not prescribed.
- A skipped test is not a pass. Report skips and unverified areas explicitly.

### VII. Minimal Change
- Fix the root cause with the smallest change; no unrelated refactoring and no speculative architecture.

## Governance
This constitution wins over feature specs. Amend it through `/speckit-constitution` and bump the version.

**Version**: 1.0.0 | **Ratified**: 2026-10-03 | **Last Amended**: 2026-10-03
