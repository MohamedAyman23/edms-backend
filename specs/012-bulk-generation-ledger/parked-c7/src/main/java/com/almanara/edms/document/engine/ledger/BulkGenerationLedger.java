package com.almanara.edms.document.engine.ledger;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import lombok.RequiredArgsConstructor;

/**
 * The only SQL for the V33 bulk-generation ledger tables (spec 011, plan B.0.2, B.0.6, B.0.7, B.4).
 * <p>
 * It starts no transaction: the caller (see {@link BulkTransactionRunner}) owns it. Every write and every lock
 * asserts that a transaction is active. Plain reads need none and bypass the persistence context, so they see only
 * what is committed or what this transaction wrote through JDBC. Ledger rows hold plain values (Policy S): nothing
 * here joins or references a business table.
 * <p>
 * It reads no exception message and logs nothing; database errors propagate unchanged for the caller's classification.
 */
@Component
@RequiredArgsConstructor
public class BulkGenerationLedger {

    public static final String REQUEST_OPEN = "OPEN";
    public static final String ITEM_PENDING = "PENDING";

    public static final String EVENT_REQUEST_ACCEPTED = "REQUEST_ACCEPTED";
    public static final String EVENT_ITEM_OUTCOME = "ITEM_OUTCOME";
    public static final String EVENT_REQUEST_FINALIZED = "REQUEST_FINALIZED";

    /** Result of taking the worker gate. */
    public enum GateResult {
        /** The request row is locked {@code FOR KEY SHARE} and its status is {@code OPEN}. */
        OPEN,
        /** The request row is locked {@code FOR KEY SHARE} but the request is closed. */
        NOT_OPEN,
        /** No such request. */
        NOT_FOUND
    }

    public record NewRequest(UUID id, UUID shipmentId, String shipmentNumber, UUID requestedById,
            String requestedByName) {
    }

    public record NewItem(UUID id, UUID requestId, int position, UUID documentTypeId, String typeCode,
            String typeName, String selectionSource, String targetMode, UUID targetDocumentId) {
    }

    public record RequestRow(UUID id, UUID shipmentId, String shipmentNumber, UUID requestedById,
            String requestedByName, String status, OffsetDateTime acceptedAt, OffsetDateTime finalizedAt) {
    }

    public record ItemRow(UUID id, UUID requestId, int position, UUID documentTypeId, String typeCode,
            String typeName, String selectionSource, String state, String reasonCode, String targetMode,
            UUID targetDocumentId, UUID documentId, String documentNumber, OffsetDateTime resolvedAt) {
    }

    public record EventRow(long seq, UUID requestId, UUID itemId, String kind, String toState,
            OffsetDateTime occurredAt) {
    }

    private static final String REQUEST_COLUMNS = "id, shipment_id, shipment_number, requested_by_id, "
            + "requested_by_name, status, accepted_at, finalized_at";
    private static final String ITEM_COLUMNS = "id, request_id, position, document_type_id, type_code, type_name, "
            + "selection_source, state, reason_code, target_mode, target_document_id, document_id, "
            + "document_number, resolved_at";

    private final JdbcClient jdbc;

    // ------------------------------------------------------------------ writes: acceptance

    public void insertRequest(NewRequest request) {
        requireTransaction();
        expectOne(jdbc.sql("""
                INSERT INTO bulk_generation_requests
                    (id, shipment_id, shipment_number, requested_by_id, requested_by_name)
                VALUES (:id, :shipmentId, :shipmentNumber, :requestedById, :requestedByName)
                """)
                .param("id", request.id())
                .param("shipmentId", request.shipmentId())
                .param("shipmentNumber", request.shipmentNumber())
                .param("requestedById", request.requestedById())
                .param("requestedByName", request.requestedByName())
                .update(), "insert request");
    }

    public void insertItem(NewItem item) {
        requireTransaction();
        expectOne(jdbc.sql("""
                INSERT INTO bulk_generation_items
                    (id, request_id, position, document_type_id, type_code, type_name, selection_source,
                     target_mode, target_document_id)
                VALUES (:id, :requestId, :position, :documentTypeId, :typeCode, :typeName, :selectionSource,
                        :targetMode, :targetDocumentId)
                """)
                .param("id", item.id())
                .param("requestId", item.requestId())
                .param("position", item.position())
                .param("documentTypeId", item.documentTypeId())
                .param("typeCode", item.typeCode())
                .param("typeName", item.typeName())
                .param("selectionSource", item.selectionSource())
                .param("targetMode", item.targetMode())
                .param("targetDocumentId", item.targetDocumentId(), java.sql.Types.OTHER)
                .update(), "insert item");
    }

