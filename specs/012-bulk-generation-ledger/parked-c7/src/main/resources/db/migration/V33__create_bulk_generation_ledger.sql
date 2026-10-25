-- ============================================================
-- V33__create_bulk_generation_ledger.sql
--
-- Spec 011 (Gate B, plan B.0.2): the core durable ledger of the bulk
-- document-generation endpoint. Three new tables: requests, items
-- (the persisted acceptance list and each item's outcome) and events
-- (append-only). Additive: nothing existing is changed, nothing is
-- backfilled, and the retry-chain schema is deliberately not part of
-- this migration (plan B.0.9).
--
-- Policy S (plan A.4): shipment, document, document type and user
-- are stored as plain values with snapshots, never as foreign keys to
-- business tables, so a purged business record leaves the ledger row
-- unchanged. Foreign keys exist only inside the ledger and are
-- ON DELETE RESTRICT and immediate.
--
-- Guardrails, not tamper-proofing (plan B.0.3): the triggers below
-- stop the application's own mistakes. A table owner or superuser can
-- disable or drop them or truncate the tables. No purge and no
-- deletion path exists in this migration (plan B.0.13).
-- ============================================================

CREATE TABLE bulk_generation_requests (
    id UUID PRIMARY KEY,
    shipment_id UUID NOT NULL,
    shipment_number VARCHAR(50) NOT NULL,
    requested_by_id UUID NOT NULL,
    requested_by_name VARCHAR(100) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'OPEN',
    accepted_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    finalized_at TIMESTAMPTZ,
    CONSTRAINT chk_bulk_generation_requests_status
        CHECK (status IN ('OPEN', 'CLOSED', 'CLOSED_WITH_QUEUING_FAILURES', 'CLOSED_WITH_UNRESOLVED')),
    CONSTRAINT chk_bulk_generation_requests_finalized
        CHECK ((status = 'OPEN') = (finalized_at IS NULL))
);

-- Passive recovery scans the requests that are still open.
CREATE INDEX idx_bulk_generation_requests_open
    ON bulk_generation_requests (accepted_at) WHERE status = 'OPEN';

CREATE TABLE bulk_generation_items (
    id UUID PRIMARY KEY,
    request_id UUID NOT NULL REFERENCES bulk_generation_requests (id) ON DELETE RESTRICT,
    position SMALLINT NOT NULL,
    document_type_id UUID NOT NULL,
    type_code VARCHAR(20) NOT NULL,
    type_name VARCHAR(100) NOT NULL,
    selection_source VARCHAR(20) NOT NULL,
    state VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    reason_code VARCHAR(50),
    target_mode VARCHAR(10) NOT NULL,
    target_document_id UUID,
    document_id UUID,
    document_number VARCHAR(50),
    resolved_at TIMESTAMPTZ,
    CONSTRAINT uk_bulk_generation_items_position UNIQUE (request_id, position),
    CONSTRAINT uk_bulk_generation_items_id_request UNIQUE (id, request_id),
    CONSTRAINT chk_bulk_generation_items_position CHECK (position BETWEEN 1 AND 50),
    CONSTRAINT chk_bulk_generation_items_selection_source
        CHECK (selection_source IN ('EXPLICIT', 'SAVED_SELECTION', 'DEFAULTS')),
    CONSTRAINT chk_bulk_generation_items_state
        CHECK (state IN ('PENDING', 'QUEUED', 'REQUEUED', 'IN_PROGRESS', 'ALREADY_EXISTS', 'REJECTED',
                         'FAILED_TO_QUEUE', 'UNRESOLVED')),
    CONSTRAINT chk_bulk_generation_items_reason CHECK (reason_code IS NULL OR state <> 'PENDING'),
    CONSTRAINT chk_bulk_generation_items_target_mode CHECK (target_mode IN ('CREATE', 'DOCUMENT')),
    CONSTRAINT chk_bulk_generation_items_target
        CHECK ((target_mode = 'CREATE') = (target_document_id IS NULL)),
    CONSTRAINT chk_bulk_generation_items_document_number
        CHECK (document_number IS NULL OR document_id IS NOT NULL),
    CONSTRAINT chk_bulk_generation_items_queued_document
        CHECK (state NOT IN ('QUEUED', 'REQUEUED') OR document_id IS NOT NULL),
    CONSTRAINT chk_bulk_generation_items_resolved CHECK ((state = 'PENDING') = (resolved_at IS NULL))
);

CREATE TABLE bulk_generation_events (
    seq BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    request_id UUID NOT NULL REFERENCES bulk_generation_requests (id) ON DELETE RESTRICT,
    item_id UUID,
    kind VARCHAR(20) NOT NULL,
    to_state VARCHAR(30) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    -- With the default MATCH SIMPLE this key is skipped when item_id is NULL; the plain request_id key above
    -- covers request-level events.
    CONSTRAINT fk_bulk_generation_events_item
        FOREIGN KEY (item_id, request_id) REFERENCES bulk_generation_items (id, request_id) ON DELETE RESTRICT,
    CONSTRAINT chk_bulk_generation_events_kind
        CHECK (kind IN ('REQUEST_ACCEPTED', 'ITEM_OUTCOME', 'REQUEST_FINALIZED')),
    CONSTRAINT chk_bulk_generation_events_item_pairing CHECK ((kind = 'ITEM_OUTCOME') = (item_id IS NOT NULL)),
    CONSTRAINT chk_bulk_generation_events_to_state CHECK (
        (kind = 'REQUEST_ACCEPTED' AND to_state = 'OPEN')
        OR (kind = 'ITEM_OUTCOME' AND to_state IN ('QUEUED', 'REQUEUED', 'IN_PROGRESS', 'ALREADY_EXISTS',
                                                  'REJECTED', 'FAILED_TO_QUEUE', 'UNRESOLVED'))
        OR (kind = 'REQUEST_FINALIZED' AND to_state IN ('CLOSED', 'CLOSED_WITH_QUEUING_FAILURES',
                                                       'CLOSED_WITH_UNRESOLVED')))
);

-- One outcome event per item; one acceptance and one final event per request.
CREATE UNIQUE INDEX uk_bulk_generation_events_item_outcome
    ON bulk_generation_events (item_id) WHERE kind = 'ITEM_OUTCOME';
CREATE UNIQUE INDEX uk_bulk_generation_events_request_kind
    ON bulk_generation_events (request_id, kind) WHERE item_id IS NULL;
-- Read the events of one request in ledger order.
CREATE INDEX idx_bulk_generation_events_request_seq ON bulk_generation_events (request_id, seq);

-- ------------------------------------------------------------
-- Trigger functions: plain (not SECURITY DEFINER), fixed search_path.
-- ------------------------------------------------------------

-- Trigger 1 (item, BEFORE UPDATE): identity, snapshots and target never change; PENDING moves once to one
-- terminal state; document and reason columns are set only in that move; a terminal item never changes.
-- An update that rewrites unchanged values passes.
CREATE FUNCTION bulk_generation_items_guard() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = edms, pg_catalog
AS $$
BEGIN
    IF NEW IS NOT DISTINCT FROM OLD THEN
        RETURN NEW;
    END IF;
    IF OLD.state <> 'PENDING' THEN
        RAISE EXCEPTION 'bulk_generation_items: a terminal item (%) never changes', OLD.state;
    END IF;
    IF NEW.id IS DISTINCT FROM OLD.id
       OR NEW.request_id IS DISTINCT FROM OLD.request_id
       OR NEW.position IS DISTINCT FROM OLD.position
       OR NEW.document_type_id IS DISTINCT FROM OLD.document_type_id
       OR NEW.type_code IS DISTINCT FROM OLD.type_code
       OR NEW.type_name IS DISTINCT FROM OLD.type_name
       OR NEW.selection_source IS DISTINCT FROM OLD.selection_source
       OR NEW.target_mode IS DISTINCT FROM OLD.target_mode
       OR NEW.target_document_id IS DISTINCT FROM OLD.target_document_id THEN
        RAISE EXCEPTION 'bulk_generation_items: identity, snapshot and target columns never change';
    END IF;
    IF NEW.state = 'PENDING'
       AND (NEW.document_id IS DISTINCT FROM OLD.document_id
            OR NEW.document_number IS DISTINCT FROM OLD.document_number
            OR NEW.reason_code IS DISTINCT FROM OLD.reason_code
            OR NEW.resolved_at IS DISTINCT FROM OLD.resolved_at) THEN
        RAISE EXCEPTION 'bulk_generation_items: document and reason columns are set only when PENDING moves to a terminal state';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_bulk_generation_items_guard
    BEFORE UPDATE ON bulk_generation_items
    FOR EACH ROW EXECUTE FUNCTION bulk_generation_items_guard();

-- Trigger 3 (request, BEFORE UPDATE): the terminal status is written once, from OPEN; on that move no item is
-- PENDING, finalized_at is set, and the status equals the status derived from the item outcomes. A closed
-- request never changes. It does NOT enforce a minimum of one item: a request with no items passes; that
-- invariant belongs to the acceptance logic and its tests.
CREATE FUNCTION bulk_generation_requests_guard() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = edms, pg_catalog
AS $$
DECLARE
    derived VARCHAR(30);
BEGIN
    IF NEW IS NOT DISTINCT FROM OLD THEN
        RETURN NEW;
    END IF;
    IF OLD.status <> 'OPEN' THEN
        RAISE EXCEPTION 'bulk_generation_requests: a closed request (%) never changes', OLD.status;
    END IF;
    IF NEW.status = 'OPEN' THEN
        RETURN NEW;
    END IF;
    IF NEW.finalized_at IS NULL THEN
        RAISE EXCEPTION 'bulk_generation_requests: a closed request needs finalized_at';
    END IF;
    IF EXISTS (SELECT 1 FROM bulk_generation_items WHERE request_id = OLD.id AND state = 'PENDING') THEN
        RAISE EXCEPTION 'bulk_generation_requests: a request cannot close while an item is PENDING';
    END IF;
    derived := CASE
        WHEN EXISTS (SELECT 1 FROM bulk_generation_items WHERE request_id = OLD.id AND state = 'UNRESOLVED')
            THEN 'CLOSED_WITH_UNRESOLVED'
        WHEN EXISTS (SELECT 1 FROM bulk_generation_items WHERE request_id = OLD.id AND state = 'FAILED_TO_QUEUE')
            THEN 'CLOSED_WITH_QUEUING_FAILURES'
        ELSE 'CLOSED'
    END;
    IF NEW.status <> derived THEN
        RAISE EXCEPTION 'bulk_generation_requests: status % does not match the item outcomes (expected %)',
            NEW.status, derived;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_bulk_generation_requests_guard
    BEFORE UPDATE ON bulk_generation_requests
    FOR EACH ROW EXECUTE FUNCTION bulk_generation_requests_guard();

-- Triggers 4 and 5: events are append-only; no ledger row is deleted; no ledger table is truncated.
CREATE FUNCTION bulk_generation_refuse() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = edms, pg_catalog
AS $$
BEGIN
    RAISE EXCEPTION '%: % is not allowed on the bulk generation ledger', TG_TABLE_NAME, TG_OP;
END;
$$;

CREATE TRIGGER trg_bulk_generation_events_append_only
    BEFORE UPDATE OR DELETE ON bulk_generation_events
    FOR EACH ROW EXECUTE FUNCTION bulk_generation_refuse();
CREATE TRIGGER trg_bulk_generation_requests_no_delete
    BEFORE DELETE ON bulk_generation_requests
    FOR EACH ROW EXECUTE FUNCTION bulk_generation_refuse();
CREATE TRIGGER trg_bulk_generation_items_no_delete
    BEFORE DELETE ON bulk_generation_items
    FOR EACH ROW EXECUTE FUNCTION bulk_generation_refuse();
CREATE TRIGGER trg_bulk_generation_events_no_truncate
    BEFORE TRUNCATE ON bulk_generation_events
    FOR EACH STATEMENT EXECUTE FUNCTION bulk_generation_refuse();
CREATE TRIGGER trg_bulk_generation_requests_no_truncate
    BEFORE TRUNCATE ON bulk_generation_requests
    FOR EACH STATEMENT EXECUTE FUNCTION bulk_generation_refuse();
CREATE TRIGGER trg_bulk_generation_items_no_truncate
    BEFORE TRUNCATE ON bulk_generation_items
    FOR EACH STATEMENT EXECUTE FUNCTION bulk_generation_refuse();
