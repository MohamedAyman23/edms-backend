package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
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
import com.almanara.edms.security.dto.RegisterRequest;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.support.LoopbackContainers;

/**
 * AUTH-08 against a real PostgreSQL: concurrent bootstrap registrations are serialised on the
 * ADMINISTRATOR role row, so only one admin can ever be created. Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class AuthBootstrapRegistrationPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, AuthService.class })
    static class TestConfig {

        @Bean
        AuthenticationManager authenticationManager() {
            return mock(AuthenticationManager.class);
        }

        @Bean
        PasswordEncoder passwordEncoder() {
            PasswordEncoder encoder = mock(PasswordEncoder.class);
            org.mockito.Mockito.when(encoder.encode(org.mockito.ArgumentMatchers.any())).thenReturn("encoded-hash");
            return encoder;
        }

        @Bean
        JwtService jwtService() {
            return mock(JwtService.class);
        }

        @Bean
        TokenBlacklistService tokenBlacklistService() {
            return mock(TokenBlacklistService.class);
        }

        @Bean
        RefreshTokenService refreshTokenService() {
            return mock(RefreshTokenService.class);
        }

        @Bean
        CustomUserDetailsService customUserDetailsService() {
            return mock(CustomUserDetailsService.class);
        }

        @Bean
        SessionRevocationService sessionRevocationService() {
            return mock(SessionRevocationService.class);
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
                        "app.security.registration.enabled=true",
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
    void emptyUsers() throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement()) {
            // the schema may not exist yet on the very first run: Flyway creates it when the context starts
            st.execute("CREATE SCHEMA IF NOT EXISTS edms");
        }
        runner().run(context -> {
            try (Connection c = connection(); Statement st = c.createStatement()) {
                st.execute("DELETE FROM edms.user_roles");
                st.execute("DELETE FROM edms.users");
            }
        });
    }

    @Test
    void secondRegistrationWaitsForTheFirstTransactionAndThenIsForbidden() {
        runner().run(context -> {
            AuthService authService = context.getBean(AuthService.class);
            UserRepository userRepository = context.getBean(UserRepository.class);
            RoleRepository roleRepository = context.getBean(RoleRepository.class);
            TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

            CountDownLatch lockHeld = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                // "winner": takes the role lock, is slow, then commits the first admin
                Future<?> winner = executor.submit(() -> tx.executeWithoutResult(status -> {
                    var admin = roleRepository.findBySystemKeyForUpdate("ADMINISTRATOR").orElseThrow();
                    lockHeld.countDown();
                    await(release);
                    User first = new User();
                    first.setUsername("first-admin");
                    first.setEmail("first@example.test");
                    first.setFullName("First Admin");
                    first.setPasswordHash("hash");
                    first.setRoles(Set.of(admin));
                    userRepository.saveAndFlush(first);
                }));
                assertThat(lockHeld.await(30, TimeUnit.SECONDS)).isTrue();

                // "loser": the first user is not committed yet, so its fast path sees an empty system
                Future<?> loser = executor.submit(() -> authService.register(
                        new RegisterRequest("second-admin", "second@example.test", "a-strong-password", "Second")));

                // without the role lock this call would succeed immediately; with it, it must be blocked
                assertThatThrownBy(() -> loser.get(1500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);

                release.countDown();
                winner.get(30, TimeUnit.SECONDS);

                assertThatThrownBy(() -> loser.get(30, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .hasCauseInstanceOf(ResponseStatusException.class)
                        .satisfies(e -> assertThat(((ResponseStatusException) e.getCause()).getStatusCode())
                                .isEqualTo(HttpStatus.FORBIDDEN));

                assertThat(usernames()).containsExactly("first-admin");
            } finally {
                release.countDown();
                executor.shutdownNow();
            }
        });
    }

    @Test
    void firstRegistrationCreatesTheAdministratorAndLaterOnesAreForbidden() {
        runner().run(context -> {
            AuthService authService = context.getBean(AuthService.class);

            authService.register(new RegisterRequest("root", "root@example.test", "a-strong-password", "Root"));

            assertThatThrownBy(() -> authService.register(
                    new RegisterRequest("other", "other@example.test", "a-strong-password", "Other")))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

            assertThat(usernames()).containsExactly("root");
            try (Connection c = connection(); Statement st = c.createStatement();
                    ResultSet rs = st.executeQuery("SELECT r.name FROM edms.user_roles ur "
                            + "JOIN edms.roles r ON r.id = ur.role_id JOIN edms.users u ON u.id = ur.user_id "
                            + "WHERE u.username = 'root'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("ADMINISTRATOR");
            }
        });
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

    private static java.util.List<String> usernames() throws SQLException {
        java.util.List<String> names = new java.util.ArrayList<>();
        try (Connection c = connection(); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT username FROM edms.users ORDER BY username")) {
            while (rs.next()) {
                names.add(rs.getString(1));
            }
        }
        return names;
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
