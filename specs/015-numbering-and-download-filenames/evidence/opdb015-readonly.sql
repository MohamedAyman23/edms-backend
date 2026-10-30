-- OPDB-015 (Spec 015): pre-deployment database audit. READ ONLY. Proposed, not yet approved or run.
-- Modelled on specs/011-shipment-document-auto-generation/opdb1/opdb1-readonly.sql.
-- Run with psql only (never the application, never Flyway). One READ ONLY transaction, ended by ROLLBACK; the session
-- is also forced read-only by PGOPTIONS. Plain SELECTs only (ACCESS SHARE); timeouts come from PGOPTIONS.
-- Required psql variables (-v): env_label, operator, codes (comma-separated proposed DASHED codes, e.g. PI,CI,PL,COO,SI).
\set ON_ERROR_STOP on
\pset pager off
\pset null '(null)'
\if :{?codes}
\else
\echo 'codes variable missing: STOP. Pass -v codes=<comma-separated proposed DASHED codes>; nothing was queried.'
\quit
\endif
\echo 'OPDB-015 environment:' :'env_label' ' operator:' :'operator' ' proposed codes:' :'codes'
SHOW default_transaction_read_only;
SHOW server_version;

BEGIN TRANSACTION READ ONLY;
SHOW transaction_read_only;
SELECT current_database() AS db, current_user AS role, pg_is_in_recovery() AS standby, now() AS checked_at;

SELECT to_regclass('edms.flyway_schema_history') IS NOT NULL AS has_history,
       to_regclass('edms.numbering_configurations') IS NOT NULL AS has_numbering \gset
\echo 'S0 has_history:' :has_history ' has_numbering:' :has_numbering

-- ---------------------------------------------------------------- U12: Flyway state
\if :has_history
\echo '--- F1 history rows for versions >= 29 (V29-V32 checksums: compare with Spec 011 operator-handoff-db-status.md)'
SELECT installed_rank, version, description, type, script, checksum, success, installed_on
  FROM edms.flyway_schema_history
 WHERE version ~ '^[0-9]+(\.[0-9]+)*$' AND string_to_array(version, '.')::int[] >= ARRAY[29]
 ORDER BY installed_rank;
\echo '--- F2 highest successful numeric version (expected {32})'
SELECT max(string_to_array(version, '.')::int[]) AS max_success_version
  FROM edms.flyway_schema_history WHERE success AND version ~ '^[0-9]+(\.[0-9]+)*$';
\echo '--- F3 rows for version 33 or above, any state (expected: 0 rows)'
SELECT installed_rank, version, script, checksum, success, installed_on
  FROM edms.flyway_schema_history
 WHERE version ~ '^[0-9]+(\.[0-9]+)*$' AND string_to_array(version, '.')::int[] >= ARRAY[33]
 ORDER BY installed_rank;
\echo '--- F4 failed rows (expected 0)'
SELECT count(*) AS failed_rows FROM edms.flyway_schema_history WHERE NOT success;
\echo '--- F5 rows without a numeric version: repeatable or baseline markers (expected: 0 rows)'
SELECT installed_rank, version, type, script, success
  FROM edms.flyway_schema_history WHERE (version IS NULL OR version !~ '^[0-9]+(\.[0-9]+)*$') AND type <> 'SCHEMA'
 ORDER BY installed_rank;
\else
\echo 'F: no edms.flyway_schema_history: STOP. The database was never migrated; return this output.'
\endif

-- ---------------------------------------------------------------- Objects V33/V34 would create, and the 409 constraint
SELECT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = 'edms'
                  AND table_name = 'numbering_configurations' AND column_name = 'number_format') AS has_number_format,
       EXISTS (SELECT 1 FROM pg_constraint c JOIN pg_namespace n ON n.oid = c.connamespace
                WHERE n.nspname = 'edms' AND c.conname = 'chk_numbering_number_format') AS has_format_check,
       to_regclass('edms.uk_numbering_dashed_code') IS NOT NULL AS has_dashed_index \gset
