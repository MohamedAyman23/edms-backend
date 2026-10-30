package com.almanara.edms.common.exception;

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
 * Evidence for {@link LockNotAvailableClassifier} on real PostgreSQL 16: a second connection holds a row lock, the
 * application path under test waits for it and gives up under {@code lock_timeout}, and the classifier must recognise
 * the exception each path actually throws. Synthetic exceptions are in {@code LockNotAvailableClassifierTest}.
 * <p>
 * Each test first proves the contention is real (a {@code NOWAIT} probe from a third connection must fail with
 * {@code 55P03}) and records the exception class the path threw. The repository path uses {@link
 * NumberingConfigurationRepository#findByIdForUpdate} as a stand-in for the shipment lock (same Spring Data
 * {@code @Lock(PESSIMISTIC_WRITE)} mechanism, different entity).
 * <p>
 * Limits: one PostgreSQL version, one driver and Hibernate version, one lock type (a row lock held by an uncommitted
 * UPDATE). It does not show how any production code reacts to the exception.
 */
@Testcontainers(disabledWithoutDocker = true)
class LockNotAvailablePostgresTest {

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

    /** Test-only session lock_timeout so a blocked statement fails fast instead of waiting. */
    private ApplicationContextRunner runner() {
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms";
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues("spring.datasource.url=" + url,
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.schemas=edms", "spring.flyway.create-schemas=true",
                        "spring.flyway.locations=classpath:db/migration", "spring.jpa.hibernate.ddl-auto=none",
                        "spring.jpa.properties.hibernate.default_schema=edms",
                        "spring.datasource.hikari.connection-init-sql=SET lock_timeout = '1500ms'");
    }

    @Test
    void springDataPessimisticWriteRepositoryPath() {
        runner().run(context -> {
            UUID configId = newConfiguration(uniqueCode("R"));
            try (Connection blocker = holdRow(configId)) {
                requireRealContention(configId);
                Throwable t = thrown(() -> new TransactionTemplate(context.getBean(PlatformTransactionManager.class))
                        .execute(status -> context.getBean(NumberingConfigurationRepository.class)
                                .findByIdForUpdate(configId)));
                assertClassified("Spring Data repository findByIdForUpdate (PESSIMISTIC_WRITE)", t);
            }
        });
    }

    @Test
    void numberingServiceJpaPath() {
        runner().run(context -> {
            String code = uniqueCode("N");
            UUID configId = newConfiguration(code);
            try (Connection blocker = holdRow(configId)) {
                requireRealContention(configId);
                Throwable t = thrown(() -> context.getBean(NumberingService.class).generateNextNumber(code));
                assertClassified("NumberingService.generateNextNumber", t);
            }
        });
    }

    @Test
    void nativeEntityManagerPath() {
        runner().run(context -> {
            UUID configId = newConfiguration(uniqueCode("E"));
            EntityManager em = context.getBean(EntityManager.class);
            try (Connection blocker = holdRow(configId)) {
                requireRealContention(configId);
                Throwable t = thrown(() -> new TransactionTemplate(context.getBean(PlatformTransactionManager.class))
                        .execute(status -> em.createNativeQuery(
                                "SELECT id FROM numbering_configurations WHERE id = :id FOR UPDATE")
                                .setParameter("id", configId).getResultList()));
                assertClassified("EntityManager native SELECT ... FOR UPDATE", t);
            }
        });
    }

    @Test
    void jdbcTemplatePath() {
        runner().run(context -> {
            UUID configId = newConfiguration(uniqueCode("J"));
            JdbcTemplate jdbc = new JdbcTemplate(context.getBean(DataSource.class));
            try (Connection blocker = holdRow(configId)) {
                requireRealContention(configId);
                Throwable t = thrown(() -> jdbc.queryForList(
                        "SELECT id FROM edms.numbering_configurations WHERE id = ? FOR UPDATE", configId));
                assertClassified("JdbcTemplate SELECT ... FOR UPDATE", t);
            }
        });
    }

    /** Negative control: a real, non-lock failure through the same JdbcTemplate path is not classified. */
    @Test
    void aUniqueViolationThroughJdbcTemplateIsNotLockNotAvailable() {
        runner().run(context -> {
            String code = uniqueCode("U");
            newConfiguration(code);
            JdbcTemplate jdbc = new JdbcTemplate(context.getBean(DataSource.class));
            Throwable t = thrown(() -> jdbc.update(
                    "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'dup')", UUID.randomUUID(), code));
            System.out.println("[P6-EVIDENCE] negative control -> " + t.getClass().getName() + " | SQLSTATE="
                    + LockNotAvailableClassifier.sqlState(t).orElse(null));
            assertThat(LockNotAvailableClassifier.sqlState(t)).contains("23505");
            assertThat(LockNotAvailableClassifier.isLockNotAvailable(t)).isFalse();
        });
    }

    // ------------------------------------------------------------------ helpers

    private static void assertClassified(String path, Throwable t) {
        System.out.println("[P6-EVIDENCE] 55P03 via " + path + " -> " + t.getClass().getName() + " | cause chain: "
                + chainOf(t) + " | classifier SQLSTATE=" + LockNotAvailableClassifier.sqlState(t).orElse(null)
                + " | rootSqlStates=" + LockNotAvailableClassifier.rootSqlStates(t)
                + " | isLockNotAvailable=" + LockNotAvailableClassifier.isLockNotAvailable(t));
        assertThat(LockNotAvailableClassifier.sqlState(t)).as(path + ": diagnostic SQLSTATE").contains("55P03");
        assertThat(LockNotAvailableClassifier.rootSqlStates(t)).as(path + ": root SQLSTATEs")
                .containsExactly("55P03");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(t)).as(path).isTrue();
    }

    private static String chainOf(Throwable t) {
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (Throwable c = t; c != null && depth < 8; c = c.getCause() == c ? null : c.getCause(), depth++) {
            sb.append(sb.length() == 0 ? "" : " <- ").append(c.getClass().getSimpleName());
        }
        return sb.toString();
    }

    private static Throwable thrown(Callable<?> action) {
        try {
            action.call();
        } catch (Throwable t) {
            return t;
        }
        throw new AssertionError("HARNESS: the scenario produced no exception");
    }

    /** Positive control: with the blocker open, a NOWAIT lock attempt from a third connection must fail with 55P03. */
    private static void requireRealContention(UUID configId) throws SQLException {
        try (Connection probe = connection()) {
            probe.setAutoCommit(false);
            try (PreparedStatement ps = probe.prepareStatement(
                    "SELECT id FROM edms.numbering_configurations WHERE id = ? FOR UPDATE NOWAIT")) {
                ps.setObject(1, configId);
                ps.executeQuery();
                throw new AssertionError("HARNESS: the row is not locked, so there is no contention");
            } catch (SQLException e) {
                assertThat(e.getSQLState()).as("contention probe").isEqualTo("55P03");
            }
        }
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
                    "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'P6')")) {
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
