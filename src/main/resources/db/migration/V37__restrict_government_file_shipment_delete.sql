-- ============================================================
-- V37__restrict_government_file_shipment_delete.sql
--
-- L4 (owner approval 2026-10-31): a shipment row can no longer be
-- deleted while government file rows reference it. V1 created the
-- foreign key government_files.shipment_id -> shipments(id) with
-- ON DELETE CASCADE, so deleting a shipment row directly (SQL,
-- tooling, a future code path) removed its file rows without the
-- durable storage-cleanup records that keep their objects from
-- being orphaned. The supported path, ShipmentService.purge, deletes
-- the file rows itself, after recording their cleanups in the same
-- transaction, before it deletes the shipment, so it is unaffected.
--
-- Only this one foreign key changes; its name stays the same. The
-- migration first checks that the constraint is exactly the V1 one
-- (name, column, referenced table, ON DELETE CASCADE) and stops
-- without changing anything otherwise.
--
-- Locks (one ALTER TABLE, in Flyway's transaction; measured on
-- PostgreSQL 16): ACCESS EXCLUSIVE on both government_files and
-- shipments until the commit (dropping the old FK drops its triggers
-- on shipments), plus one validation scan of government_files. Measure the
-- duration on production-like data before deployment (rehearsal plan
-- in specs/011-shipment-document-auto-generation).
-- ============================================================

SET search_path TO edms;

DO $$
DECLARE
    fk_count INT;
    fk_name TEXT;
    fk_action "char";
    fk_columns TEXT;
BEGIN
    SELECT count(*) INTO fk_count
    FROM pg_constraint
    WHERE conrelid = 'edms.government_files'::regclass AND contype = 'f'
      AND confrelid = 'edms.shipments'::regclass;
    IF fk_count <> 1 THEN
        RAISE EXCEPTION 'V37: expected exactly one foreign key from government_files to shipments, found %', fk_count;
    END IF;

    SELECT c.conname, c.confdeltype,
           (SELECT string_agg(a.attname, ',' ORDER BY a.attnum) FROM pg_attribute a
            WHERE a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey))
    INTO fk_name, fk_action, fk_columns
    FROM pg_constraint c
    WHERE c.conrelid = 'edms.government_files'::regclass AND c.contype = 'f'
      AND c.confrelid = 'edms.shipments'::regclass;
    IF fk_name <> 'government_files_shipment_id_fkey' OR fk_columns <> 'shipment_id' OR fk_action <> 'c' THEN
        RAISE EXCEPTION 'V37: unexpected foreign key % on (%) with ON DELETE action %; expected government_files_shipment_id_fkey on (shipment_id) with ON DELETE CASCADE (c)',
            fk_name, fk_columns, fk_action;
    END IF;
END $$;

ALTER TABLE government_files
    DROP CONSTRAINT government_files_shipment_id_fkey,
    ADD CONSTRAINT government_files_shipment_id_fkey
        FOREIGN KEY (shipment_id) REFERENCES shipments(id) ON DELETE RESTRICT;
