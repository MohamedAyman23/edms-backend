package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.hr.department.repository.DepartmentRepository;
import com.almanara.edms.hr.employee.entity.Employee;
import com.almanara.edms.hr.employee.mapper.EmployeeMapperImpl;
import com.almanara.edms.hr.employee.repository.EmployeeRepository;
import com.almanara.edms.hr.employee.service.EmployeeService;
import com.almanara.edms.hr.position.repository.PositionRepository;
import com.almanara.edms.security.dto.ClientInfo;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.repository.RefreshTokenRepository;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.support.LoopbackContainers;

/**
 * A refresh racing a session revocation must never leave a usable refresh token behind: refresh share-locks the
 * users row before the token row, the same order revocation uses. Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class RefreshTokenRevocationRacePostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final ClientInfo CLIENT = new ClientInfo("test-agent", "127.0.0.1");

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, AuthService.class, RefreshTokenService.class, SessionRevocationService.class,
            CustomUserDetailsService.class })
    static class TestConfig {

        @Bean
        AuthenticationManager authenticationManager() {
            return mock(AuthenticationManager.class);
        }

        @Bean
        PasswordEncoder passwordEncoder() {
            return mock(PasswordEncoder.class);
        }

        @Bean
        JwtService jwtService() {
            return new JwtService("0123456789abcdef0123456789abcdef-test-secret", "almanara-edms", 15, 30);
        }

        @Bean
        TokenBlacklistService tokenBlacklistService() {
            return mock(TokenBlacklistService.class);
        }

        @Bean
        AuditLogService auditLogService() {
            return mock(AuditLogService.class);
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
    void cleanTables() throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS edms");
        }
        runner().run(context -> {
            try (Connection c = connection(); Statement st = c.createStatement()) {
                st.execute("DELETE FROM edms.refresh_tokens");
                st.execute("DELETE FROM edms.employees");
                st.execute("DELETE FROM edms.user_roles");
                st.execute("DELETE FROM edms.users");
            }
        });
    }

    /** Revocation has updated the users row but not yet revoked the tokens: refresh must wait, then fail. */
    @Test
    void refreshWaitsForAnInFlightRevocationAndIsThenRejected() {
        runner().run(context -> {
            UUID userId = newUser(context);
            String token = refreshTokens(context).issueNewFamily(userId, CLIENT);
            TransactionTemplate tx = tx(context);
            UserRepository users = context.getBean(UserRepository.class);
            RefreshTokenRepository tokens = context.getBean(RefreshTokenRepository.class);

            CountDownLatch userRowUpdated = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                // Same statements as SessionRevocationService, paused between the users and refresh_tokens updates.
                Future<?> revocation = executor.submit(() -> tx.executeWithoutResult(status -> {
                    User user = users.findById(userId).orElseThrow();
                    user.setTokensValidAfter(Instant.now());
                    users.saveAndFlush(user);
                    userRowUpdated.countDown();
                    await(release);
                    tokens.revokeAllForUser(userId, Instant.now());
                }));
                assertThat(userRowUpdated.await(30, TimeUnit.SECONDS)).isTrue();

                Future<?> refresh = executor.submit(() -> authService(context).refresh(token, CLIENT));
                assertThatThrownBy(() -> refresh.get(1500, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);

                release.countDown();
                revocation.get(30, TimeUnit.SECONDS);

                assertUnauthorized(() -> refresh.get(30, TimeUnit.SECONDS));
                assertThat(activeTokenCount(userId)).isZero();
            } finally {
                release.countDown();
                executor.shutdownNow();
            }
        });
    }

    /** Refresh holds its locks and has inserted the new token: revocation must wait, then revoke that token too. */
    @Test
    void revocationWaitsForAnInFlightRefreshAndRevokesTheTokenItCreated() {
        runner().run(context -> {
            UUID userId = newUser(context);
            String token = refreshTokens(context).issueNewFamily(userId, CLIENT);
            TransactionTemplate tx = tx(context);
            RefreshTokenRepository tokens = context.getBean(RefreshTokenRepository.class);

            CountDownLatch rotated = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            String[] next = new String[1];
            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<?> refresh = executor.submit(() -> tx.executeWithoutResult(status -> {
                    next[0] = refreshTokens(context).rotate(token, CLIENT).rawToken();
                    tokens.flush();
                    rotated.countDown();
                    await(release);
                }));
                assertThat(rotated.await(30, TimeUnit.SECONDS)).isTrue();

                Future<?> revocation = executor.submit(
                        () -> context.getBean(SessionRevocationService.class).revokeAllSessions(userId));
                assertThatThrownBy(() -> revocation.get(1500, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);

                release.countDown();
                refresh.get(30, TimeUnit.SECONDS);
                revocation.get(30, TimeUnit.SECONDS);

                assertThat(activeTokenCount(userId)).isZero();
                assertUnauthorized(() -> authService(context).refresh(next[0], CLIENT));
            } finally {
                release.countDown();
                executor.shutdownNow();
            }
        });
    }

    /** Termination revokes every session; re-enabling the login must not bring the old refresh token back. */
    @Test
    void terminatedThenReEnabledUserCannotUseTheOldRefreshToken() {
        runner().run(context -> {
            UUID userId = newUser(context);
            String oldToken = refreshTokens(context).issueNewFamily(userId, CLIENT);
            UUID employeeId = newEmployee(context, userId);
            TransactionTemplate tx = tx(context);

            tx.executeWithoutResult(status -> employeeService(context)
                    .terminate(employeeId, LocalDate.of(2026, 10, 7), "left"));
            assertThat(activeTokenCount(userId)).isZero();

            UserRepository users = context.getBean(UserRepository.class);
            tx.executeWithoutResult(status -> {
                User user = users.findById(userId).orElseThrow();
                assertThat(user.isEnabled()).isFalse();
                assertThat(user.getTokensValidAfter()).isNotNull();
                user.setEnabled(true);
                user.setActive(true);
            });

            assertUnauthorized(() -> authService(context).refresh(oldToken, CLIENT));

            // A session started after the revocation still works.
            String fresh = refreshTokens(context).issueNewFamily(userId, CLIENT);
            assertThat(authService(context).refresh(fresh, CLIENT).getAccessToken()).isNotBlank();
        });
    }

    private static UUID newUser(ApplicationContext context) {
        User user = new User();
        user.setUsername("jane-" + UUID.randomUUID().toString().substring(0, 8));
        user.setEmail(user.getUsername() + "@example.test");
        user.setFullName("Jane Doe");
        user.setPasswordHash("hash");
        return context.getBean(UserRepository.class).saveAndFlush(user).getId();
    }

    private static UUID newEmployee(ApplicationContext context, UUID userId) {
        Employee e = new Employee();
        e.setEmployeeCode("EMP-RACE");
        e.setFirstName("Jane");
        e.setLastName("Doe");
        e.setHireDate(LocalDate.of(2026, 1, 1));
        e.setUserId(userId);
        return context.getBean(EmployeeRepository.class).saveAndFlush(e).getId();
    }

    private static EmployeeService employeeService(ApplicationContext context) {
        return new EmployeeService(context.getBean(EmployeeRepository.class), new EmployeeMapperImpl(),
                context.getBean(DepartmentRepository.class), context.getBean(PositionRepository.class),
                context.getBean(UserRepository.class), context.getBean(RoleRepository.class),
                mock(PasswordEncoder.class), mock(SequenceNumberService.class),
                context.getBean(SessionRevocationService.class), mock(AuditLogService.class));
    }

    private static AuthService authService(ApplicationContext context) {
        return context.getBean(AuthService.class);
    }

    private static RefreshTokenService refreshTokens(ApplicationContext context) {
        return context.getBean(RefreshTokenService.class);
    }

    private static TransactionTemplate tx(ApplicationContext context) {
        return new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
    }

    private static void assertUnauthorized(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .satisfies(e -> {
                    Throwable cause = e instanceof ExecutionException ? e.getCause() : e;
                    assertThat(cause).isInstanceOf(ResponseStatusException.class);
                    assertThat(((ResponseStatusException) cause).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
                });
    }

    private static int activeTokenCount(UUID userId) throws SQLException {
        try (Connection c = connection();
                PreparedStatement ps = c.prepareStatement(
                        "SELECT count(*) FROM edms.refresh_tokens WHERE user_id = ? AND revoked_at IS NULL")) {
            ps.setObject(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch not released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
