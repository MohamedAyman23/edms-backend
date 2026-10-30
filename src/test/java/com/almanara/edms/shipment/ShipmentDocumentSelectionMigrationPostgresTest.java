package com.almanara.edms.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.support.LoopbackContainers;

/**
 * Spec 011 V30 (T008): {@code shipment_document_selections} holds a shipment's saved document-type choice. One row
 * per (shipment, type); a shipment purge takes its selection with it; a document type that a selection references
 * cannot be purged (referenced master data is never removed); the whole chain applies on a database that already
 * had shipments and types. Skipped (not passed) when Docker is unavailable. The HTTP status of purging a referenced
 * type needs the full application and is not asserted here.
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentDocumentSelectionMigrationPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID SHIPMENT = UUID.randomUUID();
    private static final UUID OTHER_SHIPMENT = UUID.randomUUID();
    private static final UUID TYPE_A = UUID.randomUUID();
    private static final UUID TYPE_B = UUID.randomUUID();

    @BeforeAll
    static void migrateThroughV29WithDataThenToLatest() throws SQLException {
        flyway("29").migrate();
        try (Connection c = connect()) {
            execute(c, "INSERT INTO customers (id, customer_code, company_name) VALUES ('" + CUSTOMER
                    + "', 'SEL-C', 'Selection customer')");
            execute(c, "INSERT INTO shipments (id, shipment_number, customer_id) VALUES ('" + SHIPMENT
                    + "', 'SEL-1', '" + CUSTOMER + "')");
            execute(c, "INSERT INTO shipments (id, shipment_number, customer_id) VALUES ('" + OTHER_SHIPMENT
                    + "', 'SEL-2', '" + CUSTOMER + "')");
            execute(c, "INSERT INTO document_types (id, code, name) VALUES ('" + TYPE_A + "', 'SELA', 'Type A')");
            execute(c, "INSERT INTO document_types (id, code, name) VALUES ('" + TYPE_B + "', 'SELB', 'Type B')");
        }
        flyway(null).migrate();
    }

    @Test
    void theTableHasTheKeyColumnsAndTheBaseEntityColumns() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT column_name FROM information_schema.columns "
                    + "WHERE table_schema = 'edms' AND table_name = 'shipment_document_selections'"))
                    .contains("id", "shipment_id", "document_type_id", "created_at", "updated_at", "created_by",
                            "updated_by", "version", "is_active", "user_status");
            assertThat(strings(c, "SELECT column_name FROM information_schema.columns "
                    + "WHERE table_schema = 'edms' AND table_name = 'shipment_document_selections' "
                    + "AND is_nullable = 'NO' AND column_name IN ('shipment_id', 'document_type_id')"))
                    .containsExactlyInAnyOrder("shipment_id", "document_type_id");
        }
    }

    @Test
    void aShipmentAndTypePairIsUnique() throws SQLException {
        try (Connection c = connect()) {
            insertSelection(c, OTHER_SHIPMENT, TYPE_A);
            assertThatThrownBy(() -> insertSelection(c, OTHER_SHIPMENT, TYPE_A))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23505"));
            // another type for the same shipment, and the same type for another shipment, are fine
            insertSelection(c, OTHER_SHIPMENT, TYPE_B);
            insertSelection(c, SHIPMENT, TYPE_A);
            execute(c, "DELETE FROM shipment_document_selections");
        }
    }

    @Test
    void aSelectionNeedsAnExistingShipmentAndType() throws SQLException {
        try (Connection c = connect()) {
            assertThatThrownBy(() -> insertSelection(c, UUID.randomUUID(), TYPE_A))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23503"));
            assertThatThrownBy(() -> insertSelection(c, SHIPMENT, UUID.randomUUID()))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23503"));
        }
    }

    @Test
    void purgingAShipmentRemovesItsSelectionOnly() throws SQLException {
        UUID doomed = UUID.randomUUID();
        try (Connection c = connect()) {
            execute(c, "INSERT INTO shipments (id, shipment_number, customer_id) VALUES ('" + doomed
                    + "', 'SEL-DOOMED', '" + CUSTOMER + "')");
            insertSelection(c, doomed, TYPE_A);
            insertSelection(c, doomed, TYPE_B);
            insertSelection(c, SHIPMENT, TYPE_B);

            execute(c, "DELETE FROM shipments WHERE id = '" + doomed + "'");

            assertThat(strings(c, "SELECT count(*)::text FROM shipment_document_selections WHERE shipment_id = '"
                    + doomed + "'")).containsExactly("0");
            assertThat(strings(c, "SELECT count(*)::text FROM shipment_document_selections WHERE shipment_id = '"
                    + SHIPMENT + "'")).containsExactly("1");
            execute(c, "DELETE FROM shipment_document_selections");
        }
    }

    @Test
    void aTypeAnySelectionReferencesCannotBePurged() throws SQLException {
        UUID referenced = UUID.randomUUID();
        UUID unreferenced = UUID.randomUUID();
        try (Connection c = connect()) {
            execute(c, "INSERT INTO document_types (id, code, name) VALUES ('" + referenced + "', 'SELR', 'Referenced')");
            execute(c, "INSERT INTO document_types (id, code, name) VALUES ('" + unreferenced + "', 'SELU', 'Free')");
            insertSelection(c, SHIPMENT, referenced);

            assertThatThrownBy(() -> execute(c, "DELETE FROM document_types WHERE id = '" + referenced + "'"))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23503"));
            execute(c, "DELETE FROM document_types WHERE id = '" + unreferenced + "'");

            assertThat(strings(c, "SELECT count(*)::text FROM document_types WHERE id = '" + referenced + "'"))
                    .containsExactly("1");
            execute(c, "DELETE FROM shipment_document_selections");
        }
    }

    @Test
    void existingShipmentsAndTypesSurviveAndTheWholeChainIsApplied() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT shipment_number FROM shipments WHERE id IN ('" + SHIPMENT + "', '"
                    + OTHER_SHIPMENT + "') ORDER BY shipment_number")).containsExactly("SEL-1", "SEL-2");
            assertThat(strings(c, "SELECT code FROM document_types WHERE id IN ('" + TYPE_A + "', '" + TYPE_B
                    + "') ORDER BY code")).containsExactly("SELA", "SELB");
            assertThat(strings(c, "SELECT version FROM flyway_schema_history WHERE success = false")).isEmpty();
            assertThat(strings(c, "SELECT version FROM flyway_schema_history WHERE version = '30'"))
                    .containsExactly("30");
        }
    }

    private static void insertSelection(Connection c, UUID shipmentId, UUID typeId) throws SQLException {
        execute(c, "INSERT INTO shipment_document_selections (id, shipment_id, document_type_id) VALUES ('"
                + UUID.randomUUID() + "', '" + shipmentId + "', '" + typeId + "')");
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

    private static Connection connect() throws SQLException {
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms";
        return DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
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
