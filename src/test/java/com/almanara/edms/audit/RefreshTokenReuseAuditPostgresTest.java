package com.almanara.edms.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.security.dto.ClientInfo;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.security.service.RefreshTokenService;
import com.almanara.edms.support.LoopbackContainers;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * F4: REFRESH_TOKEN_REUSE is written in its own transaction, so it is kept even when the transaction that detected
 * the reuse rolls back. Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class RefreshTokenReuseAuditPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final ClientInfo CLIENT = new ClientInfo("test-agent", "127.0.0.1");

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, RefreshTokenService.class, AuditLogService.class })
    static class TestConfig {

        @Bean
        ObjectMapper objectMapper() {
            return JsonMapper.builder().build();
        }
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.schemas=edms",
                        "spring.flyway.create-schemas=true",
                        "spring.flyway.locations=classpath:db/migration",
                        "spring.jpa.hibernate.ddl-auto=none",
                        "spring.jpa.properties.hibernate.default_schema=edms",
                        // Any second use of a rotated token counts as reuse.
                        "app.jwt.refresh-reuse-grace-seconds=-1");
    }

    @BeforeEach
    void cleanTables() throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS edms");
        }
        runner().run(context -> {
            try (Connection c = connection(); Statement st = c.createStatement()) {
                st.execute("DELETE FROM edms.audit_logs");
                st.execute("DELETE FROM edms.refresh_tokens");
            }
        });
    }

    @Test
    void reuseAuditRowSurvivesARollbackOfTheDetectingTransaction() {
        runner().run(context -> {
            UUID userId = newUser(context);
            RefreshTokenService tokens = context.getBean(RefreshTokenService.class);
            String first = tokens.issueNewFamily(userId, CLIENT);
            tokens.rotate(first, CLIENT);

            assertThatThrownBy(() -> new TransactionTemplate(context.getBean(PlatformTransactionManager.class))
                    .executeWithoutResult(status -> tokens.rotate(first, CLIENT)))
                    .isInstanceOf(ResponseStatusException.class);

            assertThat(reuseAuditCount(userId)).isEqualTo(1);
            // The outer rollback undid the family revocation, yet the audit row above was kept.
            assertThat(revokedTokenCount(userId)).isZero();
        });
    }

    @Test
    void reuseIsAuditedAndTheFamilyRevokedOnTheNormalPath() {
        runner().run(context -> {
            UUID userId = newUser(context);
            RefreshTokenService tokens = context.getBean(RefreshTokenService.class);
            String first = tokens.issueNewFamily(userId, CLIENT);
            tokens.rotate(first, CLIENT);

            assertThatThrownBy(() -> tokens.rotate(first, CLIENT)).isInstanceOf(ResponseStatusException.class);

            assertThat(reuseAuditCount(userId)).isEqualTo(1);
            assertThat(revokedTokenCount(userId)).isEqualTo(2);
        });
    }

    private static UUID newUser(ApplicationContext context) {
        User user = new User();
        user.setUsername("reuse-" + UUID.randomUUID().toString().substring(0, 8));
        user.setEmail(user.getUsername() + "@example.test");
        user.setFullName("Reuse Test");
        user.setPasswordHash("hash");
        return context.getBean(UserRepository.class).saveAndFlush(user).getId();
    }

    private static long reuseAuditCount(UUID userId) throws SQLException {
        return count("SELECT count(*) FROM edms.audit_logs WHERE action = 'REFRESH_TOKEN_REUSE' AND entity_id = ?",
                userId.toString());
    }

    private static long revokedTokenCount(UUID userId) throws SQLException {
        return count("SELECT count(*) FROM edms.refresh_tokens WHERE revoked_at IS NOT NULL AND user_id = ?::uuid",
                userId.toString());
    }

    private static long count(String sql, String param) throws SQLException {
        try (Connection c = connection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