\echo 'O1 V34 objects (expected all false): number_format' :has_number_format ' check' :has_format_check ' index' :has_dashed_index
\echo '--- O2 V33 objects, bulk_generation_* tables (expected: 0 rows)'
SELECT table_name FROM information_schema.tables
 WHERE table_schema = 'edms' AND table_name LIKE 'bulk\_generation\_%' ORDER BY 1;
\echo '--- O3 unique constraints of generated_documents (expected: generated_documents_document_number_key UNIQUE (document_number))'
SELECT c.conname, pg_get_constraintdef(c.oid) AS definition
  FROM pg_constraint c
 WHERE c.conrelid = to_regclass('edms.generated_documents') AND c.contype = 'u' ORDER BY 1;

-- ---------------------------------------------------------------- U1/U2/U11: numbering configurations
\if :has_numbering
\echo '--- N1 every numbering configuration, active and deactivated (U1: issued series)'
SELECT dt.code AS type_code, dt.is_active AS type_active, nc.is_active AS config_active,
       nc.prefix, nc.suffix, nc.padding, nc.reset_policy, nc.sequence_start, nc.current_sequence, nc.current_period,
       (nc.current_sequence > 0 OR nc.current_period IS NOT NULL) AS issued,
       (SELECT count(*) FROM edms.generated_documents gd WHERE gd.document_type_id = dt.id) AS documents,
       length(nc.prefix) + coalesce(length(nc.suffix), 0) + 6 + nc.padding AS compact_max_length
  FROM edms.numbering_configurations nc JOIN edms.document_types dt ON dt.id = nc.document_type_id
 ORDER BY dt.code;
\if :has_number_format
\echo '--- N1b number formats (V34 column already present)'
SELECT number_format, count(*) FROM edms.numbering_configurations GROUP BY 1 ORDER BY 1;
\endif

\echo '--- N2 configurations sharing a stem, case-insensitive (U2; expected: 0 rows)'
SELECT upper(nc.prefix || coalesce(nullif(btrim(nc.suffix), ''), '')) AS stem_upper, count(*) AS configurations,
       string_agg(dt.code, ', ' ORDER BY dt.code) AS type_codes
  FROM edms.numbering_configurations nc JOIN edms.document_types dt ON dt.id = nc.document_type_id
 GROUP BY 1 HAVING count(*) > 1 ORDER BY 1;

\echo '--- N3 prefix or suffix with surrounding blanks (expected: 0 rows; Spec 015 trims input, so re-sending these values reads as a scheme change)'
SELECT dt.code AS type_code, '[' || nc.prefix || ']' AS prefix, '[' || coalesce(nc.suffix, '') || ']' AS suffix,
       (nc.current_sequence > 0 OR nc.current_period IS NOT NULL) AS issued
  FROM edms.numbering_configurations nc JOIN edms.document_types dt ON dt.id = nc.document_type_id
 WHERE nc.prefix <> btrim(nc.prefix) OR nc.suffix <> btrim(nc.suffix) ORDER BY 1;

\echo '--- N4 COMPACT stems that can produce each other''s numbers (decisions section 4, out of scope; informational)'
WITH s AS (SELECT dt.code AS type_code, upper(nc.prefix || coalesce(nullif(btrim(nc.suffix), ''), '')) AS stem
             FROM edms.numbering_configurations nc JOIN edms.document_types dt ON dt.id = nc.document_type_id)
SELECT a.type_code, a.stem, b.type_code AS other_type_code, b.stem AS other_stem
  FROM s a JOIN s b ON a.type_code <> b.type_code AND length(b.stem) > length(a.stem)
       AND left(b.stem, length(a.stem)) = a.stem AND substr(b.stem, length(a.stem) + 1) ~ '^[0-9]+$'
 ORDER BY 1, 3;

