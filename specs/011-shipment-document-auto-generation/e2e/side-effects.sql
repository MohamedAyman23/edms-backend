-- Read-only side-effect checks on the DISPOSABLE e2e database only (edms_e2e in project edms-e2e).
BEGIN TRANSACTION READ ONLY;
\echo '== S1 Flyway: max version, failed rows, V33 rows, bulk_generation_* tables'
SELECT max(string_to_array(version, '.')::int[]) AS max_version,
       count(*) FILTER (WHERE NOT success) AS failed_rows,
       count(*) FILTER (WHERE version = '33') AS v33_rows
  FROM edms.flyway_schema_history WHERE version IS NOT NULL;
SELECT count(*) AS bulk_generation_tables FROM information_schema.tables WHERE table_schema = 'edms' AND table_name LIKE 'bulk_generation\_%';
\echo '== S2 at most one active bulk document per (shipment, document type)'
SELECT count(*) AS duplicate_pairs FROM (
  SELECT shipment_id, document_type_id FROM edms.generated_documents
   WHERE bulk_generated AND is_active GROUP BY 1, 2 HAVING count(*) > 1) d;
\echo '== S3 generated documents by status / generation status (bulk vs manual)'
SELECT bulk_generated, status, generation_status, count(*) FROM edms.generated_documents GROUP BY 1, 2, 3 ORDER BY 1, 2, 3;
\echo '== S4 outbox: every message SENT or FAILED (FAILED = generation failure moved to the DLQ), none stuck'
SELECT status, coalesce(last_error, '') AS last_error, count(*) FROM edms.outbox_messages GROUP BY 1, 2 ORDER BY 1;
SELECT count(*) AS stuck_older_than_2_min FROM edms.outbox_messages WHERE sent_at IS NULL AND status <> 'FAILED' AND created_at < now() - interval '2 minutes';
\echo '== S5 Spec 011 audit actions'
SELECT entity_type, action, count(*) FROM edms.audit_logs
 WHERE action IN ('CUSTOM_VALUES_UPDATE', 'SELECTION_UPDATE', 'SELECTION_RESET', 'SHIPMENT_DEFAULTS_UPDATE') GROUP BY 1, 2 ORDER BY 1, 2;
\echo '== S6 custom values never stored in clear in the audit trail'
SELECT count(*) AS cleartext_custom_values FROM edms.audit_logs
 WHERE action = 'CUSTOM_VALUES_UPDATE' AND (coalesce(old_value, '') LIKE '%from shipment%' OR coalesce(new_value, '') LIKE '%from shipment%');
\echo '== S7 custom values never copied into a document snapshot'
SELECT count(*) AS snapshots_with_custom_values FROM edms.generated_documents WHERE data_snapshot::text LIKE '%from shipment%';
\echo '== S8 shipment custom values persisted (count of shipments with values)'
SELECT count(*) AS shipments_with_custom_values FROM edms.shipments WHERE custom_values IS NOT NULL;
\echo '== S9 no login with an empty or garbage password ever succeeded (failures audited)'
SELECT action, count(*) FROM edms.audit_logs WHERE entity_type = 'Authentication' GROUP BY 1 ORDER BY 1;
ROLLBACK;
