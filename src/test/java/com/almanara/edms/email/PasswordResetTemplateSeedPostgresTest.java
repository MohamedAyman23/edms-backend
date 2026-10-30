package com.almanara.edms.email;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.support.LoopbackContainers;

/**
 * Runs the V15 password_reset seed against a real PostgreSQL.
 * Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class PasswordResetTemplateSeedPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> FRESH = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Container
    private static final PostgreSQLContainer<?> CUSTOMISED = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Test
    void freshInstallGetsDefaultTemplate() throws SQLException {
        flyway(FRESH, null).migrate();

        try (Connection c = connect(FRESH)) {
            String[] row = template(c);
            assertThat(row).isNotNull();
            assertThat(row[0]).isEqualTo("Almanara EDMS - Password Reset");
            assertThat(row[1]).contains("{{fullName}}", "{{resetLink}}");
            assertThat(row[2]).isEqualTo("true");
            // only the two supported variables are used
            assertThat(row[1].replace("{{fullName}}", "").replace("{{resetLink}}", "")).doesNotContain("{{");
        }
    }

    @Test
    void existingCustomisedTemplateIsPreserved() throws SQLException {
        flyway(CUSTOMISED, "14").migrate();
        try (Connection c = connect(CUSTOMISED);
                PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO email_templates (name, subject, body, description) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, "password_reset");
            ps.setString(2, "Custom subject");
            ps.setString(3, "<p>Custom {{resetLink}}</p>");
            ps.setString(4, "customised by admin");
            ps.executeUpdate();
        }

        flyway(CUSTOMISED, null).migrate();

        try (Connection c = connect(CUSTOMISED)) {
            String[] row = template(c);
            assertThat(row[0]).isEqualTo("Custom subject");
            assertThat(row[1]).isEqualTo("<p>Custom {{resetLink}}</p>");
            try (var st = c.createStatement();
                    ResultSet rs = st.executeQuery("SELECT count(*) FROM email_templates WHERE name = 'password_reset'")) {
                rs.next();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }
        }
    }

    /** {subject, body, is_active} of the password_reset row, or null. */
    private static String[] template(Connection c) throws SQLException {
        try (var st = c.createStatement();
                ResultSet rs = st.executeQuery(
                        "SELECT subject, body, is_active FROM email_templates WHERE name = 'password_reset'")) {
            return rs.next() ? new String[] { rs.getString(1), rs.getString(2), rs.getString(3).equals("t") ? "true" : "false" }
                    : null;
        }
    }

    private static Flyway flyway(PostgreSQLContainer<?> db, String target) {
        var config = Flyway.configure()
                .dataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword())
                .schemas("edms")
                .createSchemas(true)
                .locations("classpath:db/migration");
        if (target != null) {
            config.target(target);
        }
        return config.load();
    }

    private static Connection connect(PostgreSQLContainer<?> db) throws SQLException {
        String url = db.getJdbcUrl() + (db.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms";
        return DriverManager.getConnection(url, db.getUsername(), db.getPassword());
    }
}
