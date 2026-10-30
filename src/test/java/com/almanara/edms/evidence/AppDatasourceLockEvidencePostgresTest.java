package com.almanara.edms.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.Callable;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.ClockConfig;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.numbering.NumberingConfigurationMapperImpl;
import com.almanara.edms.document.numbering.NumberingConfigurationRepository;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.type.DocumentTypeMapperImpl;
import com.almanara.edms.document.type.DocumentTypeService;
import com.almanara.edms.support.LoopbackContainers;

import jakarta.persistence.EntityManager;

/**
 * Spec 011 S1 evidence (E2): application-level facts about the real DataSource / JPA stack of this project, observed
 * with the existing beans only (no X2 component exists). Characterization: it records the effective isolation and which
 * exception type a lock-timeout (SQLSTATE 55P03) surfaces as on each existing access path.
 * <p>
 * A path through {@code NumberingService} is the real bean; the repository path uses {@link
 * NumberingConfigurationRepository#findByIdForUpdate} as a stand-in for {@code ShipmentRepository.findByIdForUpdate}
 * (same Spring Data {@code @Lock(PESSIMISTIC_WRITE)} mechanism, different entity): limited evidence for the shipment lock.
 */
@Testcontainers(disabledWithoutDocker = true)
class AppDatasourceLockEvidencePostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, NumberingService.class,
            NumberingConfigurationMapperImpl.class, DocumentTypeService.class, DocumentTypeMapperImpl.class })
    static class TestConfig {

        @Bean
        AuditLogService auditLogService() {
            return mock(AuditLogService.class);
        }

        @Bean
        DocumentCodeGenerator documentCodeGenerator() {
            return mock(DocumentCodeGenerator.class);
        }
    }

    private ApplicationContextRunner runner(String... extra) {
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms";
        ApplicationContextRunner base = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues("spring.datasource.url=" + url,
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.schemas=edms", "spring.flyway.create-schemas=true",
                        "spring.flyway.locations=classpath:db/migration", "spring.jpa.hibernate.ddl-auto=none",
                        "spring.jpa.properties.hibernate.default_schema=edms");
        return extra.length == 0 ? base : base.withPropertyValues(extra);
    }

    /** A test-only session lock_timeout for the translation tests; the isolation test uses none. */
    private ApplicationContextRunner timeoutRunner() {
        return runner("spring.datasource.hikari.connection-init-sql=SET lock_timeout = '1500ms'");
    }

    @Test
    void theApplicationDatasourceRunsAtReadCommitted() {
        runner().run(context -> {
            DataSource ds = context.getBean(DataSource.class);
            PlatformTransactionManager tm = context.getBean(PlatformTransactionManager.class);
            EntityManager em = context.getBean(EntityManager.class);
            int jdbc;
            try (Connection c = ds.getConnection()) {
                jdbc = c.getTransactionIsolation();
            }
            String inTx = new TransactionTemplate(tm).execute(status -> String.valueOf(
                    em.createNativeQuery("SELECT current_setting('transaction_isolation')").getSingleResult()));
            String lockTimeout = new TransactionTemplate(tm).execute(status -> String.valueOf(
                    em.createNativeQuery("SELECT current_setting('lock_timeout')").getSingleResult()));
            System.out.println("[S1-EVIDENCE] E2 datasource=" + ds.getClass().getSimpleName() + " jdbcIsolation=" + jdbc
                    + " (2=READ_COMMITTED) inTx=" + inTx + " lock_timeout=" + lockTimeout + " server="
                    + POSTGRES.getDockerImageName());
            assertThat(inTx).isEqualTo("read committed");
            assertThat(jdbc).isEqualTo(Connection.TRANSACTION_READ_COMMITTED);
        });
    }

    @Test
    void lockTimeoutThroughTheSpringDataPessimisticWriteRepositoryPath() {
        timeoutRunner().run(context -> {
            UUID configId = newConfiguration(uniqueCode("R"));
            try (Connection blocker = holdRow(configId)) {
                Throwable t = thrown(() -> new TransactionTemplate(context.getBean(PlatformTransactionManager.class))
                        .execute(status -> context.getBean(NumberingConfigurationRepository.class)
                                .findByIdForUpdate(configId)));
                report("repository findByIdForUpdate (PESSIMISTIC_WRITE)", t);
                assertThat(sqlState(t)).as("root SQLSTATE").isEqualTo("55P03");
            }
        });
    }

    @Test
    void lockTimeoutThroughTheRealNumberingServiceEntityManagerNativePath() {
        timeoutRunner().run(context -> {
            String code = uniqueCode("N");
            UUID configId = newConfiguration(code);
            try (Connection blocker = holdRow(configId)) {
                Throwable t = thrown(() -> context.getBean(NumberingService.class).generateNextNumber(code));
                report("NumberingService.generateNextNumber (EntityManager native UPDATE)", t);
                assertThat(sqlState(t)).as("root SQLSTATE").isEqualTo("55P03");
            }
        });
    }

    @Test
    void lockTimeoutThroughAnEntityManagerNativeSelectForUpdateInATransactionTemplate() {
        timeoutRunner().run(context -> {
            UUID configId = newConfiguration(uniqueCode("E"));
            EntityManager em = context.getBean(EntityManager.class);
            try (Connection blocker = holdRow(configId)) {
                Throwable t = thrown(() -> new TransactionTemplate(context.getBean(PlatformTransactionManager.class))
                        .execute(status -> em.createNativeQuery(
                                "SELECT id FROM numbering_configurations WHERE id = :id FOR UPDATE")
                                .setParameter("id", configId).getResultList()));
                report("EntityManager native SELECT ... FOR UPDATE", t);
                assertThat(sqlState(t)).as("root SQLSTATE").isEqualTo("55P03");
            }
        });
    }

    @Test
    void lockTimeoutThroughJdbcTemplate() {
        timeoutRunner().run(context -> {
            UUID configId = newConfiguration(uniqueCode("J"));
            JdbcTemplate jdbc = new JdbcTemplate(context.getBean(DataSource.class));
            try (Connection blocker = holdRow(configId)) {
                Throwable t = thrown(() -> jdbc.queryForList(
                        "SELECT id FROM edms.numbering_configurations WHERE id = ? FOR UPDATE", configId));
                report("JdbcTemplate SELECT ... FOR UPDATE", t);
                assertThat(sqlState(t)).as("root SQLSTATE").isEqualTo("55P03");
            }
        });
    }

    // ------------------------------------------------------------------ helpers

    private static void report(String path, Throwable t) {
        boolean pessimistic = t instanceof PessimisticLockingFailureException;
        System.out.println("[S1-EVIDENCE] E2 55P03 via " + path + " -> " + t.getClass().getName()
                + " | PessimisticLockingFailureException=" + pessimistic + " | root SQLSTATE=" + sqlState(t));
    }

    private static Throwable thrown(Callable<?> action) {
        try {
            action.call();
        } catch (Throwable t) {
            return t;
        }
        throw new AssertionError("HARNESS: the lock-timeout scenario produced no exception");
    }

    private static String sqlState(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause() == c ? null : c.getCause()) {
            if (c instanceof SQLException e && e.getSQLState() != null) {
                return e.getSQLState();
            }
        }
        return null;
    }

    /** A second connection that holds the numbering row (uncommitted UPDATE). Closing it rolls back. */
    private static Connection holdRow(UUID configId) throws SQLException {
        Connection c = connection();
        c.setAutoCommit(false);
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE edms.numbering_configurations SET current_sequence = current_sequence WHERE id = ?")) {
            ps.setObject(1, configId);
            ps.executeUpdate();
        }
        return c;
    }

    private static UUID newConfiguration(String code) throws SQLException {
        UUID typeId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        try (Connection c = connection()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'E2')")) {
                ps.setObject(1, typeId);
                ps.setString(2, code);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("""
                    INSERT INTO edms.numbering_configurations
                        (id, document_type_id, prefix, sequence_start, current_sequence, padding, reset_policy)
                    VALUES (?, ?, ?, 1, 0, 6, 'NEVER')""")) {
                ps.setObject(1, id);
                ps.setObject(2, typeId);
                ps.setString(3, code);
                ps.executeUpdate();
            }
        }
        return id;
    }

    private static String uniqueCode(String letter) {
        return letter + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
