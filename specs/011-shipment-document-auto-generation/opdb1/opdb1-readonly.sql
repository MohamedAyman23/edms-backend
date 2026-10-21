-- OPDB-1 (Spec 011): operator-handoff-db-status.md sections A and B1-B7 as one script. READ ONLY.
-- Run with psql only (never the application, never Flyway): see opdb1/RUN-SHEET.md for the exact command.
-- Every statement runs inside one READ ONLY transaction that ends with ROLLBACK. The session is also forced
-- read-only by PGOPTIONS (RUN-SHEET.md), so a write would fail twice over. Nothing here takes a lock beyond the
-- ACCESS SHARE of a plain SELECT; lock_timeout/statement_timeout come from PGOPTIONS.
-- Required psql variables: env_label, operator (passed with -v; printed into the output, never used in SQL).
\set ON_ERROR_STOP on
\pset pager off
\pset null '(null)'
\echo 'OPDB-1 environment:' :'env_label' ' operator:' :'operator'
SHOW default_transaction_read_only;
SHOW server_version;

BEGIN TRANSACTION READ ONLY;
SHOW transaction_read_only;
SELECT current_database() AS db, now() AS checked_at;

-- ---------------------------------------------------------------- A: Flyway state (V29-V33) and V31 column
SELECT to_regclass('edms.flyway_schema_history') IS NOT NULL AS has_history \gset
\echo 'A has_history:' :has_history
\if :has_history
\echo '--- A1 rows for versions >= 29 (compare checksums with operator-handoff-db-status.md)'
SELECT installed_rank, version, description, script, checksum, success, installed_on
  FROM edms.flyway_schema_history
 WHERE version IS NOT NULL AND string_to_array(version, '.')::int[] >= ARRAY[29]
 ORDER BY installed_rank;
\echo '--- A2 max successful version'
SELECT max(string_to_array(version, '.')::int[]) AS max_success_version
  FROM edms.flyway_schema_history WHERE success AND version IS NOT NULL;
\echo '--- A3 failed rows'
SELECT count(*) AS failed_rows FROM edms.flyway_schema_history WHERE NOT success;
\echo '--- A4 V33 objects (bulk_generation_*)'
SELECT table_name FROM information_schema.tables
 WHERE table_schema = 'edms' AND table_name LIKE 'bulk_generation\_%' ORDER BY 1;
\echo '--- A5 V31 column shipments.custom_values'
SELECT count(*) > 0 AS has_custom_values FROM information_schema.columns
 WHERE table_schema = 'edms' AND table_name = 'shipments' AND column_name = 'custom_values' \gset
\echo 'A5 has_custom_values:' :has_custom_values
\if :has_custom_values
\echo '--- A6 shipments with custom values'
SELECT count(*) AS shipments_with_custom_values FROM edms.shipments WHERE custom_values IS NOT NULL;
\endif

-- ---------------------------------------------------------------- B1-B3
\echo '--- B1 active hr_assignable roles holding a permission v1 never lets HR assign'
SELECT r.name AS role, p.name AS permission
  FROM edms.roles r JOIN edms.role_permissions rp ON rp.role_id = r.id JOIN edms.permissions p ON p.id = rp.permission_id
 WHERE r.is_active AND r.hr_assignable AND p.name IN (
       'USER_CREATE','USER_UPDATE','USER_DELETE','USER_PURGE','ROLE_CREATE','ROLE_UPDATE','ROLE_DELETE','ROLE_PURGE',
       'PERMISSION_CREATE','PERMISSION_UPDATE','PERMISSION_DELETE','PERMISSION_PURGE','AUDIT_READ',
       'SETTINGS_CREATE','SETTINGS_UPDATE','SETTINGS_DELETE','SYSTEM_SETTING_PURGE','SYSTEM_METRICS_READ')
 ORDER BY 1, 2;
