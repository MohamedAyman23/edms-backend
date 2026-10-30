package com.almanara.edms.document.type;

import static org.assertj.core.api.Assertions.assertThat;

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
 * Spec 011 V29 (T003): {@code document_types.shipment_default} is a NOT NULL boolean that defaults to false; a type
 * that existed before the migration keeps its data and is not a shipment default; the whole chain applies. Skipped
 * (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class DocumentTypeShipmentDefaultMigrationPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final UUID EXISTING = UUID.randomUUID();
    private static final UUID INSERTED_AFTER = UUID.randomUUID();

    @BeforeAll
    static void migrateThroughV28ThenToLatest() throws SQLException {
        flyway("28").migrate();
        try (Connection c = connect()) {
            execute(c, "INSERT INTO document_types (id, code, name, description) "
                    + "VALUES ('" + EXISTING + "', 'OLD', 'Existing type', 'kept')");
        }
        flyway(null).migrate();
        try (Connection c = connect()) {
            execute(c, "INSERT INTO document_types (id, code, name) "
                    + "VALUES ('" + INSERTED_AFTER + "', 'NEW', 'Inserted after')");
        }
    }

    @Test
    void theColumnIsANotNullBooleanDefaultingToFalse() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT data_type || '|' || is_nullable || '|' || column_default "
                    + "FROM information_schema.columns WHERE table_schema = 'edms' "
                    + "AND table_name = 'document_types' AND column_name = 'shipment_default'"))
                    .containsExactly("boolean|NO|false");
        }
    }

    @Test
    void existingRowsArePreservedAndAreNotDefaults() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT code || '|' || name || '|' || description || '|' || shipment_default "
                    + "FROM document_types WHERE id = '" + EXISTING + "'"))
                    .containsExactly("OLD|Existing type|kept|false");
        }
    }

    @Test
    void aRowInsertedWithoutTheColumnIsNotADefault() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT shipment_default::text FROM document_types WHERE id = '" + INSERTED_AFTER + "'"))
                    .containsExactly("false");
        }
    }

    @Test
    void theWholeChainIsApplied() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT version FROM flyway_schema_history WHERE success = false")).isEmpty();
            assertThat(strings(c, "SELECT version FROM flyway_schema_history WHERE version = '29'"))
                    .containsExactly("29");
        }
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