    // ------------------------------------------------------------------ events (append-only)

    public void insertRequestAcceptedEvent(UUID requestId) {
        insertRequestEvent(requestId, EVENT_REQUEST_ACCEPTED, REQUEST_OPEN);
    }

    public void insertRequestFinalizedEvent(UUID requestId, String finalStatus) {
        insertRequestEvent(requestId, EVENT_REQUEST_FINALIZED, finalStatus);
    }

    public void insertItemOutcomeEvent(UUID requestId, UUID itemId, String toState) {
        requireTransaction();
        expectOne(jdbc.sql("""
                INSERT INTO bulk_generation_events (request_id, item_id, kind, to_state)
                VALUES (:requestId, :itemId, :kind, :toState)
                """)
                .param("requestId", requestId)
                .param("itemId", itemId)
                .param("kind", EVENT_ITEM_OUTCOME)
                .param("toState", toState)
                .update(), "insert item event");
    }

    private void insertRequestEvent(UUID requestId, String kind, String toState) {
        requireTransaction();
        expectOne(jdbc.sql("""
                INSERT INTO bulk_generation_events (request_id, kind, to_state)
                VALUES (:requestId, :kind, :toState)
                """)
                .param("requestId", requestId)
                .param("kind", kind)
                .param("toState", toState)
                .update(), "insert request event");
    }

    // ------------------------------------------------------------------ worker: gate, recheck, outcome

    /**
     * Takes the worker gate: the request row {@code FOR KEY SHARE}, reporting whether it is still {@code OPEN}
     * (plan B.0.6 step 1). {@code gateWait} bounds only this statement: the session's {@code lock_timeout} is saved,
     * overridden for the transaction and put back before returning, so the numbering and shipment locks that follow
     * keep their own timeout. If the lock cannot be taken in time the database error propagates and the caller's
     * transaction is over; nothing is restored then because the transaction is aborted.
     */
    public GateResult takeGate(UUID requestId, Duration gateWait) {
        requireTransaction();
        String saved = jdbc.sql("SELECT current_setting('lock_timeout')").query(String.class).single();
        setLocalLockTimeout(gateWait.toMillis() + "ms");
        Optional<String> status = jdbc.sql("""
                SELECT status FROM bulk_generation_requests WHERE id = :id FOR KEY SHARE
                """)
                .param("id", requestId)
                .query(String.class)
                .optional();
        setLocalLockTimeout(saved);
        if (status.isEmpty()) {
            return GateResult.NOT_FOUND;
        }
        return REQUEST_OPEN.equals(status.get()) ? GateResult.OPEN : GateResult.NOT_OPEN;
    }

    private void setLocalLockTimeout(String value) {
        jdbc.sql("SELECT set_config('lock_timeout', :value, true)").param("value", value).query().singleValue();
    }

    /** The item's state, read fresh; empty if no such item. The statement does not lock. */
    public Optional<String> findItemState(UUID itemId) {
        return jdbc.sql("SELECT state FROM bulk_generation_items WHERE id = :id")
                .param("id", itemId)
                .query(String.class)
                .optional();
    }

    /**
     * Moves one item from {@code PENDING} to a terminal state. Returns {@code true} when exactly this call moved it,
     * {@code false} when the item is no longer {@code PENDING} (or does not exist): nothing was written and the
     * caller must not append the event. More than one affected row is impossible for a primary key and is treated as
     * a defect.
     */
    public boolean markItemOutcome(UUID itemId, String state, String reasonCode, UUID documentId,
            String documentNumber) {
        requireTransaction();
        int rows = jdbc.sql("""
                UPDATE bulk_generation_items
                   SET state = :state, reason_code = :reasonCode, document_id = :documentId,
                       document_number = :documentNumber, resolved_at = clock_timestamp()
                 WHERE id = :id AND state = 'PENDING'
                """)
                .param("id", itemId)
                .param("state", state)
                .param("reasonCode", reasonCode, java.sql.Types.VARCHAR)
                .param("documentId", documentId, java.sql.Types.OTHER)
                .param("documentNumber", documentNumber, java.sql.Types.VARCHAR)
                .update();
        if (rows > 1) {
            throw new IllegalStateException("Ledger item update affected " + rows + " rows.");
        }
        return rows == 1;
    }

    // ------------------------------------------------------------------ finalizer

