-- ============================================================
-- V35__add_role_system_key.sql
--
-- Stable system-role identity (owner decision 2026-10-31).
-- A role's name is a display name and may change; system_key is
-- the immutable identity the code checks. The only system role is
-- ADMINISTRATOR; every custom role has a NULL key. A role created
-- or renamed to the name 'ADMINISTRATOR' does not get the key.
--
-- SHIPMENT_PURGE may be held only by the role whose system_key is
-- ADMINISTRATOR. Custom roles that already hold it are NOT changed
-- here: the migration stops and names them, so the owner decides
-- the remediation (remove the grant, then rerun).
-- ============================================================

SET search_path TO edms;

ALTER TABLE roles ADD COLUMN system_key VARCHAR(50);
ALTER TABLE roles ADD CONSTRAINT uk_roles_system_key UNIQUE (system_key);
-- Future system roles need an owner decision and a migration that widens this list.
ALTER TABLE roles ADD CONSTRAINT ck_roles_system_key CHECK (system_key IS NULL OR system_key IN ('ADMINISTRATOR'));

-- The seeded ADMINISTRATOR role (V3). Its name could not be changed through the API before this version.
UPDATE roles SET system_key = 'ADMINISTRATOR' WHERE name = 'ADMINISTRATOR';

DO $$
DECLARE
    keyed INT;
    holders TEXT;
BEGIN
    SELECT count(*) INTO keyed FROM roles WHERE system_key = 'ADMINISTRATOR';
    IF keyed <> 1 THEN
        RAISE EXCEPTION 'V35: expected exactly one role named ADMINISTRATOR to become the ADMINISTRATOR system role, found %', keyed;
    END IF;

    SELECT string_agg(r.name || ' (id ' || r.id || ', active ' || r.is_active || ')', '; ' ORDER BY r.name)
    INTO holders
    FROM role_permissions rp
    JOIN roles r ON r.id = rp.role_id
    JOIN permissions p ON p.id = rp.permission_id
    WHERE p.name = 'SHIPMENT_PURGE' AND r.system_key IS NULL;
    IF holders IS NOT NULL THEN
        RAISE EXCEPTION 'V35: SHIPMENT_PURGE may be held only by the ADMINISTRATOR system role, but these custom roles hold it: %. Remove SHIPMENT_PURGE from them, then run the migration again.', holders;
    END IF;
END $$;

-- system_key never changes once set, and a system role row is never deleted.
CREATE FUNCTION roles_protect_system_key() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.system_key IS NOT NULL THEN
            RAISE EXCEPTION 'The % system role cannot be deleted', OLD.system_key;
        END IF;
        RETURN OLD;
    END IF;
    IF OLD.system_key IS DISTINCT FROM NEW.system_key THEN
        RAISE EXCEPTION 'roles.system_key is immutable (role %)', OLD.id;
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_roles_protect_system_key
    BEFORE UPDATE OR DELETE ON roles
    FOR EACH ROW EXECUTE FUNCTION roles_protect_system_key();
