package com.almanara.edms.security.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.repository.RoleRepository;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.support.LoopbackContainers;

/**
 * S2 against a real PostgreSQL 16 (disposable container, schema from the V1-V38 migrations): the last-administrator
 * check is serialised on the ADMINISTRATOR system role's row lock, so two transactions disabling the last two
 * administrators at once leave one of them; and only an active, enabled, unlocked holder of the active system role
 * counts as an active administrator. Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class LastAdministratorGuardPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import(JpaAuditingConfig.class)
    static class TestConfig {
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

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void sql(String statement) throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute(statement);
        }
    }

    @BeforeEach
    void emptyUsers() throws SQLException {
        sql("CREATE SCHEMA IF NOT EXISTS edms");
        runner().run(context -> {
            sql("DELETE FROM edms.user_roles");
            sql("DELETE FROM edms.users");
            sql("DELETE FROM edms.roles WHERE name = 'S2_OTHER'");
        });
    }

    private static UUID user(ApplicationContext context, String name, Role role) {
        TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        return tx.execute(status -> {
            User user = new User();
            user.setUsername(name);
            user.setEmail(name + "@example.test");
            user.setFullName(name);
            user.setPasswordHash("hash");
            user.setRoles(Set.of(role));
            return context.getBean(UserRepository.class).saveAndFlush(user).getId();
        });
    }

    private static Role systemRole(ApplicationContext context) {
        return context.getBean(RoleRepository.class).findAll().stream()
                .filter(role -> role.isSystemRole(RoleService.ADMINISTRATOR_SYSTEM_KEY)).findFirst().orElseThrow();
    }

    private static boolean enabled(UUID id) throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT enabled FROM edms.users WHERE id = '" + id + "'")) {
            assertThat(rs.next()).isTrue();
            return rs.getBoolean(1);
        }
    }

    /** One guarded operation: the check, then the change, in one transaction. */
    private static void disable(ApplicationContext context, UUID id, Runnable beforeCommit) {
        UserRepository users = context.getBean(UserRepository.class);
        RoleRepository roles = context.getBean(RoleRepository.class);
        new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).executeWithoutResult(status -> {
            LastAdministratorGuard.assertNotLastActiveAdministrator(users, roles, id);
            User user = users.findById(id).orElseThrow();
            user.setEnabled(false);
            users.saveAndFlush(user);
            beforeCommit.run();
        });
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void twoAdministratorsDisablingEachOtherAtOnceLeaveOne() {
        runner().run(context -> {
            Role admin = systemRole(context);
            UUID a = user(context, "s2-admin-a", admin);
            UUID b = user(context, "s2-admin-b", admin);

            CountDownLatch firstChanged = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                // first: passes the check (b is still active), disables a, holds its transaction open
                Future<?> first = executor.submit(() -> disable(context, a, () -> {
                    firstChanged.countDown();
                    await(release);
                }));
                await(firstChanged);

                // second: without the lock its check would still see a as active and pass; with it, it waits
                Future<?> second = executor.submit(() -> disable(context, b, () -> { }));
                assertThatThrownBy(() -> second.get(1500, TimeUnit.MILLISECONDS))
                        .as("blocked on the system role's row lock").isInstanceOf(TimeoutException.class);

                release.countDown();
                first.get(30, TimeUnit.SECONDS);

                assertThatThrownBy(() -> second.get(30, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .hasCauseInstanceOf(ConflictException.class);
                assertThat(enabled(a)).isFalse();
                assertThat(enabled(b)).as("the last active administrator stays").isTrue();
            } finally {
                release.countDown();
                executor.shutdownNow();
            }
        });
    }

    @Test
    void onlyActiveEnabledUnlockedHoldersOfTheSystemRoleCount() {
        runner().run(context -> {
            UserRepository users = context.getBean(UserRepository.class);
            String key = RoleService.ADMINISTRATOR_SYSTEM_KEY;
            Role admin = systemRole(context);
            Role other = new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).execute(s -> {
                Role role = new Role();
                role.setName("S2_OTHER");
                role.setDescription("custom");
                return context.getBean(RoleRepository.class).saveAndFlush(role);
            });

            UUID target = user(context, "s2-target", admin);
            UUID disabled = user(context, "s2-disabled", admin);
            UUID locked = user(context, "s2-locked", admin);
            UUID deleted = user(context, "s2-deleted", admin);
            UUID custom = user(context, "s2-custom", other);
            sql("UPDATE edms.users SET enabled = false WHERE id = '" + disabled + "'");
            sql("UPDATE edms.users SET account_non_locked = false WHERE id = '" + locked + "'");
            sql("UPDATE edms.users SET is_active = false WHERE id = '" + deleted + "'");

            assertThat(users.isActiveAdministrator(key, target)).isTrue();
            for (UUID notAdministrator : new UUID[] { disabled, locked, deleted, custom }) {
                assertThat(users.isActiveAdministrator(key, notAdministrator)).isFalse();
            }
            assertThat(users.countOtherActiveAdministrators(key, target)).isZero();
            assertThatThrownBy(() -> disable(context, target, () -> { })).isInstanceOf(ConflictException.class);
            assertThat(enabled(target)).isTrue();

            // a non-administrator is never protected, even when it is the only user left with a role
            disable(context, custom, () -> { });
            assertThat(enabled(custom)).isFalse();
        });
    }

    // ---- lock-mode observation and administrator-grant races (mode-independent assertions) ----

    private static boolean hasSqlState(Throwable failure, String state) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof SQLException e) {
                for (SQLException next = e; next != null; next = next.getNextException()) {
                    if (state.equals(next.getSQLState())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** The row-lock modes a separate connection cannot take (NOWAIT) on the role row while the caller holds its lock. */
    private static List<String> conflictingRowLockModes(UUID roleId) throws SQLException {
        List<String> conflicting = new ArrayList<>();
        for (String mode : new String[] { "KEY SHARE", "SHARE", "NO KEY UPDATE", "UPDATE" }) {
            try (Connection c = connection()) {
                c.setAutoCommit(false);
                try (Statement st = c.createStatement()) {
                    st.execute("SELECT 1 FROM edms.roles WHERE id = '" + roleId + "' FOR " + mode + " NOWAIT");
                } catch (SQLException e) {
                    if (!"55P03".equals(e.getSQLState())) {
                        throw e;
                    }
                    conflicting.add(mode);
                } finally {
                    c.rollback();
                }
            }
        }
        return conflicting;
    }

    private static void grantRole(Connection c, UUID userId, UUID roleId) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute("INSERT INTO edms.user_roles (user_id, role_id) VALUES ('" + userId + "', '" + roleId + "')");
        }
    }

    private static long activeAdministrators(UUID adminRoleId) throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT count(*) FROM edms.users u JOIN edms.user_roles ur "
                        + "ON ur.user_id = u.id WHERE ur.role_id = '" + adminRoleId + "' AND u.enabled "
                        + "AND u.account_non_locked AND u.is_active")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static Role otherRole(ApplicationContext context) {
        return new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).execute(s -> {
            Role role = new Role();
            role.setName("S2_OTHER");
            role.setDescription("custom");
            return context.getBean(RoleRepository.class).saveAndFlush(role);
        });
    }

    /** The failure a finished task ended with (null when it completed); fails when it does not finish in time. */
    private static Throwable outcome(Future<?> future) throws Exception {
        try {
            future.get(10, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException e) {
            return e.getCause();
        }
    }

    private static void assertGuardedOutcome(Throwable outcome) {
        assertThat(hasSqlState(outcome, "40P01")).as("no deadlock").isFalse();
        if (outcome != null) {
            assertThat(outcome).isInstanceOf(ConflictException.class);
        }
    }

    @Test
    @Timeout(60)
    void recordsTheRowLockModeTheGuardTakesOnTheSystemRole() {
        runner().run(context -> {
            Role admin = systemRole(context);
            user(context, "s2-admin-a", admin);
            UUID b = user(context, "s2-admin-b", admin);
            List<String> conflicting = new ArrayList<>();
            disable(context, b, () -> {
                try {
                    conflicting.addAll(conflictingRowLockModes(admin.getId()));
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
            });
            // conflicts with KEY SHARE => FOR UPDATE; else with SHARE => FOR NO KEY UPDATE; else a weaker lock or none
            System.out.println("OBSERVED_ROLE_LOCK_MODE=conflicting modes " + conflicting);
        });
    }

    @Test
    @Timeout(60)
    void anAdministratorGrantCommittingWhileTheGuardRunsLeavesAnActiveAdministrator() {
        runner().run(context -> {
            Role admin = systemRole(context);
            UUID admin1 = user(context, "s2-admin-1", admin);
            UUID candidate = user(context, "s2-candidate", otherRole(context));

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try (Connection a = connection()) {
                a.setAutoCommit(false);
                try {
                    grantRole(a, candidate, admin.getId()); // uncommitted; its foreign-key check locks the role row
                    Future<?> b = executor.submit(() -> disable(context, admin1, () -> { }));
                    TimeUnit.MILLISECONDS.sleep(1500);
                    System.out.println("OBSERVED_BLOCKED=" + !b.isDone() + " (guard waiting for an uncommitted grant)");
                    a.commit();
                    assertGuardedOutcome(outcome(b));
                } finally {
                    a.rollback();
                }
            } finally {
                executor.shutdownNow();
            }
            assertThat(activeAdministrators(admin.getId())).isGreaterThanOrEqualTo(1);
        });
    }

    @Test
    @Timeout(60)
    void anAdministratorGrantStartedWhileTheGuardHoldsItsLockLeavesAnActiveAdministrator() {
        runner().run(context -> {
            Role admin = systemRole(context);
            user(context, "s2-admin-1", admin);
            UUID admin2 = user(context, "s2-admin-2", admin);
            UUID candidate = user(context, "s2-candidate", otherRole(context));

            CountDownLatch guardHeld = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<?> b = executor.submit(() -> disable(context, admin2, () -> {
                    guardHeld.countDown();
                    await(release);
                }));
                await(guardHeld);
                Future<?> a = executor.submit(() -> {
                    try (Connection c = connection()) {
                        c.setAutoCommit(false);
                        try {
                            grantRole(c, candidate, admin.getId());
                            c.commit();
                        } finally {
                            c.rollback();
                        }
                    } catch (SQLException e) {
                        throw new IllegalStateException(e);
                    }
                });
                TimeUnit.MILLISECONDS.sleep(1500);
                System.out.println("OBSERVED_BLOCKED=" + !a.isDone() + " (grant waiting for the guard's transaction)");
                release.countDown();
                assertGuardedOutcome(outcome(b));
                Throwable grant = outcome(a);
                assertThat(grant == null || !hasSqlState(grant, "40P01")).as("no deadlock").isTrue();
            } finally {
                release.countDown();
                executor.shutdownNow();
            }
            assertThat(activeAdministrators(admin.getId())).isGreaterThanOrEqualTo(1);
        });
    }
}
