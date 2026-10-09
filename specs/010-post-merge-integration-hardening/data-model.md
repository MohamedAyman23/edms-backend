# Data Model: Post-Merge Integration Hardening

Current schema facts are VERIFIED from the migration files on `main` (V1–V23). Target states are proposals pending
the decisions named.

## numbering_configurations (canonical)
- One row per document type (`uk_numbering_config_doc_type`); scheme (prefix, suffix, padding, sequence_start,
  reset_policy) and counter (`current_sequence`, `current_period`). Allocation: one atomic `UPDATE … RETURNING`.
- Target: unchanged schema; add the issued-series guard and the 50-character length check in code (FR-005).

## document_types
- V22 added `numbering_prefix`, `numbering_suffix`, `numbering_padding` (NOT NULL, default 6),
  `numbering_sequence_start` (NOT NULL, default 1), `reset_policy` (NOT NULL, default `NEVER`),
  `default_template_id` (FK templates, ON DELETE SET NULL) and checks `chk_document_types_reset_policy`,
  `chk_document_types_numbering_padding`, `chk_document_types_numbering_start`.
- Target: the entity stops mapping the numbering columns (D3 = pass-through API backed by
  `numbering_configurations`); a later migration drops them only after R1 and an approved reconciliation rule
  (FR-003, FR-004). `default_template_id` stays (D4). V22 itself is never edited.

## generated_documents
- V20: `synced`, `data_snapshot`. V21: `shipment_id` (FK shipments, ON DELETE SET NULL), authoritative per spec 009
  FR-013.

## shipment_documents
- Legacy join table, kept unchanged; removal only through spec 009 T047's gate.

## flyway_schema_history (per database)
- Local dev: V1–V17. Every other database: unknown (R1).
