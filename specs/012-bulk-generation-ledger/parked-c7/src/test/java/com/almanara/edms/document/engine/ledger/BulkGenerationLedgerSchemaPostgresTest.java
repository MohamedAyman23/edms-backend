package com.almanara.edms.document.engine.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Spec 011 Gate B (plan B.0.2, B.0.3, B.0.13): schema tests of the draft V33 core ledger
 * ({@code bulk_generation_requests}, {@code bulk_generation_items}, {@code bulk_generation_events}) and of its
 * guardrail triggers. They run only against the disposable container below: a fresh PostgreSQL 16 started by this
 * class, reached only through that container's own JDBC URL. No Spring context and no application, development or
 * shared datasource is read or used, and the {@code EDMS_TEST_JDBC_URL} variable of the {@code *IT} classes is
 * ignored. Skipped (not passed) when Docker is unavailable.
 * <p>
 * The triggers are guardrails, not tamper-proofing: the last tests show what a restricted application role cannot
 * do and, in a rolled-back transaction, that the table owner can still disable a trigger. The tests do not claim
 * that production uses a restricted role.
 */
@Testcontainers(disabledWithoutDocker = true)
class BulkGenerationLedgerSchemaPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final String APP_ROLE = "bulk_ledger_app";
    private static final String APP_ROLE_PASSWORD = UUID.randomUUID().toString();
    private static final UUID BUSINESS_TYPE = UUID.randomUUID();
    private static final UUID BUSINESS_DOCUMENT = UUID.randomUUID();

    private static final String CHECK = "23514";
    private static final String NOT_NULL = "23502";
    private static final String FOREIGN_KEY = "23503";
    private static final String UNIQUE = "23505";
    private static final String TRIGGER = "P0001";
    private static final String PRIVILEGE = "42501";
    private static final String GENERATED_ALWAYS = "428C9";

    private static final List<String> OUTCOMES = List.of("QUEUED", "REQUEUED", "IN_PROGRESS", "ALREADY_EXISTS",
            "REJECTED", "FAILED_TO_QUEUE", "UNRESOLVED");

    @BeforeAll
    static void isolateMigrateAndPrepareRoles() throws SQLException {
        assertDisposableContainerDatabase();
        try (Connection c = connectPlain()) {
            assertThat(strings(c, "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'edms'"))
                    .as("the throwaway database holds nothing before the first migration").containsExactly("0");
        }
        flyway("32").migrate();
        try (Connection c = connect()) {
            execute(c, "INSERT INTO document_types (id, code, name) VALUES ('" + BUSINESS_TYPE + "', 'BLG', 'Ledger')");
            execute(c, "INSERT INTO generated_documents (id, document_number, document_type_id, status, file_name, "
                    + "storage_key) VALUES ('" + BUSINESS_DOCUMENT + "', 'BLG-1', '" + BUSINESS_TYPE
                    + "', 'DRAFT', 'f.pdf', 'k/" + BUSINESS_DOCUMENT + "')");
        }
        flyway(null).migrate();
        try (Connection c = connect()) {
            execute(c, "CREATE ROLE " + APP_ROLE + " LOGIN PASSWORD '" + APP_ROLE_PASSWORD + "'");
            execute(c, "GRANT USAGE ON SCHEMA edms TO " + APP_ROLE);
            execute(c, "GRANT SELECT, INSERT, UPDATE ON bulk_generation_requests, bulk_generation_items TO "
                    + APP_ROLE);
            execute(c, "GRANT SELECT, INSERT ON bulk_generation_events TO " + APP_ROLE);
        }
    }

    // ---- isolation ----

    @Test
    void theDatabaseIsTheDisposableContainerAndNothingElse() throws SQLException {
        assertDisposableContainerDatabase();
    }

    // ---- structure (SCH-10, matrix) ----

    @Test
    void v33AppliesFromV32OnADatabaseThatAlreadyHeldDataAndTheHistoryIsClean() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT version FROM flyway_schema_history WHERE success = false")).isEmpty();
            assertThat(strings(c, "SELECT description FROM flyway_schema_history WHERE version = '33'"))
                    .containsExactly("create bulk generation ledger");
            assertThat(strings(c, "SELECT document_number FROM generated_documents WHERE id = '"
                    + BUSINESS_DOCUMENT + "'")).containsExactly("BLG-1");
        }
    }

    @Test
    void theRequestTableHasExactlyTheApprovedColumns() throws SQLException {
        assertColumns("bulk_generation_requests", List.of("id|uuid||NO", "shipment_id|uuid||NO",
                "shipment_number|character varying|50|NO", "requested_by_id|uuid||NO",
                "requested_by_name|character varying|100|NO", "status|character varying|30|NO",
                "accepted_at|timestamp with time zone||NO", "finalized_at|timestamp with time zone||YES"));
    }

    @Test
    void theItemTableHasExactlyTheApprovedColumns() throws SQLException {
        assertColumns("bulk_generation_items", List.of("id|uuid||NO", "request_id|uuid||NO", "position|smallint||NO",
                "document_type_id|uuid||NO", "type_code|character varying|20|NO",
                "type_name|character varying|100|NO", "selection_source|character varying|20|NO",
                "state|character varying|20|NO", "reason_code|character varying|50|YES",
                "target_mode|character varying|10|NO", "target_document_id|uuid||YES", "document_id|uuid||YES",
                "document_number|character varying|50|YES", "resolved_at|timestamp with time zone||YES"));
    }

    @Test
    void theEventTableHasExactlyTheApprovedColumnsAndAnAlwaysGeneratedSequence() throws SQLException {
        assertColumns("bulk_generation_events", List.of("seq|bigint||NO", "request_id|uuid||NO", "item_id|uuid||YES",
                "kind|character varying|20|NO", "to_state|character varying|30|NO",
                "occurred_at|timestamp with time zone||NO"));
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT is_identity || '|' || identity_generation FROM information_schema.columns "
                    + "WHERE table_schema = 'edms' AND table_name = 'bulk_generation_events' AND column_name = 'seq'"))
                    .containsExactly("YES|ALWAYS");
            UUID request = insertRequest(c);
            assertThat(rejected(c, "INSERT INTO bulk_generation_events (seq, request_id, kind, to_state) VALUES (1, '"
                    + request + "', 'REQUEST_ACCEPTED', 'OPEN')").getSQLState()).isEqualTo(GENERATED_ALWAYS);
        }
    }

    @Test
    void everyLedgerKeyIsInsideTheLedgerRestrictAndImmediate() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT cl.relname || '->' || fl.relname || ':' || c.confdeltype::text "
                    + "|| ':' || c.condeferrable::text FROM pg_constraint c JOIN pg_class cl ON cl.oid = c.conrelid "
                    + "JOIN pg_class fl ON fl.oid = c.confrelid WHERE c.contype = 'f' "
                    + "AND cl.relname LIKE 'bulk_generation_%' ORDER BY 1")).containsExactly(
                            "bulk_generation_events->bulk_generation_items:r:false",
                            "bulk_generation_events->bulk_generation_requests:r:false",
                            "bulk_generation_items->bulk_generation_requests:r:false");
        }
    }

    @Test
    void theIndexesAndPartialUniquesExist() throws SQLException {
        try (Connection c = connect()) {
            List<String> names = strings(c, "SELECT indexname FROM pg_indexes WHERE schemaname = 'edms' "
                    + "AND tablename LIKE 'bulk_generation_%' ORDER BY 1");
            assertThat(names).contains("idx_bulk_generation_requests_open", "uk_bulk_generation_items_position",
                    "uk_bulk_generation_items_id_request", "uk_bulk_generation_events_item_outcome",
                    "uk_bulk_generation_events_request_kind", "idx_bulk_generation_events_request_seq",
                    "bulk_generation_requests_pkey", "bulk_generation_items_pkey", "bulk_generation_events_pkey");
            assertThat(strings(c, "SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_bulk_generation_requests_open'"
                    )).singleElement().asString().contains("accepted_at").contains("WHERE").contains("OPEN");
            assertThat(strings(c, "SELECT indexdef FROM pg_indexes WHERE indexname = "
                    + "'uk_bulk_generation_events_item_outcome'")).singleElement().asString().contains("UNIQUE")
                    .contains("ITEM_OUTCOME");
            assertThat(strings(c, "SELECT indexdef FROM pg_indexes WHERE indexname = "
                    + "'uk_bulk_generation_events_request_kind'")).singleElement().asString().contains("UNIQUE")
                    .contains("item_id IS NULL");
        }
    }

    // ---- request CHECKs ----

    @Test
    void aRequestStartsOpenAndItsStatusAndFinalizedAtAreChecked() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            assertThat(strings(c, "SELECT status || '|' || (finalized_at IS NULL) FROM bulk_generation_requests "
                    + "WHERE id = '" + request + "'")).containsExactly("OPEN|true");
            assertThat(rejected(c, insertSql("bulk_generation_requests", requestRow(UUID.randomUUID(),
                    "status", "'DONE'"))).getSQLState()).isEqualTo(CHECK);
            assertThat(rejected(c, insertSql("bulk_generation_requests", requestRow(UUID.randomUUID(),
                    "finalized_at", "now()"))).getSQLState()).as("OPEN with finalized_at").isEqualTo(CHECK);
            assertThat(rejected(c, insertSql("bulk_generation_requests", requestRow(UUID.randomUUID(),
                    "status", "'CLOSED'"))).getSQLState()).as("closed without finalized_at").isEqualTo(CHECK);
            assertThat(rejected(c, insertSql("bulk_generation_requests", requestRow(UUID.randomUUID(),
                    "shipment_number", "NULL"))).getSQLState()).isEqualTo(NOT_NULL);
        }
    }

    // ---- item CHECKs and keys ----

    @Test
    void anItemRejectsEveryInvalidCombination() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            int p = 1;
            assertThat(rejected(c, itemInsert(request, p++, "position", "0")).getSQLState()).isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, 51, "position", "51")).getSQLState()).isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, p++, "selection_source", "'OTHER'")).getSQLState())
                    .isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, p++, "state", "'DONE'")).getSQLState()).isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, p++, "reason_code", "'X'")).getSQLState())
                    .as("reason on a PENDING item").isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, p++, "target_document_id", "'" + UUID.randomUUID() + "'"))
                    .getSQLState()).as("CREATE with a target").isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, p++, "target_mode", "'DOCUMENT'")).getSQLState())
                    .as("DOCUMENT without a target").isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, p++, "target_mode", "'RETRY'")).getSQLState())
                    .isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, p++, "document_number", "'DOC-1'")).getSQLState())
                    .as("number without a document").isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, p++, "state", "'QUEUED'", "resolved_at", "now()"))
                    .getSQLState()).as("QUEUED without a document").isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, p++, "state", "'REQUEUED'", "resolved_at", "now()"))
                    .getSQLState()).as("REQUEUED without a document").isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, p++, "resolved_at", "now()")).getSQLState())
                    .as("PENDING with resolved_at").isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, p++, "state", "'REJECTED'")).getSQLState())
                    .as("terminal without resolved_at").isEqualTo(CHECK);
            assertThat(rejected(c, itemInsert(request, p++, "type_code", "NULL")).getSQLState()).isEqualTo(NOT_NULL);
            assertThat(strings(c, "SELECT count(*) FROM bulk_generation_items WHERE request_id = '" + request + "'"))
                    .containsExactly("0");
        }
    }

    @Test
    void anItemNeedsItsRequestAndAUniquePositionAndAcceptsPlainBusinessIdentifiers() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            assertThat(rejected(c, itemInsert(UUID.randomUUID(), 1)).getSQLState()).isEqualTo(FOREIGN_KEY);
            execute(c, itemInsert(request, 1));
            assertThat(rejected(c, itemInsert(request, 1)).getSQLState()).isEqualTo(UNIQUE);
            // every business reference is a plain value: random, non-existent ids are accepted
            execute(c, itemInsert(request, 2, "target_mode", "'DOCUMENT'", "target_document_id",
                    "'" + UUID.randomUUID() + "'"));
            assertThat(strings(c, "SELECT count(*) FROM bulk_generation_items WHERE request_id = '" + request + "'"))
                    .containsExactly("2");
        }
    }

    @Test
    void everyTerminalOutcomeIsAcceptedByTheStateAndEventChecks() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            int position = 1;
            for (String outcome : OUTCOMES) {
                UUID item = insertItem(c, request, position++);
                execute(c, resolveSql(item, outcome));
                insertEvent(c, request, item, "ITEM_OUTCOME", outcome);
                assertThat(strings(c, "SELECT state FROM bulk_generation_items WHERE id = '" + item + "'"))
                        .containsExactly(outcome);
            }
        }
    }

    // ---- hardening: each enumeration CHECK is the only constraint that can reject the row ----

    @Test
    void theItemStateEnumerationAloneRejectsAnUnknownStateThatSatisfiesEveryPairing() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            // resolved_at is set, so the PENDING/resolved_at pairing is satisfied and only the enumeration can fail
            SQLException e = rejected(c, itemInsert(request, 1, "state", "'DONE'", "resolved_at", "now()"));
            assertThat(e.getSQLState()).isEqualTo(CHECK);
            assertThat(e.getMessage()).contains("chk_bulk_generation_items_state");
        }
    }

    @Test
    void theRequestStatusEnumerationAloneRejectsAnUnknownStatusThatSatisfiesTheFinalizedPairing()
            throws SQLException {
        try (Connection c = connect()) {
            // finalized_at is set, so the OPEN/finalized_at pairing is satisfied and only the enumeration can fail
            SQLException e = rejected(c, insertSql("bulk_generation_requests", requestRow(UUID.randomUUID(),
                    "status", "'DONE'", "finalized_at", "now()")));
            assertThat(e.getSQLState()).isEqualTo(CHECK);
            assertThat(e.getMessage()).contains("chk_bulk_generation_requests_status");
        }
    }

    @Test
    void theItemTargetModeEnumerationAloneRejectsAnUnknownModeThatSatisfiesTheTargetPairing() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            // a target id is present, so (target_mode = 'CREATE') = (target_document_id IS NULL) holds for RETRY
            SQLException e = rejected(c, itemInsert(request, 1, "target_mode", "'RETRY'", "target_document_id",
                    "'" + UUID.randomUUID() + "'"));
            assertThat(e.getSQLState()).isEqualTo(CHECK);
            assertThat(e.getMessage()).contains("chk_bulk_generation_items_target_mode");
        }
    }

    @Test
    void aFrozenColumnCannotChangeInTheSameStatementAsAValidPendingToTerminalMove() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            UUID item = insertItem(c, request, 1);
            SQLException e = rejected(c, "UPDATE bulk_generation_items SET state = 'REJECTED', resolved_at = "
                    + "clock_timestamp(), type_code = 'XXX' WHERE id = '" + item + "'");
            assertThat(e.getSQLState()).isEqualTo(TRIGGER);
            assertThat(e.getMessage()).contains("identity, snapshot and target columns never change");
            assertThat(strings(c, "SELECT state || '|' || type_code FROM bulk_generation_items WHERE id = '" + item
                    + "'")).as("the whole statement was refused").containsExactly("PENDING|INV");
            // the same move without the frozen-column change is valid, so the frozen column was the only obstacle
            execute(c, resolveSql(item, "REJECTED"));
        }
    }

    @Test
    void aFinalEventForARequestClosedWithQueuingFailuresIsAccepted() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            UUID item = insertItem(c, request, 1);
            insertEvent(c, request, null, "REQUEST_ACCEPTED", "OPEN");
            execute(c, resolveSql(item, "FAILED_TO_QUEUE"));
            insertEvent(c, request, item, "ITEM_OUTCOME", "FAILED_TO_QUEUE");
            execute(c, closeSql(request, "CLOSED_WITH_QUEUING_FAILURES"));
            insertEvent(c, request, null, "REQUEST_FINALIZED", "CLOSED_WITH_QUEUING_FAILURES");
            assertThat(strings(c, "SELECT kind || '|' || to_state FROM bulk_generation_events WHERE request_id = '"
                    + request + "' ORDER BY seq")).containsExactly("REQUEST_ACCEPTED|OPEN",
                            "ITEM_OUTCOME|FAILED_TO_QUEUE", "REQUEST_FINALIZED|CLOSED_WITH_QUEUING_FAILURES");
        }
    }

    // ---- events: kind / item_id pairing, to_state, keys, partial uniques (SCH-13) ----

    @Test
    void anEventKindAcceptsOnlyItsAllowedItemIdPairing() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            UUID item = insertItem(c, request, 1);
            assertThat(rejected(c, eventInsert(request, null, "ITEM_OUTCOME", "QUEUED")).getSQLState())
                    .as("item-level kind without item_id").isEqualTo(CHECK);
            assertThat(rejected(c, eventInsert(request, item, "REQUEST_ACCEPTED", "OPEN")).getSQLState())
                    .as("request-level kind with item_id").isEqualTo(CHECK);
            assertThat(rejected(c, eventInsert(request, item, "REQUEST_FINALIZED", "CLOSED")).getSQLState())
                    .isEqualTo(CHECK);
            assertThat(rejected(c, eventInsert(request, null, "OTHER", "OPEN")).getSQLState()).isEqualTo(CHECK);
            insertEvent(c, request, null, "REQUEST_ACCEPTED", "OPEN");
            execute(c, resolveSql(item, "QUEUED"));
            insertEvent(c, request, item, "ITEM_OUTCOME", "QUEUED");
            execute(c, closeSql(request, "CLOSED"));
            insertEvent(c, request, null, "REQUEST_FINALIZED", "CLOSED");
            assertThat(strings(c, "SELECT kind FROM bulk_generation_events WHERE request_id = '" + request
                    + "' ORDER BY seq")).containsExactly("REQUEST_ACCEPTED", "ITEM_OUTCOME", "REQUEST_FINALIZED");
        }
    }

    @Test
    void anEventToStateIsCheckedPerKind() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            UUID item = insertItem(c, request, 1);
            assertThat(rejected(c, eventInsert(request, null, "REQUEST_ACCEPTED", "QUEUED")).getSQLState())
                    .isEqualTo(CHECK);
            assertThat(rejected(c, eventInsert(request, item, "ITEM_OUTCOME", "PENDING")).getSQLState())
                    .as("PENDING is not an outcome").isEqualTo(CHECK);
            assertThat(rejected(c, eventInsert(request, item, "ITEM_OUTCOME", "OPEN")).getSQLState())
                    .isEqualTo(CHECK);
            assertThat(rejected(c, eventInsert(request, item, "ITEM_OUTCOME", "CLOSED")).getSQLState())
                    .isEqualTo(CHECK);
            assertThat(rejected(c, eventInsert(request, null, "REQUEST_FINALIZED", "UNRESOLVED")).getSQLState())
                    .as("an item outcome is not a request status").isEqualTo(CHECK);
            assertThat(rejected(c, eventInsert(request, null, "REQUEST_FINALIZED", "OPEN")).getSQLState())
                    .isEqualTo(CHECK);
        }
    }

    @Test
    void anEventNeedsAnExistingRequestAndItsItemMustBelongToThatRequest() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            UUID otherRequest = insertRequest(c);
            UUID item = insertItem(c, request, 1);
            assertThat(rejected(c, eventInsert(UUID.randomUUID(), null, "REQUEST_ACCEPTED", "OPEN")).getSQLState())
                    .as("no such request").isEqualTo(FOREIGN_KEY);
            assertThat(rejected(c, "INSERT INTO bulk_generation_events (request_id, kind, to_state) VALUES (NULL, "
                    + "'REQUEST_ACCEPTED', 'OPEN')").getSQLState()).isEqualTo(NOT_NULL);
            assertThat(rejected(c, eventInsert(otherRequest, item, "ITEM_OUTCOME", "QUEUED")).getSQLState())
                    .as("item of another request").isEqualTo(FOREIGN_KEY);
            assertThat(rejected(c, eventInsert(request, UUID.randomUUID(), "ITEM_OUTCOME", "QUEUED")).getSQLState())
                    .as("no such item").isEqualTo(FOREIGN_KEY);
        }
    }

    @Test
    void thePartialUniquesAllowOneOutcomeEventPerItemAndOneAcceptanceAndFinalEventPerRequest() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            UUID first = insertItem(c, request, 1);
            UUID second = insertItem(c, request, 2);
            insertEvent(c, request, null, "REQUEST_ACCEPTED", "OPEN");
            assertThat(rejected(c, eventInsert(request, null, "REQUEST_ACCEPTED", "OPEN")).getSQLState())
                    .isEqualTo(UNIQUE);
            insertEvent(c, request, first, "ITEM_OUTCOME", "REJECTED");
            assertThat(rejected(c, eventInsert(request, first, "ITEM_OUTCOME", "UNRESOLVED")).getSQLState())
                    .as("a second outcome event for the same item").isEqualTo(UNIQUE);
            insertEvent(c, request, second, "ITEM_OUTCOME", "REJECTED");
            insertEvent(c, request, null, "REQUEST_FINALIZED", "CLOSED");
            assertThat(rejected(c, eventInsert(request, null, "REQUEST_FINALIZED", "CLOSED")).getSQLState())
                    .isEqualTo(UNIQUE);
            assertThat(strings(c, "SELECT count(*) FROM bulk_generation_events WHERE request_id = '" + request + "'"))
                    .containsExactly("4");
        }
    }

    // ---- trigger 1: item transitions ----

    @Test
    void pendingMovesOnceToEachOfTheSevenOutcomesAndAnySecondMoveIsRefused() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            int position = 1;
            for (String outcome : OUTCOMES) {
                UUID item = insertItem(c, request, position++);
                execute(c, resolveSql(item, outcome));
                SQLException second = rejected(c, "UPDATE bulk_generation_items SET state = 'UNRESOLVED', "
                        + "resolved_at = clock_timestamp() WHERE id = '" + item + "'");
                assertThat(second.getSQLState()).as("second move from " + outcome).isEqualTo(TRIGGER);
                assertThat(second.getMessage()).contains("never changes");
            }
        }
    }

    @Test
    void everyFrozenColumnRejectsAChangeWhileThePendingItemIsStillPending() throws SQLException {
        Map<String, String> assignments = new LinkedHashMap<>();
        assignments.put("id", "id = '" + UUID.randomUUID() + "'");
        assignments.put("position", "position = 9");
        assignments.put("document_type_id", "document_type_id = '" + UUID.randomUUID() + "'");
        assignments.put("type_code", "type_code = 'XXX'");
        assignments.put("type_name", "type_name = 'Other'");
        assignments.put("selection_source", "selection_source = 'DEFAULTS'");
        assignments.put("target_mode", "target_mode = 'DOCUMENT', target_document_id = '" + UUID.randomUUID() + "'");
        assignments.put("target_document_id", "target_document_id = '" + UUID.randomUUID() + "'");
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            UUID otherRequest = insertRequest(c);
            UUID item = insertItem(c, request, 1);
            assignments.put("request_id", "request_id = '" + otherRequest + "'");
            for (Map.Entry<String, String> entry : assignments.entrySet()) {
                SQLException e = rejected(c, "UPDATE bulk_generation_items SET " + entry.getValue()
                        + " WHERE id = '" + item + "'");
                assertThat(e.getSQLState()).as(entry.getKey()).isEqualTo(TRIGGER);
                assertThat(e.getMessage()).as(entry.getKey()).contains("never change");
            }
            assertThat(strings(c, "SELECT position || '|' || type_code || '|' || request_id FROM bulk_generation_items "
                    + "WHERE id = '" + item + "'")).containsExactly("1|INV|" + request);
        }
    }

    @Test
    void documentAndReasonColumnsAreSetOnlyWhenPendingMovesToATerminalState() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            UUID item = insertItem(c, request, 1);
            for (String assignment : List.of("document_id = '" + UUID.randomUUID() + "'",
                    "document_id = '" + UUID.randomUUID() + "', document_number = 'D-1'")) {
                SQLException e = rejected(c, "UPDATE bulk_generation_items SET " + assignment + " WHERE id = '"
                        + item + "'");
                assertThat(e.getSQLState()).isEqualTo(TRIGGER);
                assertThat(e.getMessage()).contains("only when PENDING moves");
            }
            // PENDING cannot carry a reason or resolved_at either (the row CHECKs), and a terminal item is frozen
            execute(c, "UPDATE bulk_generation_items SET state = 'FAILED_TO_QUEUE', reason_code = "
                    + "'TRANSIENT_DATABASE_CONFLICT', resolved_at = clock_timestamp() WHERE id = '" + item + "'");
            assertThat(rejected(c, "UPDATE bulk_generation_items SET reason_code = 'UNEXPECTED_ERROR' WHERE id = '"
                    + item + "'").getSQLState()).isEqualTo(TRIGGER);
            assertThat(rejected(c, "UPDATE bulk_generation_items SET document_id = '" + UUID.randomUUID()
                    + "', document_number = 'D-2' WHERE id = '" + item + "'").getSQLState()).isEqualTo(TRIGGER);
        }
    }

    @Test
    void anUpdateThatRewritesUnchangedValuesPassesForPendingAndTerminalItems() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            UUID pending = insertItem(c, request, 1);
            UUID terminal = insertItem(c, request, 2);
            execute(c, resolveSql(terminal, "REJECTED"));
            for (UUID item : List.of(pending, terminal)) {
                execute(c, "UPDATE bulk_generation_items SET type_name = type_name, state = state, position = position "
                        + "WHERE id = '" + item + "'");
            }
        }
    }

    // ---- trigger 3: request close and the consistency guardrail ----

    @Test
    void aRequestCannotCloseWhileAnItemIsPendingAndClosesOnceItIsResolved() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            UUID item = insertItem(c, request, 1);
            SQLException e = rejected(c, closeSql(request, "CLOSED"));
            assertThat(e.getSQLState()).isEqualTo(TRIGGER);
            assertThat(e.getMessage()).contains("PENDING");
            execute(c, resolveSql(item, "IN_PROGRESS"));
            execute(c, closeSql(request, "CLOSED"));
            assertThat(strings(c, "SELECT status FROM bulk_generation_requests WHERE id = '" + request + "'"))
                    .containsExactly("CLOSED");
        }
    }

    @Test
    void theClosedStatusMustMatchTheStatusDerivedFromTheItemOutcomes() throws SQLException {
        try (Connection c = connect()) {
            // only final, non-failed outcomes -> CLOSED
            UUID plain = insertRequest(c);
            int position = 1;
            for (String outcome : List.of("QUEUED", "REQUEUED", "IN_PROGRESS", "ALREADY_EXISTS", "REJECTED")) {
                execute(c, resolveSql(insertItem(c, plain, position++), outcome));
            }
            assertThat(rejected(c, closeSql(plain, "CLOSED_WITH_QUEUING_FAILURES")).getMessage())
                    .contains("does not match");
            assertThat(rejected(c, closeSql(plain, "CLOSED_WITH_UNRESOLVED")).getSQLState()).isEqualTo(TRIGGER);
            execute(c, closeSql(plain, "CLOSED"));

            // a FAILED_TO_QUEUE item -> CLOSED_WITH_QUEUING_FAILURES
            UUID failed = insertRequest(c);
            execute(c, resolveSql(insertItem(c, failed, 1), "FAILED_TO_QUEUE"));
            assertThat(rejected(c, closeSql(failed, "CLOSED")).getSQLState()).isEqualTo(TRIGGER);
            assertThat(rejected(c, closeSql(failed, "CLOSED_WITH_UNRESOLVED")).getSQLState()).isEqualTo(TRIGGER);
            execute(c, closeSql(failed, "CLOSED_WITH_QUEUING_FAILURES"));

            // an UNRESOLVED item takes precedence, even next to a FAILED_TO_QUEUE one
            UUID unresolved = insertRequest(c);
            execute(c, resolveSql(insertItem(c, unresolved, 1), "FAILED_TO_QUEUE"));
            execute(c, resolveSql(insertItem(c, unresolved, 2), "UNRESOLVED"));
            assertThat(rejected(c, closeSql(unresolved, "CLOSED_WITH_QUEUING_FAILURES")).getSQLState())
                    .isEqualTo(TRIGGER);
            assertThat(rejected(c, closeSql(unresolved, "CLOSED")).getSQLState()).isEqualTo(TRIGGER);
            execute(c, closeSql(unresolved, "CLOSED_WITH_UNRESOLVED"));
        }
    }

    @Test
    void aClosedRequestNeedsFinalizedAtAndTheTerminalStatusIsWrittenOnce() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            execute(c, resolveSql(insertItem(c, request, 1), "QUEUED"));
            SQLException missing = rejected(c, "UPDATE bulk_generation_requests SET status = 'CLOSED' WHERE id = '"
                    + request + "'");
            assertThat(missing.getSQLState()).isEqualTo(TRIGGER);
            assertThat(missing.getMessage()).contains("finalized_at");
            assertThat(rejected(c, "UPDATE bulk_generation_requests SET finalized_at = now() WHERE id = '" + request
                    + "'").getSQLState()).as("OPEN with finalized_at").isEqualTo(CHECK);
            execute(c, closeSql(request, "CLOSED"));
            assertThat(rejected(c, closeSql(request, "CLOSED")).getSQLState()).as("rewritten with a new timestamp")
                    .isEqualTo(TRIGGER);
            assertThat(rejected(c, "UPDATE bulk_generation_requests SET shipment_number = 'X' WHERE id = '" + request
                    + "'").getMessage()).contains("never changes");
            assertThat(rejected(c, "UPDATE bulk_generation_requests SET status = 'OPEN', finalized_at = NULL "
                    + "WHERE id = '" + request + "'").getSQLState()).as("a closed request never reopens")
                    .isEqualTo(TRIGGER);
        }
    }

    @Test
    void theFinalizerOrderIsAcceptedAndARequestWithNoItemsClosesBecauseTheMinimumIsNotADatabaseRule()
            throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            UUID first = insertItem(c, request, 1);
            UUID second = insertItem(c, request, 2);
            insertEvent(c, request, null, "REQUEST_ACCEPTED", "OPEN");
            execute(c, resolveSql(first, "QUEUED"));
            insertEvent(c, request, first, "ITEM_OUTCOME", "QUEUED");
            // finalizer: resolve PENDING items, item and final events, request status last
            execute(c, "UPDATE bulk_generation_items SET state = 'UNRESOLVED', resolved_at = clock_timestamp() "
                    + "WHERE request_id = '" + request + "' AND state = 'PENDING'");
            insertEvent(c, request, second, "ITEM_OUTCOME", "UNRESOLVED");
            insertEvent(c, request, null, "REQUEST_FINALIZED", "CLOSED_WITH_UNRESOLVED");
            execute(c, closeSql(request, "CLOSED_WITH_UNRESOLVED"));

            UUID empty = insertRequest(c);
            execute(c, closeSql(empty, "CLOSED"));
            assertThat(strings(c, "SELECT status FROM bulk_generation_requests WHERE id = '" + empty + "'"))
                    .as("documented limit: a request without items is not refused by the schema")
                    .containsExactly("CLOSED");
        }
    }

    // ---- triggers 4 and 5: append-only, no deletion, no truncation ----

    @Test
    void eventsAreAppendOnlyAndNoLedgerRowCanBeDeleted() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            UUID item = insertItem(c, request, 1);
            insertEvent(c, request, null, "REQUEST_ACCEPTED", "OPEN");
            assertThat(rejected(c, "UPDATE bulk_generation_events SET to_state = 'OPEN' WHERE request_id = '"
                    + request + "'").getSQLState()).isEqualTo(TRIGGER);
            assertThat(rejected(c, "DELETE FROM bulk_generation_events WHERE request_id = '" + request + "'")
                    .getSQLState()).isEqualTo(TRIGGER);
            assertThat(rejected(c, "DELETE FROM bulk_generation_items WHERE id = '" + item + "'").getSQLState())
                    .isEqualTo(TRIGGER);
            execute(c, resolveSql(item, "REJECTED"));
            execute(c, closeSql(request, "CLOSED"));
            assertThat(rejected(c, "DELETE FROM bulk_generation_requests WHERE id = '" + request + "'")
                    .getSQLState()).isEqualTo(TRIGGER);
            assertThat(strings(c, "SELECT (SELECT count(*) FROM bulk_generation_events WHERE request_id = '" + request
                    + "') || '|' || (SELECT count(*) FROM bulk_generation_items WHERE id = '" + item
                    + "') || '|' || (SELECT count(*) FROM bulk_generation_requests WHERE id = '" + request + "')"))
                    .containsExactly("1|1|1");
        }
    }

    @Test
    void noLedgerTableCanBeTruncated() throws SQLException {
        try (Connection c = connect()) {
            UUID request = insertRequest(c);
            insertItem(c, request, 1);
            insertEvent(c, request, null, "REQUEST_ACCEPTED", "OPEN");
            for (String sql : List.of("TRUNCATE bulk_generation_events", "TRUNCATE bulk_generation_items CASCADE",
                    "TRUNCATE bulk_generation_requests CASCADE")) {
                SQLException e = rejected(c, sql);
                assertThat(e.getSQLState()).as(sql).isEqualTo(TRIGGER);
                assertThat(e.getMessage()).as(sql).contains("TRUNCATE is not allowed");
            }
            assertThat(strings(c, "SELECT count(*) FROM bulk_generation_events WHERE request_id = '" + request + "'"))
                    .containsExactly("1");
        }
    }

    @Test
    void theTriggerInventoryAndFunctionPropertiesAreAsApproved() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT t.tgname FROM pg_trigger t JOIN pg_class cl ON cl.oid = t.tgrelid "
                    + "JOIN pg_namespace n ON n.oid = cl.relnamespace WHERE n.nspname = 'edms' "
                    + "AND cl.relname LIKE 'bulk_generation_%' AND NOT t.tgisinternal ORDER BY t.tgname"))
                    .containsExactly("trg_bulk_generation_events_append_only", "trg_bulk_generation_events_no_truncate",
                            "trg_bulk_generation_items_guard", "trg_bulk_generation_items_no_delete",
                            "trg_bulk_generation_items_no_truncate", "trg_bulk_generation_requests_guard",
                            "trg_bulk_generation_requests_no_delete", "trg_bulk_generation_requests_no_truncate");
            assertThat(strings(c, "SELECT p.proname || '|' || p.prosecdef || '|' || coalesce(array_to_string("
                    + "p.proconfig, ','), '') FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace "
                    + "WHERE n.nspname = 'edms' AND p.proname LIKE 'bulk_generation_%' ORDER BY 1"))
                    .containsExactly("bulk_generation_items_guard|false|search_path=edms, pg_catalog",
                            "bulk_generation_refuse|false|search_path=edms, pg_catalog",
                            "bulk_generation_requests_guard|false|search_path=edms, pg_catalog");
        }
    }

    // ---- Policy S ----

    @Test
    void ledgerRowsStayValidAndReadableAfterTheirBusinessRecordsAreDeleted() throws SQLException {
        // own business rows, so this test cannot disturb the rows the migration test reads
        UUID type = UUID.randomUUID();
        UUID document = UUID.randomUUID();
        try (Connection c = connect()) {
            execute(c, "INSERT INTO document_types (id, code, name) VALUES ('" + type + "', 'BLP', 'Purge')");
            execute(c, "INSERT INTO generated_documents (id, document_number, document_type_id, status, file_name, "
                    + "storage_key) VALUES ('" + document + "', 'BLP-1', '" + type + "', 'DRAFT', 'f.pdf', 'k/"
                    + document + "')");
            UUID request = insertRequest(c);
            UUID item = UUID.randomUUID();
            Map<String, String> row = itemRow(item, request, 1);
            row.put("document_type_id", "'" + type + "'");
            row.put("target_mode", "'DOCUMENT'");
            row.put("target_document_id", "'" + document + "'");
            row.put("document_id", "'" + document + "'");
            row.put("document_number", "'BLP-1'");
            execute(c, insertSql("bulk_generation_items", row));
            execute(c, "DELETE FROM generated_documents WHERE id = '" + document + "'");
            execute(c, "DELETE FROM document_types WHERE id = '" + type + "'");
            assertThat(strings(c, "SELECT (SELECT count(*) FROM document_types WHERE id = '" + type
                    + "') || '|' || (SELECT count(*) FROM generated_documents WHERE id = '" + document
                    + "')")).as("the business rows are physically gone").containsExactly("0|0");
            assertThat(strings(c, "SELECT document_type_id || '|' || target_document_id || '|' || document_number "
                    + "FROM bulk_generation_items WHERE id = '" + item + "'"))
                    .containsExactly(type + "|" + document + "|BLP-1");
            execute(c, resolveSql(insertItem(c, request, 2), "REJECTED"));
        }
    }

    // ---- limits of the guardrails (SCH-9, SCH-12) ----

    @Test
    void aRestrictedApplicationRoleCanRunTheNormalFlowButCannotDeleteTruncateOrDisableTriggers()
            throws SQLException {
        try (Connection app = connectAs(APP_ROLE, APP_ROLE_PASSWORD)) {
            UUID request = insertRequest(app);
            UUID item = insertItem(app, request, 1);
            insertEvent(app, request, null, "REQUEST_ACCEPTED", "OPEN");
            execute(app, resolveSql(item, "QUEUED"));
            insertEvent(app, request, item, "ITEM_OUTCOME", "QUEUED");
            execute(app, closeSql(request, "CLOSED"));
            insertEvent(app, request, null, "REQUEST_FINALIZED", "CLOSED");
            assertThat(strings(app, "SELECT status FROM bulk_generation_requests WHERE id = '" + request + "'"))
                    .containsExactly("CLOSED");

            for (String table : List.of("bulk_generation_events", "bulk_generation_items",
                    "bulk_generation_requests")) {
                assertThat(rejected(app, "DELETE FROM " + table + " WHERE false").getSQLState())
                        .as("DELETE on " + table).isEqualTo(PRIVILEGE);
                assertThat(rejected(app, "TRUNCATE " + table + " CASCADE").getSQLState())
                        .as("TRUNCATE " + table).isEqualTo(PRIVILEGE);
                assertThat(rejected(app, "ALTER TABLE " + table + " DISABLE TRIGGER ALL").getSQLState())
                        .as("DISABLE TRIGGER on " + table).isEqualTo(PRIVILEGE);
            }
            assertThat(rejected(app, "UPDATE bulk_generation_events SET to_state = 'OPEN' WHERE false").getSQLState())
                    .as("no UPDATE privilege on events").isEqualTo(PRIVILEGE);
            assertThat(rejected(app, "DROP TRIGGER trg_bulk_generation_events_append_only ON bulk_generation_events")
                    .getSQLState()).as("only the owner drops a trigger").isEqualTo(PRIVILEGE);
        }
    }

    @Test
    void theTableOwnerCanStillDisableATriggerInsideARolledBackTransactionWhichDocumentsTheLimit()
            throws SQLException {
        UUID request;
        try (Connection c = connect()) {
            request = insertRequest(c);
            insertEvent(c, request, null, "REQUEST_ACCEPTED", "OPEN");
            assertThat(rejected(c, "DELETE FROM bulk_generation_events WHERE request_id = '" + request + "'")
                    .getSQLState()).as("enabled trigger refuses even the owner").isEqualTo(TRIGGER);
            c.setAutoCommit(false);
            try {
                execute(c, "ALTER TABLE bulk_generation_events DISABLE TRIGGER trg_bulk_generation_events_append_only");
                try (PreparedStatement ps = c.prepareStatement(
                        "DELETE FROM bulk_generation_events WHERE request_id = '" + request + "'")) {
                    assertThat(ps.executeUpdate()).as("owner deletes once the trigger is disabled").isEqualTo(1);
                }
            } finally {
                c.rollback();
                c.setAutoCommit(true);
            }
            assertThat(strings(c, "SELECT count(*) FROM bulk_generation_events WHERE request_id = '" + request + "'"))
                    .as("the rollback restored the trigger and the row").containsExactly("1");
            assertThat(strings(c, "SELECT tgenabled FROM pg_trigger WHERE tgname = "
                    + "'trg_bulk_generation_events_append_only'")).containsExactly("O");
        }
    }

    // ---- helpers: isolation ----

    private static void assertDisposableContainerDatabase() throws SQLException {
        assertThat(POSTGRES.isRunning()).as("the container started by this class is running").isTrue();
        assertThat(POSTGRES.getContainerId()).isNotBlank();
        assertThat(POSTGRES.getContainerInfo().getConfig().getLabels())
                .as("a container created by Testcontainers").containsEntry("org.testcontainers", "true");
        try (Connection c = connectPlain()) {
            assertThat(strings(c, "SELECT current_database()")).containsExactly(POSTGRES.getDatabaseName());
            assertThat(strings(c, "SELECT count(*) FROM pg_database WHERE datname NOT IN ('template0', 'template1', "
                    + "'postgres', current_database())")).as("a fresh cluster holds no other database")
                    .containsExactly("0");
        }
        System.out.println("[GATE-B] disposable database: container=" + POSTGRES.getContainerId().substring(0, 12)
                + " image=" + POSTGRES.getDockerImageName() + " host=" + POSTGRES.getHost() + " port="
                + POSTGRES.getFirstMappedPort() + " database=" + POSTGRES.getDatabaseName());
    }

    // ---- helpers: SQL builders ----

    private static Map<String, String> requestRow(UUID id, String... overrides) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("id", "'" + id + "'");
        row.put("shipment_id", "'" + UUID.randomUUID() + "'");
        row.put("shipment_number", "'SHP-1'");
        row.put("requested_by_id", "'" + UUID.randomUUID() + "'");
        row.put("requested_by_name", "'tester'");
        override(row, overrides);
        return row;
    }

    private static Map<String, String> itemRow(UUID id, UUID request, int position, String... overrides) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("id", "'" + id + "'");
        row.put("request_id", "'" + request + "'");
        row.put("position", String.valueOf(position));
        row.put("document_type_id", "'" + UUID.randomUUID() + "'");
        row.put("type_code", "'INV'");
        row.put("type_name", "'Invoice'");
        row.put("selection_source", "'EXPLICIT'");
        row.put("target_mode", "'CREATE'");
        override(row, overrides);
        return row;
    }

    private static void override(Map<String, String> row, String... overrides) {
        for (int i = 0; i < overrides.length; i += 2) {
            row.put(overrides[i], overrides[i + 1]);
        }
    }

    private static String insertSql(String table, Map<String, String> row) {
        return "INSERT INTO " + table + " (" + String.join(", ", row.keySet()) + ") VALUES ("
                + String.join(", ", row.values()) + ")";
    }

    private static String itemInsert(UUID request, int position, String... overrides) {
        return insertSql("bulk_generation_items", itemRow(UUID.randomUUID(), request, position, overrides));
    }

    private static String eventInsert(UUID request, UUID item, String kind, String toState) {
        return "INSERT INTO bulk_generation_events (request_id, item_id, kind, to_state) VALUES ('" + request + "', "
                + (item == null ? "NULL" : "'" + item + "'") + ", '" + kind + "', '" + toState + "')";
    }

    private static UUID insertRequest(Connection c) throws SQLException {
        UUID id = UUID.randomUUID();
        execute(c, insertSql("bulk_generation_requests", requestRow(id)));
        return id;
    }

    private static UUID insertItem(Connection c, UUID request, int position) throws SQLException {
        UUID id = UUID.randomUUID();
        execute(c, insertSql("bulk_generation_items", itemRow(id, request, position)));
        return id;
    }

    private static void insertEvent(Connection c, UUID request, UUID item, String kind, String toState)
            throws SQLException {
        execute(c, eventInsert(request, item, kind, toState));
    }

    /** Moves a PENDING item to a terminal outcome; QUEUED and REQUEUED carry a document, as their CHECK requires. */
    private static String resolveSql(UUID item, String outcome) {
        String document = outcome.equals("QUEUED") || outcome.equals("REQUEUED")
                ? ", document_id = '" + UUID.randomUUID() + "', document_number = 'DOC-1'" : "";
        return "UPDATE bulk_generation_items SET state = '" + outcome + "', resolved_at = clock_timestamp()"
                + document + " WHERE id = '" + item + "'";
    }

    private static String closeSql(UUID request, String status) {
        return "UPDATE bulk_generation_requests SET status = '" + status + "', finalized_at = clock_timestamp() "
                + "WHERE id = '" + request + "'";
    }

    // ---- helpers: JDBC ----

    private static void assertColumns(String table, List<String> expected) throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT column_name || '|' || data_type || '|' || coalesce("
                    + "character_maximum_length::text, '') || '|' || is_nullable FROM information_schema.columns "
                    + "WHERE table_schema = 'edms' AND table_name = '" + table + "' ORDER BY ordinal_position"))
                    .containsExactlyElementsOf(expected);
        }
    }

    /** Runs a statement that must be rejected and returns the failure; fails the test if it succeeds. */
    private static SQLException rejected(Connection c, String sql) {
        try {
            execute(c, sql);
        } catch (SQLException e) {
            return e;
        }
        throw new AssertionError("expected the statement to be rejected: " + sql);
    }

    private static Flyway flyway(String target) {
        var config = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("edms")
                .createSchemas(true)
                .locations("classpath:db/migration");
        if (target != null) {
            config.target(target);
        }
        return config.load();
    }

    private static Connection connectPlain() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection connect() throws SQLException {
        return connectAs(POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection connectAs(String user, String password) throws SQLException {
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms";
        return DriverManager.getConnection(url, user, password);
    }

    private static void execute(Connection c, String sql) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.executeUpdate();
        }
    }

    private static List<String> strings(Connection c, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }
}
