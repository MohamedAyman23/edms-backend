package com.almanara.edms.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.Configurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.ClockConfig;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.security.dto.PermissionRequest;
import com.almanara.edms.security.dto.RoleRequest;
import com.almanara.edms.security.mapper.PermissionMapperImpl;
import com.almanara.edms.security.mapper.RoleMapperImpl;
import com.almanara.edms.security.service.PermissionService;
import com.almanara.edms.security.service.RoleService;
import com.almanara.edms.support.V1ChainPostgres;

/**
 * Spec 011 DL-19 on PostgreSQL (V1-V32, disposable container bound to 127.0.0.1; never the dev database): a permission
 * rename and a role edit granting that permission exclude each other. Each test holds one side's transaction open
 * after its service call, waits until the other side is blocked on the permission row, then commits.
 */
@Testcontainers(disabledWithoutDocker = true)
class PermissionRenameGrantLockPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    private static AnnotationConfigApplicationContext ctx;
    private static PermissionService permissions;
    private static RoleService roles;
    private static TransactionTemplate tx;
    private static JdbcTemplate jdbc;

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, PermissionService.class, PermissionMapperImpl.class,
            RoleService.class, RoleMapperImpl.class })
    static class TestConfig {

        @Bean
        AuditLogService auditLogService() {
            return mock(AuditLogService.class);
        }
    }

    @BeforeAll
    static void start() {
        ctx = new AnnotationConfigApplicationContext();
        List<String> properties = new java.util.ArrayList<>(V1ChainPostgres.properties(POSTGRES));
        properties.add("spring.datasource.hikari.maximum-pool-size=4");
        // a lock wait longer than this fails the test instead of hanging it
        properties.add("spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");
        TestPropertyValues.of(properties.toArray(String[]::new)).applyTo(ctx);
        ctx.register(TestConfig.class);
        ctx.register(Configurations.getClasses(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class)));
        ctx.refresh();
        V1ChainPostgres.assertAtTarget(ctx.getBean(DataSource.class));
        permissions = ctx.getBean(PermissionService.class);
        roles = ctx.getBean(RoleService.class);
        tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
        jdbc = new JdbcTemplate(ctx.getBean(DataSource.class));
    }

    @AfterAll
    static void stop() {
        if (ctx != null) {
            ctx.close();
        }
    }

    /** Per test, so no worker thread or held transaction of one test outlives it. */
    private final ExecutorService workers = Executors.newFixedThreadPool(2);

    @AfterEach
    void stopWorkers() throws InterruptedException {
        workers.shutdownNow();
        assertThat(workers.awaitTermination(40, TimeUnit.SECONDS)).as("workers finished").isTrue();
        SecurityContextHolder.clearContext();
    }

    @Test
    void aRenameWaitsForAnInFlightGrantAndThenRefusesBecauseTheRoleNowHoldsThePermission() throws Exception {
        String name = "LOCKTEST_" + suffix();
        UUID permission = createPermission(name);
        UUID role = createRole();
        CountDownLatch granted = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);

        try {
            CompletableFuture<Void> grant = runAs(() -> tx.executeWithoutResult(status -> {
                roles.addPermissions(role, Set.of(permission));
                granted.countDown();
                await(commit);
            }), name, "ROLE_UPDATE");
            assertThat(granted.await(20, TimeUnit.SECONDS)).as("grant done, not committed").isTrue();

            CompletableFuture<Void> rename = runAs(
                    () -> permissions.update(permission, new PermissionRequest(name + "_RENAMED", null)),
                    "PERMISSION_UPDATE");
            awaitLockWait();
            assertThat(rename).as("the rename waits for the grant").isNotDone();
            commit.countDown();
            grant.get(20, TimeUnit.SECONDS);

            assertThatThrownBy(() -> rename.get(20, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .cause().isInstanceOf(BadRequestException.class).hasMessageContaining("held by an active role");
        } finally {
            commit.countDown(); // a failed assertion never leaves the held transaction open
        }
        assertThat(nameOf(permission)).isEqualTo(name);
        assertThat(isLinked(role, permission)).isTrue();
    }

    @Test
    void aGrantWaitsForAnInFlightRenameAndThenChecksTheRenamedName() throws Exception {
        String name = "LOCKTEST_" + suffix();
        String renamed = name + "_RENAMED";
        UUID permission = createPermission(name);
        UUID role = createRole();
        CountDownLatch renamedLatch = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);

        try {
            CompletableFuture<Void> rename = runAs(() -> tx.executeWithoutResult(status -> {
                permissions.update(permission, new PermissionRequest(renamed, null));
                renamedLatch.countDown();
                await(commit);
            }), "PERMISSION_UPDATE");
            assertThat(renamedLatch.await(20, TimeUnit.SECONDS)).as("rename done, not committed").isTrue();

            // the granting caller holds the old name only (e.g. its own role lost it a moment ago)
            CompletableFuture<Void> grant = runAs(() -> roles.addPermissions(role, Set.of(permission)), name,
                    "ROLE_UPDATE");
            awaitLockWait();
            assertThat(grant).as("the grant waits for the rename").isNotDone();
            commit.countDown();
            rename.get(20, TimeUnit.SECONDS);

            assertThatThrownBy(() -> grant.get(20, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .cause().isInstanceOf(AccessDeniedException.class).hasMessageContaining(renamed);
        } finally {
            commit.countDown();
        }
        assertThat(nameOf(permission)).isEqualTo(renamed);
        assertThat(isLinked(role, permission)).isFalse();
    }

    /** Runs on a worker thread of this test as a caller holding the authorities; the context is cleared after. */
    private CompletableFuture<Void> runAs(Runnable action, String... authorities) {
        return CompletableFuture.runAsync(() -> {
            authenticate(authorities);
            try {
                action.run();
            } finally {
                SecurityContextHolder.clearContext();
            }
        }, workers);
    }

    private static UUID createPermission(String name) {
        authenticate("PERMISSION_CREATE");
        UUID id = permissions.create(new PermissionRequest(name, "DL-19 lock test")).id();
        SecurityContextHolder.clearContext();
        return id;
    }

    private static UUID createRole() {
        authenticate("ROLE_CREATE");
        UUID id = roles.create(new RoleRequest("LOCKTEST_ROLE_" + suffix(), null, Set.of(), false)).id();
        SecurityContextHolder.clearContext();
        return id;
    }

    private static String nameOf(UUID permission) {
        return jdbc.queryForObject("select name from edms.permissions where id = ?", String.class, permission);
    }

    private static boolean isLinked(UUID role, UUID permission) {
        return jdbc.queryForObject("select count(*) from edms.role_permissions where role_id = ? and permission_id = ?",
                Integer.class, role, permission) == 1;
    }

    /**
     * Waits until a backend is blocked by another backend on a statement over the permissions table (polled on a
     * separate connection).
     */
    private static void awaitLockWait() throws SQLException, InterruptedException {
        try (Connection c = DriverManager.getConnection(V1ChainPostgres.jdbcUrl(POSTGRES), POSTGRES.getUsername(),
                POSTGRES.getPassword()); Statement s = c.createStatement()) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (System.nanoTime() < deadline) {
                try (ResultSet rs = s.executeQuery("select count(*) from pg_stat_activity"
                        + " where datname = current_database() and wait_event_type = 'Lock'"
                        + " and cardinality(pg_blocking_pids(pid)) > 0 and query ilike '%permissions%'")) {
                    rs.next();
                    if (rs.getInt(1) > 0) {
                        return;
                    }
                }
                Thread.sleep(50);
            }
        }
        throw new AssertionError("no backend waited on a lock within 15 s");
    }

    private static void authenticate(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("tester", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("not released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }
}