\echo '--- N5 proposed DASHED codes against every existing configuration (U11; FR-N05 code rule, FR-N10 overlap rule)'
WITH k AS (SELECT DISTINCT btrim(c) AS code FROM unnest(string_to_array(:'codes', ',')) AS c WHERE btrim(c) <> ''),
s AS (SELECT dt.code AS type_code, nc.prefix, nc.suffix, nc.is_active,
             (nc.current_sequence > 0 OR nc.current_period IS NOT NULL) AS issued,
             upper(nc.prefix || coalesce(nullif(btrim(nc.suffix), ''), '')) AS stem
        FROM edms.numbering_configurations nc JOIN edms.document_types dt ON dt.id = nc.document_type_id),
m AS (SELECT k.code, k.code ~ '^[A-Z][A-Z0-9]{1,9}$' AS valid_code, s.*,
             CASE WHEN s.stem IS NULL OR s.stem = upper(k.code) THEN NULL
                  ELSE substr(s.stem, length(k.code) + 2) END AS rest
        FROM k LEFT JOIN s ON s.stem = upper(k.code) OR left(s.stem, length(k.code) + 1) = upper(k.code) || '-')
SELECT code, valid_code, type_code, prefix, suffix, is_active, issued,
       CASE WHEN type_code IS NULL THEN 'no existing configuration relates to this code'
            WHEN stem = upper(code) THEN 'same text as an existing COMPACT stem: allowed, cannot collide'
            ELSE 'COMPACT stem ' || stem || ' starts with ' || upper(code) || '-' END AS relation,
       coalesce(rest ~ '^[0-9]*$', false) AS refused_if_never,
       coalesce(rest ~ '^[0-9]{4}-[0-9]*$', false) AS refused_if_yearly,
       coalesce(rest ~ '^[0-9]{4}(0[1-9]|1[0-2])-[0-9]*$', false) AS refused_if_monthly
  FROM m ORDER BY code, type_code;
\if :has_number_format
\echo '--- N5b proposed codes already used by a DASHED configuration (V34 already applied; refused if any row)'
WITH k AS (SELECT DISTINCT btrim(c) AS code FROM unnest(string_to_array(:'codes', ',')) AS c WHERE btrim(c) <> '')
SELECT k.code, dt.code AS type_code, nc.prefix, nc.is_active
  FROM k JOIN edms.numbering_configurations nc ON nc.number_format = 'DASHED' AND upper(nc.prefix) = upper(k.code)
  JOIN edms.document_types dt ON dt.id = nc.document_type_id ORDER BY 1, 2;
\endif

-- ---------------------------------------------------------------- Registered numbers (inside the has_numbering guard)
\echo '--- R1 registered numbers already in a proposed DASHED shape (allocation would skip them; informational)'
WITH k AS (SELECT DISTINCT btrim(c) AS code FROM unnest(string_to_array(:'codes', ',')) AS c
            WHERE btrim(c) ~ '^[A-Z][A-Z0-9]{1,9}$')
SELECT k.code, count(gd.id) AS registered, min(gd.document_number) AS first, max(gd.document_number) AS last
  FROM k LEFT JOIN edms.generated_documents gd
       ON gd.document_number ~ ('^' || k.code || '-([0-9]{4}([0-9]{2})?-)?[0-9]+$')
 GROUP BY k.code ORDER BY 1;
\echo '--- R2 registered numbers outside the new manual-number rule (U3 indicator; Spec 015 would refuse such input with 400)'
SELECT count(*) AS total,
       count(*) FILTER (WHERE document_number !~ '^[A-Za-z0-9][A-Za-z0-9._/-]{0,49}$') AS outside_manual_rule
  FROM edms.generated_documents;
SELECT document_number FROM edms.generated_documents
 WHERE document_number !~ '^[A-Za-z0-9][A-Za-z0-9._/-]{0,49}$' ORDER BY 1 LIMIT 20;
\endif

ROLLBACK;
\echo 'OPDB-015 finished: read-only transaction, rolled back, no other command run'
