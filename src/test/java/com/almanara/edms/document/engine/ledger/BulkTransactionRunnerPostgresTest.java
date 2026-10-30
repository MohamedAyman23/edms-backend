package com.almanara.edms.document.engine.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.exception.LockNotAvailableClassifier;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.RunOutcome;
import com.almanara.edms.support.LoopbackContainers;
import com.almanara.testfixtures.bulkrunner.BulkRunnerEntities;
import com.almanara.testfixtures.bulkrunner.BulkRunnerEntities.Child;
import com.almanara.testfixtures.bulkrunner.BulkRunnerEntities.Probe;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/**
 * Spec 011 T030.2: experiments X0-X7 on a disposable PostgreSQL 16 container, with test-owned tables only (no Flyway,
 * no application schema, no V33). They characterize how {@link BulkTransactionRunner}, the application's JPA
 * transaction manager and {@code JdbcClient} behave together, and they check the runner against the approved Case 1/2/3
 * classification (plan B.0.5, B.3). Each test prints a {@code [T030.2-EVIDENCE]} line. A skipped class proves nothing.
 */
@Testcontainers(disabledWithoutDocker = true)
class BulkTransactionRunnerPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    // ------------------------------------------------------------------ test-owned beans (entities: BulkRunnerEntities)

    /** A joined, read-only transactional collaborator, like {@code DataFetcherService.requireWithinRowLimit}'s class. */
    @Transactional(readOnly = true)
    public static class ReadOnlyCollaborator {
        public void failWithInvalidArgument() {
            throw new IllegalArgumentException("probe");
        }

        public void succeed() {
        }
    }

    @Configuration
    @EntityScan(basePackageClasses = BulkRunnerEntities.class)
    @Import(BulkTransactionRunner.class)
    static class TestConfig {

        @Bean
        ReadOnlyCollaborator readOnlyCollaborator() {
            return new ReadOnlyCollaborator();
        }

        @Bean
        EntityManager sharedEntityManager(EntityManagerFactory entityManagerFactory) {
            return SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        }

        @Bean
        JdbcClient jdbcClient(DataSource dataSource) {
            return JdbcClient.create(dataSource);
        }
    }

    @BeforeAll
    static void createTestOwnedTables() throws SQLException {
        try (Connection c = connection(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE x_probe (id uuid PRIMARY KEY, code varchar(60) UNIQUE)");
            s.execute("CREATE TABLE x_jdbc (id uuid PRIMARY KEY, note text)");
            s.execute("CREATE TABLE x_parent (id uuid PRIMARY KEY)");
            s.execute("CREATE TABLE x_child (id uuid PRIMARY KEY, parent_id uuid, CONSTRAINT x_child_parent "
                    + "FOREIGN KEY (parent_id) REFERENCES x_parent (id) DEFERRABLE INITIALLY DEFERRED)");
            s.execute("CREATE TABLE x_lock (id int PRIMARY KEY, v int NOT NULL DEFAULT 0)");
        }
    }

    private ApplicationContextRunner runner(String... extra) {
        ApplicationContextRunner base = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, HibernateJpaAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues("spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.jpa.hibernate.ddl-auto=none");
        return extra.length == 0 ? base : base.withPropertyValues(extra);
    }

    private static void evidence(String message) {
        System.out.println("[T030.2-EVIDENCE] " + message);
    }

    // ------------------------------------------------------------------ X0

    @Test
    void x0_theTransactionManagerIsJpaAndAJdbcClientBuiltFromTheApplicationDataSourceWorks() {
        runner().run(context -> {
            PlatformTransactionManager manager = context.getBean(PlatformTransactionManager.class);
            JdbcClient jdbc = context.getBean(JdbcClient.class);
            boolean autoConfigurationPresent = classPresent("org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration");
            evidence("X0 transactionManager=" + manager.getClass().getName() + " jdbcClientAutoConfigurationClassPresent="
                    + autoConfigurationPresent);
            assertThat(manager).isInstanceOf(JpaTransactionManager.class);
            assertThat(((JpaTransactionManager) manager).getDataSource()).isSameAs(context.getBean(DataSource.class));
            assertThat(jdbc.sql("select 1").query(Integer.class).single()).isEqualTo(1);
        });
    }

    // ------------------------------------------------------------------ X1

    @Test
    void x1_aJpaWriteAndAJdbcClientStatementShareOneBackendAndOneTransaction() {
        runner().run(context -> {
            BulkTransactionRunner runner = context.getBean(BulkTransactionRunner.class);
            EntityManager em = context.getBean(EntityManager.class);
            JdbcClient jdbc = context.getBean(JdbcClient.class);

            UUID rolledBack = UUID.randomUUID();
            RunOutcome<String[]> rolled = runner.run(() -> {
                em.persist(new Probe(rolledBack, "x1-r-" + rolledBack));
                jdbc.sql("insert into x_jdbc (id, note) values (:id, 'x1')").param("id", rolledBack).update();
                return identities(em, jdbc);
            }, result -> true);
            evidence("X1 rolledBack classification=" + rolled.classification() + " jpa=" + rolled.result()[0]
                    + " jdbc=" + rolled.result()[1]);
            assertThat(rolled.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
            assertThat(rolled.result()[0]).as("same backend and transaction on both paths")
                    .isEqualTo(rolled.result()[1]);
            assertThat(count("select count(*) from x_probe where id = '" + rolledBack + "'")).isZero();
            assertThat(count("select count(*) from x_jdbc where id = '" + rolledBack + "'")).isZero();

            UUID committed = UUID.randomUUID();
            RunOutcome<String[]> done = runner.run(() -> {
                em.persist(new Probe(committed, "x1-c-" + committed));
                jdbc.sql("insert into x_jdbc (id, note) values (:id, 'x1')").param("id", committed).update();
                return identities(em, jdbc);
            });
            evidence("X1 committed classification=" + done.classification() + " completionStatus="
                    + done.completionStatus());
            assertThat(done.classification()).isEqualTo(Classification.COMMITTED);
            assertThat(count("select count(*) from x_probe where id = '" + committed + "'")).isEqualTo(1);
            assertThat(count("select count(*) from x_jdbc where id = '" + committed + "'")).isEqualTo(1);
        });
    }

    private static String[] identities(EntityManager em, JdbcClient jdbc) {
        String sql = "select pg_backend_pid() || ':' || txid_current()";
        return new String[] { String.valueOf(em.createNativeQuery(sql).getSingleResult()),
                jdbc.sql(sql).query(String.class).single() };
    }

    // ------------------------------------------------------------------ X2

    @Test
    void x2_aJdbcReadSeesJpaChangesOnlyAfterAnExplicitFlush() {
        runner().run(context -> {
            BulkTransactionRunner runner = context.getBean(BulkTransactionRunner.class);
            EntityManager em = context.getBean(EntityManager.class);
            JdbcClient jdbc = context.getBean(JdbcClient.class);
            UUID id = UUID.randomUUID();
            String where = "select count(*) from x_probe where id = :id";

            RunOutcome<long[]> outcome = runner.run(() -> {
                em.persist(new Probe(id, "x2-" + id));
                long jdbcBeforeFlush = jdbc.sql(where).param("id", id).query(Long.class).single();
                long nativeBeforeFlush = ((Number) em.createNativeQuery(where.replace(":id", "'" + id + "'"))
                        .getSingleResult()).longValue();
                em.flush();
                long jdbcAfterFlush = jdbc.sql(where).param("id", id).query(Long.class).single();
                return new long[] { jdbcBeforeFlush, nativeBeforeFlush, jdbcAfterFlush };
            }, result -> true);
            long[] seen = outcome.result();
            evidence("X2 jdbcBeforeFlush=" + seen[0] + " entityManagerNativeBeforeFlush=" + seen[1]
                    + " jdbcAfterFlush=" + seen[2]);
            assertThat(outcome.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
            assertThat(seen[2]).as("visible to JDBC after an explicit flush").isEqualTo(1);
        });
    }

    // ------------------------------------------------------------------ X3

    @Test
    void x3_aCommitTimeFailureIsUncertainAndAFlushedBodyFailureIsAConfirmedRollback() {
        runner().run(context -> {
            BulkTransactionRunner runner = context.getBean(BulkTransactionRunner.class);
            EntityManager em = context.getBean(EntityManager.class);

            // (a) deferrable FK violation: PostgreSQL reports it only at COMMIT, flushed or not
            UUID orphan = UUID.randomUUID();
            RunOutcome<String> deferred = runner.run(() -> {
                em.persist(new Child(orphan, UUID.randomUUID()));
                em.flush();
                return "flushed";
            });
            describe("X3a deferred FK, flushed in the body", deferred);
            assertThat(deferred.classification()).isEqualTo(Classification.UNCERTAIN);
            assertThat(deferred.transactionFailure()).as("raised by commit()").isNotNull();
            assertThat(count("select count(*) from x_child where id = '" + orphan + "'")).isZero();

            // (b) immediate unique violation, not flushed: raised by commit() after Spring/Hibernate flush at commit
            String shared = "x3-dup-" + UUID.randomUUID();
            UUID first = UUID.randomUUID();
            UUID second = UUID.randomUUID();
            RunOutcome<String> unflushed = runner.run(() -> {
                em.persist(new Probe(first, shared));
                em.persist(new Probe(second, shared));
                return "unflushed";
            });
            describe("X3b unique violation, not flushed", unflushed);
            assertThat(unflushed.classification()).isEqualTo(Classification.UNCERTAIN);
            assertThat(unflushed.transactionFailure()).isNotNull();
            assertThat(count("select count(*) from x_probe where code = '" + shared + "'")).isZero();

            // (c) the same violation with an explicit flush: a body failure, then the runner's own confirmed rollback
            String sharedFlushed = "x3-dup-" + UUID.randomUUID();
            RunOutcome<String> flushed = runner.run(() -> {
                em.persist(new Probe(UUID.randomUUID(), sharedFlushed));
                em.persist(new Probe(UUID.randomUUID(), sharedFlushed));
                em.flush();
                return "unreachable";
            });
            describe("X3c unique violation, flushed in the body", flushed);
            assertThat(flushed.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
            assertThat(flushed.bodyFailure()).isNotNull();
            assertThat(flushed.transactionFailure()).isNull();
            assertThat(count("select count(*) from x_probe where code = '" + sharedFlushed + "'")).isZero();
        });
    }

    private static void describe(String label, RunOutcome<?> outcome) {
        evidence(label + " -> classification=" + outcome.classification() + " completionStatus="
                + statusName(outcome.completionStatus()) + " bodyFailure=" + name(outcome.bodyFailure())
                + " transactionFailure=" + name(outcome.transactionFailure()) + " rollbackOnlyObserved="
                + outcome.rollbackOnlyObserved() + " (local=" + outcome.localRollbackOnly() + ", global="
                + outcome.globalRollbackOnly() + ") sqlState="
                + LockNotAvailableClassifier.sqlState(outcome.transactionFailure() != null
                        ? outcome.transactionFailure() : outcome.bodyFailure()).orElse("-"));
    }

    private static String statusName(int status) {
        return switch (status) {
            case TransactionSynchronization.STATUS_COMMITTED -> "COMMITTED";
            case TransactionSynchronization.STATUS_ROLLED_BACK -> "ROLLED_BACK";
            case TransactionSynchronization.STATUS_UNKNOWN -> "UNKNOWN";
            default -> "NOT_CALLED";
        };
    }

    private static String name(Throwable t) {
        return t == null ? "-" : t.getClass().getName();
    }

    // ------------------------------------------------------------------ X4

    @Test
    void x4_aCaughtExceptionFromAJoinedTransactionalCollaboratorLeavesTheTransactionRollbackOnly() {
        runner().run(context -> {
            BulkTransactionRunner runner = context.getBean(BulkTransactionRunner.class);
            PlatformTransactionManager manager = context.getBean(PlatformTransactionManager.class);
            ReadOnlyCollaborator collaborator = context.getBean(ReadOnlyCollaborator.class);
            JdbcClient jdbc = context.getBean(JdbcClient.class);

            // baseline, outside the runner: what the manager itself reports and what commit() then does
            TransactionStatus raw = manager.getTransaction(new DefaultTransactionDefinition(
                    TransactionDefinition.PROPAGATION_REQUIRES_NEW));
            String commitResult;
            try {
                try {
                    collaborator.failWithInvalidArgument();
                } catch (IllegalArgumentException expected) {
                    // caught, as the executor does for requireWithinRowLimit
                }
                DefaultTransactionStatus detailed = (DefaultTransactionStatus) raw;
                evidence("X4 baseline after the caught exception: isRollbackOnly=" + raw.isRollbackOnly() + " local="
                        + detailed.isLocalRollbackOnly() + " global=" + detailed.isGlobalRollbackOnly());
                assertThat(raw.isRollbackOnly()).isTrue();
            } finally {
                try {
                    manager.commit(raw);
                    commitResult = "returned normally";
                } catch (RuntimeException e) {
                    commitResult = e.getClass().getName();
                }
            }
            evidence("X4 baseline commit() on that transaction -> " + commitResult);

            // through the runner: the ledger-only write must not be committed as Case 1
            UUID attempted = UUID.randomUUID();
            RunOutcome<String> caught = runner.run(() -> {
                try {
                    collaborator.failWithInvalidArgument();
                } catch (IllegalArgumentException expected) {
                    // typed result found before any effect
                }
                jdbc.sql("insert into x_jdbc (id, note) values (:id, 'x4 ledger-only attempt')")
                        .param("id", attempted).update();
                return "typed result";
            });
            describe("X4 runner, collaborator threw and was caught", caught);
            assertThat(caught.rollbackOnlyObserved()).isTrue();
            assertThat(caught.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
            assertThat(count("select count(*) from x_jdbc where id = '" + attempted + "'")).isZero();

            // control: a collaborator that does not throw leaves the transaction healthy
            UUID healthy = UUID.randomUUID();
            RunOutcome<String> control = runner.run(() -> {
                collaborator.succeed();
                jdbc.sql("insert into x_jdbc (id, note) values (:id, 'x4 control')").param("id", healthy).update();
                return "ok";
            });
            describe("X4 control", control);
            assertThat(control.rollbackOnlyObserved()).isFalse();
            assertThat(control.classification()).isEqualTo(Classification.COMMITTED);
            assertThat(count("select count(*) from x_jdbc where id = '" + healthy + "'")).isEqualTo(1);
        });
    }

    // ------------------------------------------------------------------ X5

    @Test
    void x5_aBackendKilledBeforeCommitOrBeforeRollbackIsUncertainAndNothingSurvives() {
        runner().run(context -> {
            BulkTransactionRunner runner = context.getBean(BulkTransactionRunner.class);
            JdbcClient jdbc = context.getBean(JdbcClient.class);

            UUID beforeCommit = UUID.randomUUID();
            RunOutcome<String> commitKilled = runner.run(() -> {
                jdbc.sql("insert into x_jdbc (id, note) values (:id, 'x5 commit')").param("id", beforeCommit).update();
                terminateOwnBackend(jdbc);
                return "terminated";
            });
            describe("X5a backend terminated before commit()", commitKilled);
            assertThat(commitKilled.classification()).isEqualTo(Classification.UNCERTAIN);
            assertThat(count("select count(*) from x_jdbc where id = '" + beforeCommit + "'")).isZero();

            UUID beforeRollback = UUID.randomUUID();
            RunOutcome<String> rollbackKilled = runner.run(() -> {
                jdbc.sql("insert into x_jdbc (id, note) values (:id, 'x5 rollback')").param("id", beforeRollback)
                        .update();
                terminateOwnBackend(jdbc);
                return "terminated";
            }, result -> true);
            describe("X5b backend terminated before rollback()", rollbackKilled);
            assertThat(rollbackKilled.classification()).isEqualTo(Classification.UNCERTAIN);
            assertThat(count("select count(*) from x_jdbc where id = '" + beforeRollback + "'")).isZero();
        });
    }

    private static void terminateOwnBackend(JdbcClient jdbc) throws Exception {
        int pid = jdbc.sql("select pg_backend_pid()").query(Integer.class).single();
        try (Connection c = connection(); PreparedStatement ps = c.prepareStatement("select pg_terminate_backend(?)")) {
            ps.setInt(1, pid);
            ps.execute();
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (count("select count(*) from pg_stat_activity where pid = " + pid) > 0) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("HARNESS: the terminated backend is still listed");
            }
            Thread.onSpinWait();
        }
    }

    // ------------------------------------------------------------------ X6

    @Test
    void x6a_lockNotAvailableThroughJdbcClientIsClassifiedBySqlState() {
        runner().run(context -> {
            BulkTransactionRunner runner = context.getBean(BulkTransactionRunner.class);
            JdbcClient jdbc = context.getBean(JdbcClient.class);
            int row = newLockRow();
            try (Connection holder = connection()) {
                holder.setAutoCommit(false);
                execute(holder, "select id from x_lock where id = " + row + " for update");
                RunOutcome<String> outcome = runner.run(() -> {
                    jdbc.sql("select set_config('lock_timeout', '300ms', true)").query(String.class).single();
                    jdbc.sql("select id from x_lock where id = :id for update").param("id", row).query().listOfRows();
                    return "unreachable";
                });
                describe("X6a 55P03", outcome);
                assertThat(outcome.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
                assertThat(LockNotAvailableClassifier.isLockNotAvailable(outcome.bodyFailure())).isTrue();
                assertThat(LockNotAvailableClassifier.sqlState(outcome.bodyFailure())).contains("55P03");
                holder.rollback();
            }
        });
    }

    @Test
    void x6b_aDeadlockThroughJdbcClientCarriesSqlState40P01() {
        runner().run(context -> {
            BulkTransactionRunner runner = context.getBean(BulkTransactionRunner.class);
            JdbcClient jdbc = context.getBean(JdbcClient.class);
            int one = newLockRow();
            int two = newLockRow();
            CountDownLatch runnerHoldsTwo = new CountDownLatch(1);
            ExecutorService threads = Executors.newFixedThreadPool(2);
            try (Connection other = connection()) {
                other.setAutoCommit(false);
                execute(other, "select id from x_lock where id = " + one + " for update");

                // the runner side waits first, so its deadlock check fires first and it is the victim
                Future<RunOutcome<String>> runnerSide = threads.submit(() -> runner.run(() -> {
                    jdbc.sql("select id from x_lock where id = :id for update").param("id", two).query().listOfRows();
                    runnerHoldsTwo.countDown();
                    jdbc.sql("select id from x_lock where id = :id for update").param("id", one).query().listOfRows();
                    return "got the second lock";
                }));
                assertThat(runnerHoldsTwo.await(30, TimeUnit.SECONDS)).isTrue();
                awaitLockWaiters(1);
                Future<String> otherSide = threads.submit(() -> {
                    try {
                        execute(other, "select id from x_lock where id = " + two + " for update");
                        return "-";
                    } catch (SQLException e) {
                        return e.getSQLState();
                    }
                });

                RunOutcome<String> outcome = runnerSide.get(60, TimeUnit.SECONDS);
                String otherState = otherSide.isDone() ? otherSide.get() : "(still waiting)";
                other.rollback();
                describe("X6b deadlock (other side state=" + otherState + ")", outcome);
                assertThat(LockNotAvailableClassifier.sqlState(outcome.bodyFailure())).contains("40P01");
                assertThat(LockNotAvailableClassifier.isLockNotAvailable(outcome.bodyFailure()))
                        .as("a deadlock is not lock_not_available").isFalse();
                assertThat(outcome.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
            } finally {
                threads.shutdownNow();
            }
        });
    }

    @Test
    void x6c_aSerializationFailureThroughJdbcClientCarriesSqlState40001() {
        runner().run(context -> {
            BulkTransactionRunner runner = context.getBean(BulkTransactionRunner.class);
            JdbcClient jdbc = context.getBean(JdbcClient.class);
            int row = newLockRow();
            RunOutcome<String> outcome = runner.run(() -> {
                jdbc.sql("set transaction isolation level repeatable read").update();
                jdbc.sql("select v from x_lock where id = :id").param("id", row).query(Integer.class).single();
                try (Connection other = connection()) {
                    execute(other, "update x_lock set v = v + 1 where id = " + row);
                }
                jdbc.sql("update x_lock set v = v + 10 where id = :id").param("id", row).update();
                return "unreachable";
            });
            describe("X6c serialization failure", outcome);
            assertThat(LockNotAvailableClassifier.sqlState(outcome.bodyFailure())).contains("40001");
            assertThat(outcome.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        });
    }

    // ------------------------------------------------------------------ X7

    @Test
    void x7_aLocalLockTimeoutIsSavedOverriddenAndRestoredAndNeverLeaksIntoThePooledSession() {
        runner("spring.datasource.hikari.maximum-pool-size=1",
                "spring.datasource.hikari.connection-init-sql=SET lock_timeout = '1500ms'").run(context -> {
            BulkTransactionRunner runner = context.getBean(BulkTransactionRunner.class);
            JdbcClient jdbc = context.getBean(JdbcClient.class);

            RunOutcome<List<String>> cycle = runner.run(() -> {
                String original = setting(jdbc);
                jdbc.sql("select set_config('lock_timeout', '200ms', true)").query(String.class).single();
                String during = setting(jdbc);
                jdbc.sql("select set_config('lock_timeout', :v, true)").param("v", original).query(String.class)
                        .single();
                return List.of(original, during, setting(jdbc));
            });
            evidence("X7 save/override/restore -> " + cycle.result() + " classification=" + cycle.classification());
            assertThat(cycle.classification()).isEqualTo(Classification.COMMITTED);
            assertThat(cycle.result()).containsExactly("1500ms", "200ms", "1500ms");

            // the restored value governs a later lock wait (not the 200 ms override)
            int row = newLockRow();
            long elapsedMillis;
            try (Connection holder = connection()) {
                holder.setAutoCommit(false);
                execute(holder, "select id from x_lock where id = " + row + " for update");
                long started = System.nanoTime();
                RunOutcome<String> waited = runner.run(() -> {
                    String original = setting(jdbc);
                    jdbc.sql("select set_config('lock_timeout', '200ms', true)").query(String.class).single();
                    jdbc.sql("select set_config('lock_timeout', :v, true)").param("v", original)
                            .query(String.class).single();
                    jdbc.sql("select id from x_lock where id = :id for update").param("id", row).query().listOfRows();
                    return "unreachable";
                });
                elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
                holder.rollback();
                evidence("X7 wait under the restored value ended after " + elapsedMillis + " ms with "
                        + LockNotAvailableClassifier.sqlState(waited.bodyFailure()).orElse("-"));
                assertThat(LockNotAvailableClassifier.isLockNotAvailable(waited.bodyFailure())).isTrue();
            }
            assertThat(elapsedMillis).as("lower bound only: the 1500 ms session value, not the 200 ms override")
                    .isGreaterThanOrEqualTo(1000);

            // the override without a restore, committed or rolled back, does not outlive its transaction
            runner.run(() -> {
                jdbc.sql("select set_config('lock_timeout', '200ms', true)").query(String.class).single();
                return "committed with the override";
            });
            runner.run(() -> {
                jdbc.sql("select set_config('lock_timeout', '200ms', true)").query(String.class).single();
                return "rolled back with the override";
            }, result -> true);
            RunOutcome<String> after = runner.run(() -> setting(jdbc));
            evidence("X7 next transaction on the same pooled connection sees " + after.result());
            assertThat(after.result()).isEqualTo("1500ms");
        });
    }

    private static String setting(JdbcClient jdbc) {
        return jdbc.sql("select current_setting('lock_timeout')").query(String.class).single();
    }

    // ------------------------------------------------------------------ helpers

    private static boolean classPresent(String name) {
        try {
            Class.forName(name);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private static final AtomicInteger NEXT_ROW = new AtomicInteger(1000);

    private static int newLockRow() throws SQLException {
        int id = NEXT_ROW.incrementAndGet();
        try (Connection c = connection()) {
            execute(c, "insert into x_lock (id) values (" + id + ")");
        }
        return id;
    }

    private static void execute(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static long count(String sql) throws SQLException {
        try (Connection c = connection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static void awaitLockWaiters(int expected) throws SQLException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (count("select count(*) from pg_stat_activity where wait_event_type = 'Lock'") < expected) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("HARNESS: no session is waiting for a lock");
            }
            Thread.onSpinWait();
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
