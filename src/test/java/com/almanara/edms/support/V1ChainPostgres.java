package com.almanara.edms.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;

/**
 * Spec 011 S-00 (decisions S00-D3): the v1 migration chain for new PostgreSQL tests. The database is a disposable
 * Testcontainers instance reachable on the loopback interface only; Flyway applies {@code classpath:db/migration} up to
 * target 34 (spec 015 V34). Version 33 is not on the classpath (the parked ledger, DEC-10), so it is never applied, and
 * {@link #assertAtV34} proves it. Test code only: no production configuration or migration is involved. Existing tests
 * are not retrofitted (S00-D4).
 */
public final class V1ChainPostgres {

    public static final String TARGET = "34";
    public static final String DEV_DATABASE = "almanara_edms_dev";

    private V1ChainPostgres() {
    }

    /** A {@code postgres:16-alpine} container whose port is bound to 127.0.0.1 only. */
    public static PostgreSQLContainer<?> container() {
        PostgreSQLContainer<?> container = new PostgreSQLContainer<>("postgres:16-alpine");
        container.withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                .withPortBindings(new PortBinding(Ports.Binding.bindIp("127.0.0.1"), new ExposedPort(5432))));
        return container;
    }

    /** The container's JDBC URL with {@code currentSchema=edms}, after checking it points at the local container. */
    public static String jdbcUrl(PostgreSQLContainer<?> container) {
        assertThat(container.getHost()).as("container host").isIn("localhost", "127.0.0.1");
        String url = container.getJdbcUrl();
        assertThat(url).as("JDBC URL").doesNotContain(DEV_DATABASE);
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=edms";
    }

    /** Datasource, Flyway (target 34) and JPA properties for a Spring context on the container. */
    public static List<String> properties(PostgreSQLContainer<?> container) {
        String url = jdbcUrl(container);
        return List.of(
                "spring.datasource.url=" + url,
                "spring.datasource.username=" + container.getUsername(),
                "spring.datasource.password=" + container.getPassword(),
                "spring.flyway.url=" + url,
                "spring.flyway.user=" + container.getUsername(),
                "spring.flyway.password=" + container.getPassword(),
                "spring.flyway.schemas=edms",
                "spring.flyway.create-schemas=true",
                "spring.flyway.locations=classpath:db/migration",
                "spring.flyway.target=" + TARGET,
                "spring.jpa.hibernate.ddl-auto=none",
                "spring.jpa.open-in-view=false",
                "spring.jpa.properties.hibernate.default_schema=edms");
    }

    /**
     * The database is the disposable one at exactly V34: every version 1..32 and 34 applied (33 is the parked ledger,
     * never on the classpath), no V33 row, no ledger tables.
     */
    public static void assertAtV34(DataSource dataSource) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThat(jdbc.queryForObject("select current_database()", String.class)).as("database")
                .isNotEqualTo(DEV_DATABASE);
        assertThat(jdbc.queryForObject("select max(version::int) from edms.flyway_schema_history"
                + " where success and version is not null", Integer.class)).as("max applied version").isEqualTo(34);
        assertThat(jdbc.queryForObject("select count(distinct version) from edms.flyway_schema_history"
                + " where success and version is not null", Integer.class)).as("applied versions").isEqualTo(33);
        assertThat(jdbc.queryForObject("select count(*) from edms.flyway_schema_history where version = '33'",
                Integer.class)).as("V33 rows").isZero();
        assertThat(jdbc.queryForObject("select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace"
                + " where n.nspname = 'edms' and c.relname like 'bulk\\_generation\\_%'", Integer.class))
                .as("bulk_generation_* relations").isZero();
    }
}
