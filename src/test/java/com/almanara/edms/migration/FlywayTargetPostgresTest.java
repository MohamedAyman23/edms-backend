package com.almanara.edms.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;

/**
 * Spec 011 AUD-01 / D-A (FX-01): with the real application properties (default, dev and prod profiles), which set no
 * Flyway target, an empty database is migrated through every migration in db/migration: today V1-V32 and V34
 * (spec 015), with no V33 and no ledger tables (the parked C-7 ledger is retired to
 * specs/012-bulk-generation-ledger/parked-c7/; version 33 stays unused). A new
 * migration must update the expected versions below in the same change. Each case migrates its own freshly created
 * database in a disposable container bound to the loopback interface only; the migration strategy checks the database
 * identity (never almanara_edms_dev) before Flyway runs. Skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class FlywayTargetPostgresTest {

    static final String DEV_DATABASE = "almanara_edms_dev";
    private static final String EXPECTED_DATABASE_PROPERTY = "fx01.expected-database";
    /** Times the identity-checking strategy ran; reset per case so the check provably happened. */
    static final AtomicInteger STRATEGY_RUNS = new AtomicInteger();

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        loopbackOnly(POSTGRES);
    }

    /** Asserts, before Flyway runs, that the connected database is the disposable one the test created. */
    @Configuration
    static class StrategyConfig {

        @Bean
        FlywayMigrationStrategy identityCheckingStrategy(Environment env) {
            String expected = env.getRequiredProperty(EXPECTED_DATABASE_PROPERTY);
            return flyway -> {
                try (Connection c = flyway.getConfiguration().getDataSource().getConnection()) {
                    String actual = scalarString(c, "select current_database()");
                    assertThat(actual).as("database Flyway is about to migrate").isEqualTo(expected)
                            .isNotEqualTo(DEV_DATABASE);
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
                STRATEGY_RUNS.incrementAndGet();
                flyway.migrate();
            };
        }
    }

    // ---------- helpers ----------

    static void loopbackOnly(PostgreSQLContainer<?> container) {
        // the database is reachable from this machine only
        container.withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                .withPortBindings(new PortBinding(Ports.Binding.bindIp("127.0.0.1"), new ExposedPort(5432))));
    }

    /** The test must not be able to reach a developer or deployed database through its settings. */
    static void assertNoDatabaseEnvironment() {
        List<String> found = new ArrayList<>();
        System.getenv().keySet().stream()
                .filter(k -> k.toUpperCase(Locale.ROOT).startsWith("DB_")
                        || k.toUpperCase(Locale.ROOT).startsWith("SPRING_DATASOURCE_"))
                .forEach(found::add);

        assertThat(found).as("DB_* / SPRING_DATASOURCE_* environment variables").isEmpty();
    }

    static String createDatabase(PostgreSQLContainer<?> container) throws SQLException {
        assertThat(container.getHost()).as("container host").isIn("localhost", "127.0.0.1");
        String name = "fx01_" + UUID.randomUUID().toString().replace("-", "");
        assertThat(name).matches("^[a-z0-9_]+$");
        try (Connection admin = DriverManager.getConnection(container.getJdbcUrl(), container.getUsername(),
                container.getPassword()); Statement st = admin.createStatement()) {
            st.execute("CREATE DATABASE " + name);
        }
        return name;
    }

    static String jdbcUrl(PostgreSQLContainer<?> container, String database) {
        return "jdbc:postgresql://" + container.getHost() + ":" + container.getMappedPort(5432) + "/" + database;
    }

    static Connection connect(PostgreSQLContainer<?> container, String database) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(container, database), container.getUsername(),
                container.getPassword());
    }

    static String scalarString(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertThat(rs.next()).as(sql).isTrue();
            return rs.getString(1);
        }
    }

    static long scalarLong(Connection c, String sql) throws SQLException {
        return Long.parseLong(scalarString(c, sql));
    }

    static List<Integer> successfulVersions(Connection c) throws SQLException {
        List<Integer> versions = new ArrayList<>();
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("select version::int from edms.flyway_schema_history"
                        + " where success and version is not null order by 1")) {
            while (rs.next()) {
                versions.add(rs.getInt(1));
            }
        }
        return versions;
    }

    static long bulkGenerationRelations(Connection c) throws SQLException {
        return scalarLong(c, "select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace"
                + " where n.nspname = 'edms' and c.relname like 'bulk\\_generation\\_%'");
    }

    /** The real application properties for the profile, pointed at the given disposable database. */
    static ApplicationContextRunner runner(PostgreSQLContainer<?> container, String database, String profile) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class))
                .withUserConfiguration(StrategyConfig.class)
                .withPropertyValues(
                        "spring.datasource.url=" + jdbcUrl(container, database),
                        "spring.datasource.username=" + container.getUsername(),
                        "spring.datasource.password=" + container.getPassword(),
                        EXPECTED_DATABASE_PROPERTY + "=" + database);
        return "default".equals(profile) ? runner : runner.withPropertyValues("spring.profiles.active=" + profile);
    }

    // ---------- the test ----------

    @ParameterizedTest
    @ValueSource(strings = {"default", "dev", "prod"})
    void freshDatabaseStopsAt32(String profile) throws Exception {
        assertNoDatabaseEnvironment();
        String database = createDatabase(POSTGRES);

        try (Connection c = connect(POSTGRES, database)) {
            assertThat(scalarString(c, "select current_database()")).isEqualTo(database).isNotEqualTo(DEV_DATABASE);
            assertThat(scalarString(c, "select to_regclass('edms.flyway_schema_history')"))
                    .as("history table before").isNull();
        }

        STRATEGY_RUNS.set(0);
        boolean defaults = "default".equals(profile);
        runner(POSTGRES, database, profile).run(ctx -> {
            assertThat(ctx).hasNotFailed();
            // the profile files were really loaded: values that differ between the base file and the profiles
            if (defaults) {
                assertThat(ctx.getEnvironment().getActiveProfiles()).as("active profiles").isEmpty();
            } else {
                assertThat(ctx.getEnvironment().getActiveProfiles()).as("active profiles").contains(profile);
            }
            assertThat(ctx.getEnvironment().getProperty("spring.jpa.hibernate.ddl-auto")).as("ddl-auto")
                    .isEqualTo("prod".equals(profile) ? "none" : "validate");
            assertThat(ctx.getEnvironment().getProperty("spring.jpa.show-sql")).as("show-sql")
                    .isEqualTo(defaults ? null : "dev".equals(profile) ? "true" : "false");
            assertThat(ctx.getEnvironment().getProperty("spring.flyway.target")).as("spring.flyway.target").isNull();
        });

        assertThat(STRATEGY_RUNS.get()).as("identity-checking strategy invocations").isEqualTo(1);

        try (Connection c = connect(POSTGRES, database)) {
            assertThat(scalarLong(c, "select max(version::int) from edms.flyway_schema_history"
                    + " where success and version is not null")).as("max applied version").isEqualTo(34);
            assertThat(successfulVersions(c)).as("applied versions, each once")
                    .containsExactlyElementsOf(java.util.stream.Stream.concat(IntStream.rangeClosed(1, 32).boxed(),
                            java.util.stream.Stream.of(34)).toList());
            assertThat(scalarLong(c, "select count(*) from edms.flyway_schema_history where version = '33'"))
                    .as("V33 rows").isZero();
            assertThat(bulkGenerationRelations(c)).as("bulk_generation_* relations in edms").isZero();
        }
    }
}
