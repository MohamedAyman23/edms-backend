package com.almanara.edms.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.support.LoopbackContainers;

/**
 * Runs the V16 audit-log cleanup against a real PostgreSQL.
 * Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class AuditLogSecretCleanupPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static UUID createRow;
    private static UUID updateRow;
    private static UUID notJsonRow;
    private static UUID cleanRow;

    private static final String CREATE_NEW = "{\"username\":\"jane\",\"password\":\"S3cret-Passw0rd!\",\"fullName\":\"Jane\"}";
    private static final String UPDATE_OLD = "{\"id\":\"1\",\"passwordHash\":\"$2a$10$abc\\\"def\\\\ghi\",\"roles\":[]}";
    private static final String NOT_JSON = "free text password: \"not-a-json-pair\" {broken";
    private static final String CLEAN = "{\"name\":\"Acme\",\"passwordPolicy\":\"strong\"}";

    @BeforeAll
    static void migrateAndSeed() throws SQLException {
        flyway("15").migrate();
        try (Connection c = connect()) {
            createRow = insert(c, "User", "CREATE", null, CREATE_NEW);
            updateRow = insert(c, "User", "UPDATE", UPDATE_OLD, CREATE_NEW);
            notJsonRow = insert(c, "Misc", "UPDATE", NOT_JSON, NOT_JSON);
            cleanRow = insert(c, "Customer", "UPDATE", CLEAN, CLEAN);
        }
        flyway(null).migrate();
    }

    @Test
    void passwordsAndHashesAreRedactedAndOtherContentIsKept() throws SQLException {
        try (Connection c = connect()) {
            String created = value(c, createRow, "new_value");
            assertThat(created).doesNotContain("S3cret-Passw0rd!");
            assertThat(created).isEqualTo("{\"username\":\"jane\",\"password\":\"[REDACTED]\",\"fullName\":\"Jane\"}");

            // a hash containing escaped quote and backslash is replaced whole
            String oldValue = value(c, updateRow, "old_value");
            assertThat(oldValue).doesNotContain("$2a$10$abc").doesNotContain("ghi");
            assertThat(oldValue).isEqualTo("{\"id\":\"1\",\"passwordHash\":\"[REDACTED]\",\"roles\":[]}");
            assertThat(value(c, updateRow, "new_value")).doesNotContain("S3cret-Passw0rd!");
        }
    }

    @Test
    void rowsWithoutSecretsAndNonJsonTextAreUntouched() throws SQLException {
        try (Connection c = connect()) {
            assertThat(value(c, cleanRow, "old_value")).isEqualTo(CLEAN);
            assertThat(value(c, cleanRow, "new_value")).isEqualTo(CLEAN);
            assertThat(value(c, notJsonRow, "old_value")).isEqualTo(NOT_JSON);
            assertThat(value(c, createRow, "old_value")).isNull();
        }
    }

    private static UUID insert(Connection c, String type, String action, String oldValue, String newValue)
            throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO audit_logs (id, entity_type, entity_id, action, old_value, new_value) VALUES (?,?,?,?,?,?)")) {
            ps.setObject(1, id);
            ps.setString(2, type);
            ps.setString(3, "e-" + id.toString().substring(0, 8));
            ps.setString(4, action);
            ps.setString(5, oldValue);
            ps.setString(6, newValue);
            ps.executeUpdate();
        }
        return id;
    }

    private static String value(Connection c, UUID id, String column) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT " + column + " FROM audit_logs WHERE id = ?")) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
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
}
