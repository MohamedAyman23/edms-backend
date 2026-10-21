package com.almanara.edms.document.type;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.IntStream;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.document.numbering.NumberingService;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;

/**
 * Spec 011 FX-05: two {@code ShipmentDefaultsService.replace} calls racing each other must run one after the other,
 * so the flagged set can never merge past 50 types. A test-owned connection holds the advisory lock while both calls
 * are started; once both are seen waiting on it (in {@code pg_locks}) it is released, and the calls then run in turn
 * on fresh data. Disposable container bound to the loopback interface only; skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentDefaultsConcurrencyPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        // the database is reachable from this machine only
        POSTGRES.withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                .withPortBindings(new PortBinding(Ports.Binding.bindIp("127.0.0.1"), new ExposedPort(5432))));
    }

    private static final long WAIT_SECONDS = 30;

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import(JpaAuditingConfig.class)
    static class TestConfig {

        @Bean
        AuditLogService auditLogService() {
            return mock(AuditLogService.class);
        }

        @Bean
        NumberingService numberingService() {
            return mock(NumberingService.class);
        }

        @Bean
        DocumentTypeReadiness documentTypeReadiness(
                com.almanara.edms.document.template.repository.TemplateVersionRepository templateVersions,
                NumberingService numbering) {
            return new DocumentTypeReadiness(templateVersions, numbering);
        }

        @Bean
        ShipmentDefaultsService shipmentDefaultsService(DocumentTypeRepository types, DocumentTypeReadiness readiness,
                AuditLogService audit) {
            return new ShipmentDefaultsService(types, readiness, audit);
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
                        "spring.jpa.open-in-view=false",
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    @BeforeEach
    void noFlagsLeftBehind() {
        // the container is shared by the tests of this class; a test starts from an empty flagged set
        runner().run(ctx -> new JdbcTemplate(ctx.getBean(DataSource.class))
                .update("update edms.document_types set shipment_default = false where shipment_default"));
    }

    @Test
    void twoRacingReplacementsRunOneAfterTheOtherFromAnEmptySet() {
        runner().run(ctx -> raceTwoReplacements(ctx.getBean(DataSource.class), ctx.getBean(ShipmentDefaultsService.class),
                ctx.getBean(AuditLogService.class), false));
    }

    @Test
    void twoRacingReplacementsRunOneAfterTheOtherFromADisjointStartingType() {
        runner().run(ctx -> raceTwoReplacements(ctx.getBean(DataSource.class), ctx.getBean(ShipmentDefaultsService.class),
                ctx.getBean(AuditLogService.class), true));
    }

    @Test
    void theLockQueryRefusesToRunOutsideATransaction() {
        runner().run(ctx -> {
            DocumentTypeRepository repository = ctx.getBean(DocumentTypeRepository.class);

            assertThatThrownBy(() -> repository.lockShipmentDefaults(ShipmentDefaultsService.LOCK_KEY))
                    .isInstanceOf(IllegalTransactionStateException.class);

            assertThat(advisoryLocks(new JdbcTemplate(ctx.getBean(DataSource.class)), false))
                    .as("no advisory lock is taken").isZero();
        });
    }

    private void raceTwoReplacements(DataSource dataSource, ShipmentDefaultsService service, AuditLogService audit,
            boolean withStartingType) throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        List<UUID> setA = types(jdbc, "A" + tag, 50);
        List<UUID> setB = types(jdbc, "B" + tag, 50);
        UUID start = null;
        if (withStartingType) {
            start = types(jdbc, "S" + tag, 1).get(0);
            jdbc.update("update edms.document_types set shipment_default = true where id = ?", start);
        }

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection holder = dataSource.getConnection()) {
            // the holder takes the lock in a transaction of its own, so both replacements have to queue behind it
            holder.setAutoCommit(false);
            try (PreparedStatement ps = holder.prepareStatement("select pg_advisory_xact_lock(?)")) {
                ps.setLong(1, ShipmentDefaultsService.LOCK_KEY);
                ps.execute();
            }

            Future<?> first = pool.submit(() -> service.replace(setA, false));
            Future<?> second = pool.submit(() -> service.replace(setB, false));

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
            while (advisoryLocks(jdbc, true) < 2) {
                if (first.isDone() || second.isDone()) {
                    // a call that finishes while the lock is held did not wait for it: surface why
                    (first.isDone() ? first : second).get();
                    throw new AssertionError("a replacement finished while the advisory lock was held");
                }
                assertThat(System.nanoTime()).as("both replacements wait on the lock").isLessThan(deadline);
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
            }
            // one granted row (the holder) plus the two waiting ones
            assertThat(advisoryLocks(jdbc, false)).as("the holder owns the lock, two requests wait").isEqualTo(3);
            holder.rollback();

            first.get(WAIT_SECONDS, TimeUnit.SECONDS); // neither fails, in particular not on an optimistic lock
            second.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            assertThat(e.getCause()).isNotInstanceOf(ObjectOptimisticLockingFailureException.class);
            throw e;
        } finally {
            pool.shutdownNow();
        }

        ArgumentCaptor<Object> before = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> after = ArgumentCaptor.forClass(Object.class);
        verify(audit, times(2)).logAction(eq("DocumentType"), eq("shipment-defaults"), eq("SHIPMENT_DEFAULTS_UPDATE"),
                before.capture(), after.capture());
        Set<UUID> firstBefore = ids(before.getAllValues().get(0));
        Set<UUID> firstAfter = ids(after.getAllValues().get(0));
        Set<UUID> secondBefore = ids(before.getAllValues().get(1));
        Set<UUID> secondAfter = ids(after.getAllValues().get(1));

        assertThat(firstBefore).isEqualTo(start == null ? Set.<UUID>of() : Set.of(start));
        assertThat(secondBefore).as("the second call saw what the first one wrote").isEqualTo(firstAfter);
        assertThat(List.of(Set.copyOf(setA), Set.copyOf(setB))).contains(firstAfter, secondAfter);

        Set<UUID> flagged = new HashSet<>(jdbc.queryForList(
                "select id from edms.document_types where shipment_default", UUID.class));
        assertThat(flagged).as("the flagged set is exactly the last replacement").isEqualTo(secondAfter);
        assertThat(flagged).hasSizeLessThanOrEqualTo(ShipmentDefaultsService.MAX_DEFAULTS);
        assertThat(advisoryLocks(jdbc, false)).as("no advisory lock is left behind").isZero();
    }

    /** Advisory locks on the service's key; a bigint key is split by PostgreSQL into classid (high) and objid (low). */
    private static long advisoryLocks(JdbcTemplate jdbc, boolean ungrantedOnly) {
        Long count = jdbc.queryForObject("select count(*) from pg_locks where locktype = 'advisory' and objsubid = 1 "
                + "and ((classid::bigint << 32) | objid::bigint) = ?" + (ungrantedOnly ? " and not granted" : ""),
                Long.class, ShipmentDefaultsService.LOCK_KEY);
        return count == null ? 0 : count;
    }

    private static Set<UUID> ids(Object auditValue) {
        Collection<?> ids = (Collection<?>) ((Map<?, ?>) auditValue).get("documentTypeIds");
        Set<UUID> result = new HashSet<>();
        ids.forEach(id -> result.add((UUID) id));
        return result;
    }

    /** {@code count} active, unflagged document types with codes {@code prefix + 00..}. */
    private static List<UUID> types(JdbcTemplate jdbc, String prefix, int count) {
        List<UUID> created = new ArrayList<>();
        IntStream.range(0, count).forEach(i -> {
            UUID id = UUID.randomUUID();
            jdbc.update("insert into edms.document_types(id, code, name) values (?,?,?)", id,
                    prefix + String.format("%02d", i), prefix + " type " + i);
            created.add(id);
        });
        return created;
    }
}