\echo '--- B2 status distribution'
SELECT 'shipment' AS kind, status, count(*) FROM edms.shipments GROUP BY status
UNION ALL SELECT 'generated_document', status, count(*) FROM edms.generated_documents GROUP BY status
ORDER BY 1, 2;
\echo '--- B3 template versions with a source type that is never generated'
SELECT source_type, status, count(*) FROM edms.template_versions
 WHERE source_type IN ('DESIGNER', 'UPLOADED_PDF') GROUP BY 1, 2 ORDER BY 1, 2;

-- ---------------------------------------------------------------- B4-B6
\echo '--- B4a every permission name with its state (compare with operator-seed-permissions.txt)'
SELECT name, is_active FROM edms.permissions ORDER BY name;
\echo '--- B4b active permissions (268 expected on an unmodified V1-V32 chain)'
SELECT count(*) AS active_permissions FROM edms.permissions WHERE is_active;
\echo '--- B4c permission rows changed after creation'
SELECT name, version, created_at, updated_at, updated_by FROM edms.permissions WHERE version > 0 ORDER BY name;
\echo '--- B5 DOCUMENT_VIEW_DELETED / DOCUMENT_PURGE and their holders'
SELECT p.name, p.is_active, r.name AS role, r.is_active AS role_active
  FROM edms.permissions p LEFT JOIN edms.role_permissions rp ON rp.permission_id = p.id
  LEFT JOIN edms.roles r ON r.id = rp.role_id
 WHERE p.name IN ('DOCUMENT_VIEW_DELETED', 'DOCUMENT_PURGE') ORDER BY 1, 3;
\echo '--- B6 active users holding a system-level permission through an active hr_assignable role'
SELECT r.name AS role, p.name AS permission, count(DISTINCT u.id) AS active_users
  FROM edms.users u JOIN edms.user_roles ur ON ur.user_id = u.id JOIN edms.roles r ON r.id = ur.role_id
  JOIN edms.role_permissions rp ON rp.role_id = r.id JOIN edms.permissions p ON p.id = rp.permission_id
 WHERE u.is_active AND r.is_active AND r.hr_assignable AND p.name IN (
       'USER_CREATE','USER_UPDATE','USER_DELETE','USER_PURGE','ROLE_CREATE','ROLE_UPDATE','ROLE_DELETE','ROLE_PURGE',
       'PERMISSION_CREATE','PERMISSION_UPDATE','PERMISSION_DELETE','PERMISSION_PURGE','AUDIT_READ',
       'SETTINGS_CREATE','SETTINGS_UPDATE','SETTINGS_DELETE','SYSTEM_SETTING_PURGE','SYSTEM_METRICS_READ')
 GROUP BY 1, 2 ORDER BY 1, 2;

-- ---------------------------------------------------------------- B7
\echo '--- B7 roles whose name doubled as a ROLE_* authority, and the active users who relied on it'
SELECT r.name AS role, 'ROLE_' || r.name AS authority,
       count(DISTINCT u.id) AS active_users,
       count(DISTINCT u.id) FILTER (WHERE NOT EXISTS (
           SELECT 1 FROM edms.user_roles ur2 JOIN edms.roles r2 ON r2.id = ur2.role_id
             JOIN edms.role_permissions rp2 ON rp2.role_id = r2.id JOIN edms.permissions p2 ON p2.id = rp2.permission_id
            WHERE ur2.user_id = u.id AND r2.is_active AND p2.is_active AND p2.name = 'ROLE_' || r.name)) AS users_losing_it
  FROM edms.roles r LEFT JOIN edms.user_roles ur ON ur.role_id = r.id
  LEFT JOIN edms.users u ON u.id = ur.user_id AND u.is_active AND u.enabled AND u.account_non_locked
 WHERE r.is_active
   AND (r.name IN ('READ', 'CREATE', 'UPDATE', 'DELETE', 'PURGE', 'VIEW_DELETED')
        OR EXISTS (SELECT 1 FROM edms.permissions p WHERE p.name = 'ROLE_' || r.name))
 GROUP BY r.name ORDER BY 1;
\else
\echo 'A: no edms.flyway_schema_history: STOP. Return this output; B1-B7 were not run.'
\endif

ROLLBACK;
\echo 'OPDB-1 finished: read-only transaction, rolled back, no other command run'
