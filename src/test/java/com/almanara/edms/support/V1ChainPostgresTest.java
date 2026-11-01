package com.almanara.edms.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Spec 011 S-00: the helper's properties migrate a disposable database to exactly the target (V38), and its assertion
 * fails on a database that is not at it. Skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class V1ChainPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class))
                .withPropertyValues(V1ChainPostgres.properties(POSTGRES).toArray(String[]::new));
    }

    @Test
    void theChainStopsAtTheTargetAndTheAssertionHolds() {
        runner().run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(Flyway.class).getConfiguration().getTarget())
                    .isEqualTo(MigrationVersion.fromVersion(V1ChainPostgres.TARGET));
            V1ChainPostgres.assertAtTarget(ctx.getBean(DataSource.class));
        });
    }

    @Test
    void theAssertionFailsWhenTheChainIsNotAtTheTarget() {
        runner().run(ctx -> {
            DataSource dataSource = ctx.getBean(DataSource.class);
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            // each fault trips exactly one check and is undone in finally; the description names the check that fired
            assertRejected(dataSource, jdbc, historyRow("99", true),
                    "delete from edms.flyway_schema_history where version = '99'", "[max applied version]");
            assertRejected(dataSource, jdbc, "update edms.flyway_schema_history set success = false where version = '5'",
                    "update edms.flyway_schema_history set success = true where version = '5'", "[applied versions]");
            assertRejected(dataSource, jdbc, historyRow("33", false),
                    "delete from edms.flyway_schema_history where version = '33'", "[V33 rows]");
            assertRejected(dataSource, jdbc, "create table edms.bulk_generation_probe (id int)",
                    "drop table edms.bulk_generation_probe", "[bulk_generation_* relations]");
            V1ChainPostgres.assertAtTarget(dataSource);
        });
    }

    private static String historyRow(String version, boolean success) {
        return "insert into edms.flyway_schema_history (installed_rank, version, description, type, script, checksum,"
                + " installed_by, execution_time, success) select max(installed_rank) + 1, '" + version + "', 'x',"
                + " 'SQL', 'x', 0, 'test', 0, " + success + " from edms.flyway_schema_history";
    }

    private static void assertRejected(DataSource dataSource, JdbcTemplate jdbc, String fault, String undo,
            String check) {
        jdbc.execute(fault);
        try {
            assertThatThrownBy(() -> V1ChainPostgres.assertAtTarget(dataSource)).isInstanceOf(AssertionError.class)
                    .hasMessageContaining(check);
        } finally {
            jdbc.execute(undo);
        }
    }

    @Test
    void theJdbcUrlIsLocalAndUsesTheEdmsSchema() {
        assertThat(V1ChainPostgres.jdbcUrl(POSTGRES)).startsWith("jdbc:postgresql://").contains("currentSchema=edms")
                .doesNotContain(V1ChainPostgres.DEV_DATABASE);
    }
}
