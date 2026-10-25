package com.almanara.edms.migration;

import static com.almanara.edms.migration.FlywayTargetPostgresTest.DEV_DATABASE;
import static com.almanara.edms.migration.FlywayTargetPostgresTest.assertNoDatabaseEnvironment;
import static com.almanara.edms.migration.FlywayTargetPostgresTest.connect;
import static com.almanara.edms.migration.FlywayTargetPostgresTest.createDatabase;
import static com.almanara.edms.migration.FlywayTargetPostgresTest.jdbcUrl;
import static com.almanara.edms.migration.FlywayTargetPostgresTest.loopbackOnly;
import static com.almanara.edms.migration.FlywayTargetPostgresTest.runner;
import static com.almanara.edms.migration.FlywayTargetPostgresTest.scalarLong;
import static com.almanara.edms.migration.FlywayTargetPostgresTest.scalarString;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * PARKED (V33 / C-7, DEC-10): not part of the v1 tree. It exists only while the V33 bulk-generation ledger migration
 * is parked in the working tree, and is removed or adopted together with V33 (P-01). It shows that
 * {@code spring.flyway.target=32} neither undoes nor downgrades a disposable database that is already at V33, and that
 * the V33 file stays where DEC-10 recorded it. Same safety rules as {@link FlywayTargetPostgresTest}: loopback-only
 * disposable container, freshly created database, identity checked before any migration. Skipped (not passed)
 * without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class FlywayTargetAlreadyAtV33ParkedPostgresTest {

    private static final String V33_FILE = "V33__create_bulk_generation_ledger.sql";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        loopbackOnly(POSTGRES);
    }

    /** installed_rank, version and checksum of every history row: what a later startup must leave untouched. */
    private static List<String> historySnapshot(Connection c) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("select installed_rank, version, checksum, success"
                        + " from edms.flyway_schema_history order by installed_rank")) {
            while (rs.next()) {
                rows.add(rs.getInt(1) + "|" + rs.getString(2) + "|" + rs.getObject(3) + "|" + rs.getBoolean(4));
            }
        }
        return rows;
    }

    private static long bulkGenerationTables(Connection c) throws SQLException {
        return scalarLong(c, "select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace"
                + " where n.nspname = 'edms' and c.relkind = 'r' and c.relname like 'bulk\\_generation\\_%'");
    }

    @Test
    void databaseAlreadyAt33IsNotDowngraded() throws Exception {
        assertNoDatabaseEnvironment();
        String database = createDatabase(POSTGRES);

        try (Connection c = connect(POSTGRES, database)) {
            assertThat(scalarString(c, "select current_database()")).isEqualTo(database).isNotEqualTo(DEV_DATABASE);
            assertThat(scalarString(c, "select to_regclass('edms.flyway_schema_history')"))
                    .as("history table before").isNull();
        }

        // plain Flyway without a target takes the disposable database to V33
        Flyway.configure()
                .dataSource(jdbcUrl(POSTGRES, database), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("edms").createSchemas(true).locations("classpath:db/migration")
                .load().migrate();

        List<String> before;
        try (Connection c = connect(POSTGRES, database)) {
            assertThat(scalarLong(c, "select max(version::int) from edms.flyway_schema_history"
                    + " where success and version is not null")).as("max version after plain Flyway").isEqualTo(33);
            assertThat(bulkGenerationTables(c)).as("bulk_generation_* tables before").isEqualTo(3);
            before = historySnapshot(c);
        }

        // the real application properties (target 32) start against it without failing or changing anything
        FlywayTargetPostgresTest.STRATEGY_RUNS.set(0);
        runner(POSTGRES, database, "default").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            Flyway flyway = ctx.getBean(Flyway.class);
            assertThat(flyway.getConfiguration().getTarget()).as("configured target")
                    .isEqualTo(MigrationVersion.fromVersion("32"));
            assertThat(flyway.info().current()).as("current migration").isNotNull();
            assertThat(flyway.info().current().getVersion()).as("current version")
                    .isEqualTo(MigrationVersion.fromVersion("33"));
            assertThat(flyway.info().pending()).as("pending migrations").isEmpty();
        });
        assertThat(FlywayTargetPostgresTest.STRATEGY_RUNS.get()).as("identity-checking strategy invocations")
                .isEqualTo(1);

        try (Connection c = connect(POSTGRES, database)) {
            assertThat(historySnapshot(c)).as("history rows (rank, version, checksum)").isEqualTo(before);
            assertThat(scalarLong(c, "select max(version::int) from edms.flyway_schema_history"
                    + " where success and version is not null")).as("max version after startup").isEqualTo(33);
            assertThat(bulkGenerationTables(c)).as("bulk_generation_* tables after").isEqualTo(3);
        }
    }

    @Test
    void v33FilePresentAtRecordedPath() {
        assertThat(Path.of("src/main/resources/db/migration", V33_FILE)).as("DEC-10: V33 stays where it was recorded")
                .isRegularFile();
        assertThat(new ClassPathResource("db/migration/" + V33_FILE).exists()).as("V33 on the classpath").isTrue();
    }
}
