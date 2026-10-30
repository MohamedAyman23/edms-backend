package com.almanara.edms.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.support.LoopbackContainers;

/**
 * Spec 010 US5 (spec 009 T019-T021): an empty database migrates to the latest version with exactly one applied
 * migration per version, and the two admin-only permissions added along the way (V19, V23) end up granted to
 * ADMINISTRATOR only. It does not pin the latest version, so later migrations keep it valid. Skipped (not passed)
 * when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class FlywayMigrationOrderPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static Flyway flyway;

    @BeforeAll
    static void migrateEmptyDatabase() {
        flyway = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("edms")
                .createSchemas(true)
                .locations("classpath:db/migration")
                .load();
        flyway.migrate();
    }

    @Test
    void everyVersionIsAppliedExactlyOnce() throws SQLException {
        try (Connection c = connect()) {
            // flyway_schema_history is the applied record: no version appears twice, none failed
            assertThat(strings(c, "SELECT version FROM flyway_schema_history WHERE version IS NOT NULL "
                    + "GROUP BY version HAVING count(*) > 1")).isEmpty();
            assertThat(strings(c, "SELECT version FROM flyway_schema_history WHERE NOT success")).isEmpty();

            List<String> applied = strings(c,
                    "SELECT version FROM flyway_schema_history WHERE version IS NOT NULL");
            List<String> resolved = Arrays.stream(flyway.info().all())
                    .map(MigrationInfo::getVersion)
                    .filter(java.util.Objects::nonNull) // the schema-creation entry has no version
                    .map(MigrationVersion::getVersion)
                    .toList();
            assertThat(applied).containsExactlyInAnyOrderElementsOf(resolved);
        }
    }

    @Test
    void theSchemaIsAtTheNewestMigrationAndVersion24IsApplied() throws SQLException {
        MigrationInfo current = flyway.info().current();
        MigrationInfo newest = Arrays.stream(flyway.info().all())
                .reduce((first, second) -> second).orElseThrow();
        assertThat(current.getVersion()).isEqualTo(newest.getVersion());
        assertThat(flyway.info().pending()).isEmpty();
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT version FROM flyway_schema_history WHERE version = '24' AND success"))
                    .containsExactly("24");
        }
    }

    @Test
    void activePartnerEmailsAreUniqueThroughPartialUniqueIndexes() throws SQLException {
        // BR-039 (V26 to V28): unique among ACTIVE rows with a non-blank e-mail (String.isBlank()), exact match
        try (Connection c = connect()) {
            for (String[] expected : new String[][] {
                    {"customers", "uk_customers_email_active"},
                    {"suppliers", "uk_suppliers_email_active"},
                    {"freight_forwarders", "uk_freight_forwarders_email_active"}}) {
                List<String> definition = strings(c, "SELECT indexdef FROM pg_indexes WHERE schemaname = 'edms' "
                        + "AND tablename = '" + expected[0] + "' AND indexname = '" + expected[1] + "'");
                assertThat(definition).as(expected[1]).hasSize(1);
                assertThat(definition.get(0)).contains("CREATE UNIQUE INDEX").contains("(email)")
                        .contains("is_active = true").contains("email IS NOT NULL").contains("!~");
            }
        }
    }

    @Test
    void employeeSensitiveReadIsGrantedToAdministratorOnly() throws SQLException {
        assertGrantedToAdministratorOnly("EMPLOYEE_SENSITIVE_READ");
    }

    @Test
    void systemMetricsReadIsGrantedToAdministratorOnly() throws SQLException {
        assertGrantedToAdministratorOnly("SYSTEM_METRICS_READ");
    }

    private static void assertGrantedToAdministratorOnly(String permission) throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT name FROM permissions WHERE is_active AND name = '" + permission + "'"))
                    .containsExactly(permission);
            // ordinary roles exist, so "ADMINISTRATOR only" is a real restriction
            assertThat(strings(c, "SELECT name FROM roles WHERE name <> 'ADMINISTRATOR'")).isNotEmpty();
            assertThat(strings(c, """
                    SELECT r.name FROM role_permissions rp
                    JOIN roles r ON r.id = rp.role_id
                    JOIN permissions p ON p.id = rp.permission_id
                    WHERE p.name = '%s'""".formatted(permission)))
                    .containsExactly("ADMINISTRATOR");
        }
    }

    private static Connection connect() throws SQLException {
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms";
        return DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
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
