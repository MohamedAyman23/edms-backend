package com.almanara.edms.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.support.LoopbackContainers;

/**
 * V35 (stable system-role identity, SHIPMENT_PURGE holder check) and V36 (durable storage cleanups) on disposable
 * PostgreSQL databases bound to 127.0.0.1, never the dev database. Skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class RoleSystemKeyMigrationPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @BeforeAll
    static void migrate() {
        flyway(POSTGRES.getJdbcUrl(), null).migrate();
    }

    @Test
    void theSeededAdministratorIsTheOnlySystemRole() throws SQLException {
        assertThat(rows("SELECT name || '=' || coalesce(system_key, '-') FROM roles ORDER BY name"))
                .containsExactly("ADMINISTRATOR=ADMINISTRATOR", "DOCUMENTATION=-", "FINANCE=-", "LOGISTICS=-",
                        "MANAGEMENT=-", "SALES=-");
    }

    @Test
    void shipmentPurgeIsHeldByTheSystemRoleOnly() throws SQLException {
        assertThat(rows("""
                SELECT coalesce(r.system_key, 'custom:' || r.name) FROM role_permissions rp
                JOIN roles r ON r.id = rp.role_id JOIN permissions p ON p.id = rp.permission_id
                WHERE p.name = 'SHIPMENT_PURGE'""")).containsExactly("ADMINISTRATOR");
    }

    /** The display name changes freely; the key does not follow it, and a new role taking the old name gets none. */
    @Test
    void theKeyIsImmutableAndIndependentOfTheDisplayName() throws SQLException {
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try (Statement st = c.createStatement()) {
                st.executeUpdate("UPDATE roles SET name = 'Company Administrators' WHERE system_key = 'ADMINISTRATOR'");
                st.executeUpdate("INSERT INTO roles(id, name) VALUES ('" + UUID.randomUUID() + "', 'ADMINISTRATOR')");
                assertThat(rows(c, "SELECT name || '=' || coalesce(system_key, '-') FROM roles "
                        + "WHERE name IN ('ADMINISTRATOR', 'Company Administrators') ORDER BY name"))
                        .containsExactly("ADMINISTRATOR=-", "Company Administrators=ADMINISTRATOR");
            } finally {
                c.rollback();
            }
        }
        assertRefused("UPDATE roles SET system_key = NULL WHERE system_key = 'ADMINISTRATOR'", "immutable");
        assertRefused("UPDATE roles SET system_key = 'ADMINISTRATOR' WHERE name = 'SALES'", "immutable");
        assertRefused("DELETE FROM roles WHERE system_key = 'ADMINISTRATOR'", "cannot be deleted");
        assertRefused("INSERT INTO roles(id, name, system_key) VALUES ('" + UUID.randomUUID()
                + "', 'SECOND', 'ADMINISTRATOR')", "uk_roles_system_key");
        assertRefused("INSERT INTO roles(id, name, system_key) VALUES ('" + UUID.randomUUID()
                + "', 'OTHER', 'SUPER_ADMIN')", "ck_roles_system_key");
        // a custom role can still be deleted
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try (Statement st = c.createStatement()) {
                assertThat(st.executeUpdate("DELETE FROM roles WHERE name = 'SALES'")).isEqualTo(1);
            } finally {
                c.rollback();
            }
        }
    }

    @Test
    void theCleanupTableAcceptsOnlyConsistentStates() throws SQLException {
        String id = UUID.randomUUID().toString();
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try (Statement st = c.createStatement()) {
                st.executeUpdate("INSERT INTO government_file_storage_cleanups(id, storage_key, reason) VALUES ('" + id
                        + "', 'k', 'SHIPMENT_PURGE')");
                assertThat(rows(c, "SELECT status || ':' || attempts FROM government_file_storage_cleanups"))
                        .containsExactly("PENDING:0");
            } finally {
                c.rollback();
            }
        }
        assertRefused("INSERT INTO government_file_storage_cleanups(storage_key, reason, status) "
                + "VALUES ('k', 'SHIPMENT_PURGE', 'COMPLETED')", "ck_gf_cleanups_completed");
        assertRefused("INSERT INTO government_file_storage_cleanups(storage_key, reason) VALUES ('k', 'OTHER')",
                "ck_gf_cleanups_reason");
    }

    /**
     * A database where a custom role already holds SHIPMENT_PURGE is not changed silently: V35 stops, names the
     * role, and rolls back completely, so the grant is still there for the owner to remediate.
     */
    @Test
    void aCustomRoleHoldingShipmentPurgeStopsTheMigrationWithoutChangingAnything() throws SQLException {
        try (Connection admin = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword()); Statement st = admin.createStatement()) {
            st.execute("CREATE DATABASE v35_conflict");
        }
        String url = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/v35_conflict");
        flyway(url, "34").migrate();
        try (Connection c = DriverManager.getConnection(withSchema(url), POSTGRES.getUsername(),
                POSTGRES.getPassword()); Statement st = c.createStatement()) {
            st.executeUpdate("INSERT INTO roles(id, name) VALUES ('" + UUID.randomUUID() + "', 'WAREHOUSE PURGERS')");
            st.executeUpdate("""
                    INSERT INTO role_permissions(role_id, permission_id)
                    SELECT r.id, p.id FROM roles r, permissions p
                    WHERE r.name = 'WAREHOUSE PURGERS' AND p.name = 'SHIPMENT_PURGE'""");
        }

        assertThatThrownBy(() -> flyway(url, null).migrate()).isInstanceOf(FlywayException.class)
                .hasMessageContaining("WAREHOUSE PURGERS")
                .hasMessageContaining("SHIPMENT_PURGE may be held only by the ADMINISTRATOR system role");

        try (Connection c = DriverManager.getConnection(withSchema(url), POSTGRES.getUsername(),
                POSTGRES.getPassword())) {
            assertThat(rows(c, "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'edms' "
                    + "AND table_name = 'roles' AND column_name = 'system_key'")).containsExactly("0");
            assertThat(rows(c, """
                    SELECT r.name FROM role_permissions rp JOIN roles r ON r.id = rp.role_id
                    JOIN permissions p ON p.id = rp.permission_id
                    WHERE p.name = 'SHIPMENT_PURGE' ORDER BY r.name""")).containsExactly("ADMINISTRATOR",
                    "WAREHOUSE PURGERS");
            assertThat(rows(c, "SELECT max(version::int) FROM flyway_schema_history WHERE success"))
                    .containsExactly("34");
        }
    }

    private static Flyway flyway(String url, String target) {
        var config = Flyway.configure().dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("edms").createSchemas(true).locations("classpath:db/migration");
        if (target != null) {
            config.target(target);
        }
        return config.load();
    }

    private static void assertRefused(String sql, String message) {
        assertThatThrownBy(() -> {
            try (Connection c = connect(); Statement st = c.createStatement()) {
                st.executeUpdate(sql);
            }
        }).isInstanceOf(SQLException.class).hasMessageContaining(message);
    }

    private static List<String> rows(String sql) throws SQLException {
        try (Connection c = connect()) {
            return rows(c, sql);
        }
    }

    private static List<String> rows(Connection c, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(withSchema(POSTGRES.getJdbcUrl()), POSTGRES.getUsername(),
                POSTGRES.getPassword());
    }

    private static String withSchema(String url) {
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=edms";
    }
}
