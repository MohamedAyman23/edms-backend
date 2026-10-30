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

import org.junit.jupiter.api.AfterEach;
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
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.aspect.AuditAspect;
import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.country.CountryService;
import com.almanara.edms.country.dto.CountryRequest;
import com.almanara.edms.country.CountryMapperImpl;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.support.LoopbackContainers;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * F4: with the real AuditAspect, Spring transactions and PostgreSQL, a business mutation and its audit row commit
 * or roll back together, while an independent security event survives its caller's rollback.
 * Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class AuditTransactionPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @EnableAspectJAutoProxy
    @Import({ JpaAuditingConfig.class, AuditAspect.class, AuditLogService.class, CountryService.class,
            CountryMapperImpl.class })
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
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    @BeforeEach
    void setUp() throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS edms");
        }
        runner().run(context -> {
            try (Connection c = connection(); Statement st = c.createStatement()) {
                st.execute("DROP TRIGGER IF EXISTS reject_audit ON edms.audit_logs");
                st.execute("DELETE FROM edms.audit_logs");
                st.execute("DELETE FROM edms.countries WHERE iso_code LIKE 'Z%'");
            }
        });
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.7");
        request.addHeader("X-Forwarded-For", "6.6.6.6");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() throws SQLException {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute("DROP TRIGGER IF EXISTS reject_audit ON edms.audit_logs");
        }
    }

    @Test
    void committedMutationHasExactlyOneAuditRowWithTheRealActor() {
        runner().run(context -> {
            User actor = authenticate(context);

            UUID id = context.getBean(CountryService.class).create(country("ZAA")).id();

            assertThat(countryExists("ZAA")).isTrue();
            assertThat(auditCount(id)).isEqualTo(1);
            try (Connection c = connection(); PreparedStatement ps = c.prepareStatement(
                    "SELECT action, user_id, user_name, ip_address, created_by FROM edms.audit_logs "
                            + "WHERE entity_id = ?")) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("action")).isEqualTo("CREATE");
                    assertThat(rs.getObject("user_id", UUID.class)).isEqualTo(actor.getId());
                    assertThat(rs.getString("user_name")).isEqualTo(actor.getUsername());
                    assertThat(rs.getString("ip_address")).isEqualTo("10.0.0.7");
                    assertThat(rs.getString("created_by")).isEqualTo(actor.getUsername());
                }
            }
        });
    }

    @Test
    void businessRollbackLeavesNoAuditRow() {
        runner().run(context -> {
            authenticate(context);
            UUID[] id = new UUID[1];

            assertThatThrownBy(() -> tx(context).executeWithoutResult(status -> {
                id[0] = context.getBean(CountryService.class).create(country("ZAB")).id();
                throw new IllegalStateException("caller fails after the audited mutation");
            })).isInstanceOf(IllegalStateException.class);

            assertThat(countryExists("ZAB")).isFalse();
            assertThat(auditCount(id[0])).isZero();
        });
    }

    @Test
    void auditWriteFailureRollsTheBusinessMutationBack() throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute("CREATE OR REPLACE FUNCTION edms.reject_audit() RETURNS trigger AS $$ "
                    + "BEGIN RAISE EXCEPTION 'audit insert rejected'; END; $$ LANGUAGE plpgsql");
            st.execute("CREATE TRIGGER reject_audit BEFORE INSERT ON edms.audit_logs "
                    + "FOR EACH ROW EXECUTE FUNCTION edms.reject_audit()");
        }
        runner().run(context -> {
            authenticate(context);

            assertThatThrownBy(() -> context.getBean(CountryService.class).create(country("ZAC")))
                    .isInstanceOf(RuntimeException.class);

            assertThat(countryExists("ZAC")).isFalse();
        });
    }

    @Test
    void independentSecurityEventSurvivesTheCallersRollbackAndNeedsNoTransaction() {
        runner().run(context -> {
            AuditLogService audit = context.getBean(AuditLogService.class);

            assertThatThrownBy(() -> tx(context).executeWithoutResult(status -> {
                audit.logSecurityEventInNewTransaction("Authentication", "ghost", "LOGIN_FAILURE", null, null,
                        null);
                throw new IllegalStateException("caller rolls back");
            })).isInstanceOf(IllegalStateException.class);
            audit.logAction("User", "no-tx", "LOGOUT", null, null);

            assertThat(auditCount("ghost")).isEqualTo(1);
            assertThat(auditCount("no-tx")).isEqualTo(1);
        });
    }

    // ==================== helpers ====================

    private static User authenticate(ApplicationContext context) {
        User user = new User();
        user.setUsername("auditor-" + UUID.randomUUID().toString().substring(0, 8));
        user.setEmail(user.getUsername() + "@example.test");
        user.setFullName("Auditor");
        user.setPasswordHash("hash");
        User saved = context.getBean(UserRepository.class).saveAndFlush(user);
        AppUserPrincipal principal = AppUserPrincipal.from(saved);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        return saved;
    }

    private static CountryRequest country(String isoCode) {
        return new CountryRequest("Audit " + isoCode, isoCode, null);
    }

    private static TransactionTemplate tx(ApplicationContext context) {
        return new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
    }

    private static boolean countryExists(String isoCode) throws SQLException {
        try (Connection c = connection();
                PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM edms.countries WHERE iso_code = ?")) {
            ps.setString(1, isoCode);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1) > 0;
            }
        }
    }

    private static long auditCount(Object entityId) throws SQLException {
        if (entityId == null) {
            try (Connection c = connection(); Statement st = c.createStatement();
                    ResultSet rs = st.executeQuery("SELECT count(*) FROM edms.audit_logs")) {
                rs.next();
                return rs.getLong(1);
            }
        }
        try (Connection c = connection();
                PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM edms.audit_logs WHERE entity_id = ?")) {
            ps.setString(1, entityId.toString());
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