    /** Locks the request row {@code FOR UPDATE} (waits for every worker) and returns its status; empty if absent. */
    public Optional<String> lockRequestForUpdate(UUID requestId) {
        requireTransaction();
        return jdbc.sql("SELECT status FROM bulk_generation_requests WHERE id = :id FOR UPDATE")
                .param("id", requestId)
                .query(String.class)
                .optional();
    }

    /** Resolves every item still {@code PENDING} to {@code UNRESOLVED}; returns their ids in position order. */
    public List<UUID> resolvePendingToUnresolved(UUID requestId) {
        requireTransaction();
        List<UUID> ids = jdbc.sql("""
                UPDATE bulk_generation_items
                   SET state = 'UNRESOLVED', resolved_at = clock_timestamp()
                 WHERE request_id = :requestId AND state = 'PENDING'
             RETURNING id, position
                """)
                .param("requestId", requestId)
                .query((rs, n) -> new Object[] {rs.getObject("id", UUID.class), rs.getInt("position")})
                .list().stream()
                .sorted((a, b) -> Integer.compare((Integer) a[1], (Integer) b[1]))
                .map(row -> (UUID) row[0])
                .toList();
        return ids;
    }

    /**
     * Writes the terminal request status once, from {@code OPEN}. Returns {@code false} when the request was not
     * {@code OPEN} (nothing written). The database trigger refuses a status that differs from the one derived from
     * the item outcomes or a close while an item is {@code PENDING}.
     */
    public boolean closeRequest(UUID requestId, String finalStatus) {
        requireTransaction();
        int rows = jdbc.sql("""
                UPDATE bulk_generation_requests
                   SET status = :status, finalized_at = clock_timestamp()
                 WHERE id = :id AND status = 'OPEN'
                """)
                .param("id", requestId)
                .param("status", finalStatus)
                .update();
        if (rows > 1) {
            throw new IllegalStateException("Ledger request update affected " + rows + " rows.");
        }
        return rows == 1;
    }

    // ------------------------------------------------------------------ fresh reads

    public Optional<RequestRow> findRequest(UUID requestId) {
        return jdbc.sql("SELECT " + REQUEST_COLUMNS + " FROM bulk_generation_requests WHERE id = :id")
                .param("id", requestId)
                .query((rs, n) -> new RequestRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("shipment_id", UUID.class),
                        rs.getString("shipment_number"),
                        rs.getObject("requested_by_id", UUID.class),
                        rs.getString("requested_by_name"),
                        rs.getString("status"),
                        rs.getObject("accepted_at", OffsetDateTime.class),
                        rs.getObject("finalized_at", OffsetDateTime.class)))
                .optional();
    }

    /** The request's items in request order. */
    public List<ItemRow> findItems(UUID requestId) {
        return jdbc.sql("SELECT " + ITEM_COLUMNS + " FROM bulk_generation_items WHERE request_id = :id "
                + "ORDER BY position")
                .param("id", requestId)
                .query((rs, n) -> new ItemRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("request_id", UUID.class),
                        rs.getInt("position"),
                        rs.getObject("document_type_id", UUID.class),
                        rs.getString("type_code"),
                        rs.getString("type_name"),
                        rs.getString("selection_source"),
                        rs.getString("state"),
                        rs.getString("reason_code"),
                        rs.getString("target_mode"),
                        rs.getObject("target_document_id", UUID.class),
                        rs.getObject("document_id", UUID.class),
                        rs.getString("document_number"),
                        rs.getObject("resolved_at", OffsetDateTime.class)))
                .list();
    }

    /** The request's events in ledger order. */
    public List<EventRow> findEvents(UUID requestId) {
        return jdbc.sql("SELECT seq, request_id, item_id, kind, to_state, occurred_at "
                + "FROM bulk_generation_events WHERE request_id = :id ORDER BY seq")
                .param("id", requestId)
                .query((rs, n) -> new EventRow(
                        rs.getLong("seq"),
                        rs.getObject("request_id", UUID.class),
                        rs.getObject("item_id", UUID.class),
                        rs.getString("kind"),
                        rs.getString("to_state"),
                        rs.getObject("occurred_at", OffsetDateTime.class)))
                .list();
    }

    // ------------------------------------------------------------------ guards

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The bulk generation ledger needs an active transaction for writes and locks.");
        }
    }

    private static void expectOne(int rows, String what) {
        if (rows != 1) {
            throw new IllegalStateException("Ledger " + what + " affected " + rows + " rows, expected 1.");
        }
    }
}
