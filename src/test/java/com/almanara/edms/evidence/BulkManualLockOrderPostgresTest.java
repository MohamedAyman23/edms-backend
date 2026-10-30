package com.almanara.edms.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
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
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.ClockConfig;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.engine.controller.DocumentGenerationController;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.dto.UnifiedDocumentGenerationRequest;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.engine.service.ItemDecision;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.CreateCommand;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.RetryCommand;
import com.almanara.edms.document.engine.service.ShipmentBulkItemExecutor.RetryResult;
import com.almanara.edms.document.generated.GeneratedDocumentMapperImpl;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.numbering.NumberingConfigurationMapperImpl;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionMapperImpl;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.service.ShipmentCustomValuesService;
import com.almanara.edms.support.LoopbackContainers;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 S1 evidence (E3): lock order of the EXISTING create / retry / manual paths on the real V1-V33 schema, with
 * the real application beans. No ledger or X2 component exists or is used.
 * <ul>
 * <li>Bulk side: the real {@link ShipmentBulkItemExecutor} bodies ({@code decideCreate} / {@code decideRetry}) run inside
 * the real {@link BulkTransactionRunner} transaction, as the item protocol runs them, with the real
 * GeneratedDocumentService / NumberingService / OutboxMessagePublisher / AuditLogService. No gate or ledger row is
 * used: the lock order asserted is the executor body's own.</li>
 * <li>Manual side: the real {@link DocumentGenerationController} bean invoked directly (its @Transactional is applied
 * by the Spring proxy; method security is not active, so @PreAuthorize is not exercised).</li>
 * <li>Mocked: file storage, the data fetcher, the data-access guard, signatures, the engine, RabbitMQ.</li>
 * </ul>
 * D1/D2 are deterministic lock-order probes. D3-D6 are bounded concurrency smoke runs: finite runs show only the absence
 * of deadlock/serialization/lock-timeout errors in those runs, never deadlock freedom.
 * D7 tests one hypothesis only (see its javadoc): that {@code GeneratedDocumentService.update} does not flush a dirty
 * document before it takes the shipment lock.
 */
@Testcontainers(disabledWithoutDocker = true)
class BulkManualLockOrderPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"))
            .withCommand("postgres", "-c", "log_statement=all", "-c", "log_lock_waits=on", "-c",
                    "log_line_prefix=%m [%p] ");

    private static final List<TableData> TABLES = List.of(new TableData("shipments", List.of(Map.of("id", "s"))));
    private static final int RACE_ITERATIONS = 5;
    private static final List<Connection> OPEN = new CopyOnWriteArrayList<>();
    private static AnnotationConfigApplicationContext ctx;
    private static ExecutorService pool;

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, GeneratedDocumentService.class,
            GeneratedDocumentMapperImpl.class, NumberingService.class, NumberingConfigurationMapperImpl.class,
            DocumentDataResolver.class, DocumentSelectionService.class, DocumentSelectionMapperImpl.class,
            ShipmentBulkItemExecutor.class, BulkTransactionRunner.class, OutboxMessagePublisher.class, AuditLogService.class,
            ShipmentCustomValuesService.class, DocumentGenerationController.class })
    static class TestConfig {

        @Bean
        ObjectMapper objectMapper() {
            return JsonMapper.builder().build();
        }

        @Bean
        RabbitTemplate rabbitTemplate() {
            return mock(RabbitTemplate.class);
        }

        @Bean
        FileStorageService fileStorageService() {
            return mock(FileStorageService.class);
        }

        @Bean
        DataFetcherService dataFetcherService() {
            DataFetcherService fetcher = mock(DataFetcherService.class);
            // the retry's snapshot refresh (replaceBulkSnapshot) only accepts registered tables
            org.mockito.Mockito.when(fetcher.isTableRegistered("shipments")).thenReturn(true);
            return fetcher;
        }

        @Bean
        DocumentDataAccess documentDataAccess() {
            return mock(DocumentDataAccess.class);
        }

        @Bean
        SignatureService signatureService() {
            return mock(SignatureService.class);
        }

        @Bean
        DocumentEngineService documentEngineService() {
            return mock(DocumentEngineService.class);
        }

        @Bean
        DocumentCodeGenerator documentCodeGenerator() {
            return mock(DocumentCodeGenerator.class);
        }
    }

    @BeforeAll
    static void start() {
        pool = Executors.newCachedThreadPool();
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms";
        ctx = new AnnotationConfigApplicationContext();
        TestPropertyValues.of("spring.datasource.url=" + url, "spring.datasource.username=" + POSTGRES.getUsername(),
                "spring.datasource.password=" + POSTGRES.getPassword(), "spring.flyway.schemas=edms",
                "spring.flyway.create-schemas=true", "spring.flyway.locations=classpath:db/migration",
                "spring.jpa.hibernate.ddl-auto=none", "spring.jpa.properties.hibernate.default_schema=edms",
                "app.outbox.confirm-timeout-ms=50").applyTo(ctx);
        // user configuration first, auto-configurations after it (the order ApplicationContextRunner uses)
        ctx.register(TestConfig.class);
        ctx.register(Configurations.getClasses(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class)));
        ctx.refresh();
    }

    @AfterAll
    static void stop() throws Exception {
        for (Connection c : OPEN) {
            try {
                if (!c.isClosed()) {
                    c.close();
                }
            } catch (SQLException ignored) {
                // closing rolls back
            }
        }
        pool.shutdownNow();
        ctx.close();
        String logs = POSTGRES.getLogs();
        ev("D total 'deadlock detected' log lines=" + count(logs, "deadlock detected"));
    }

    // ------------------------------------------------------------------ D1 / D2: deterministic lock order

    @Test
    void d1_bulkCreateWaitsOnTheNumberingRowWithoutHoldingTheShipmentLock() throws Exception {
        Fx fx = seed();
        try (Connection p1 = tx()) {
            long p1Pid = pid(p1);
            update(p1, "UPDATE edms.numbering_configurations SET current_sequence = current_sequence WHERE id = ?",
                    fx.numbering);
            Future<CreateResult> bf = async(() -> bulk(fx));
            Long waiter = awaitBlocked(p1Pid, bf);
            String shipmentProbe = nowait("shipments", fx.shipment);
            ev("D1 bulk decideCreate blocked by probe pid=" + p1Pid + " (waiter pid=" + waiter
                    + "); shipment NOWAIT probe -> " + (shipmentProbe == null ? "acquired (not held by bulk)"
                            : shipmentProbe));
            assertThat(bf.isDone()).isFalse();
            assertThat(shipmentProbe).as("bulk create must not hold the shipment lock while waiting for numbering")
                    .isNull();
            p1.rollback();
            CreateResult r = bf.get(60, TimeUnit.SECONDS);
            assertThat(r.created()).isTrue();
        }
        assertThat(counter(fx)).isEqualTo(1);
        assertThat(docs(fx.type)).isEqualTo(1);
        sqlEvidence();
    }

    @Test
    void d2_manualCreateHoldsTheNumberingRowWhileWaitingForTheShipmentLock() throws Exception {
        Fx fx = seed();
        try (Connection p2 = tx()) {
            long p2Pid = pid(p2);
            rows(p2, "SELECT id FROM edms.shipments WHERE id = ? FOR UPDATE", fx.shipment);
            Future<Object> mf = async(() -> manual(fx));
            Long waiter = awaitBlocked(p2Pid, mf);
            String numberingProbe = nowait("numbering_configurations", fx.numbering);
            ev("D2 manual generateUnified blocked by shipment holder pid=" + p2Pid + " (waiter pid=" + waiter
                    + "); numbering NOWAIT probe -> " + numberingProbe);
            assertThat(mf.isDone()).isFalse();
            assertThat(numberingProbe).as("manual create already holds the numbering row").isEqualTo("55P03");
            p2.rollback();
            assertThat(mf.get(60, TimeUnit.SECONDS)).isNotNull();
        }
        assertThat(counter(fx)).isEqualTo(1);
        assertThat(docs(fx.type)).isEqualTo(1);
    }

    // ------------------------------------------------------------------ D3-D6: bounded concurrency smoke runs

    @Test
    void d3_bulkCreateRacingManualCreateOfTheSameShipmentAndType() throws Exception {
        long deadlocksBefore = count(POSTGRES.getLogs(), "deadlock detected");
        List<String> summary = new ArrayList<>();
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            Fx fx = seed();
            CountDownLatch go = new CountDownLatch(1);
            Future<CreateResult> bf = async(() -> {
                go.await();
                return bulk(fx);
            });
            Future<Object> mf = async(() -> {
                go.await();
                return manual(fx);
            });
            go.countDown();
            Settled b = settle(bf);
            Settled m = settle(mf);
            assertNoDatabaseErrors("D3#" + i, b, m);
            assertThat(m.error).as("manual create always succeeds").isNull();
            boolean bulkCreated = b.error == null && ((CreateResult) b.value).created();
            if (b.error == null) {
                assertThat(((CreateResult) b.value).document()).isNotNull();
            }
            int docs = docs(fx.type);
            assertThat(b.error).as("bulk create returns a typed result").isNull();
            assertThat(docs).as("documents of the type").isEqualTo(bulkCreated ? 2 : 1);
            assertThat(distinctNumbers(fx.type)).isEqualTo(docs);
            assertThat(counter(fx)).as("counter equals committed documents").isEqualTo(docs);
            assertThat(outboxFor(fx.type)).as("one outbox row per committed document").isEqualTo(docs);
            summary.add(bulkCreated ? "bulk-created+manual" : "bulk-saw-existing(manual won)");
        }
        assertThat(orphanOutbox()).as("rolled-back items leave no outbox row").isZero();
        assertThat(count(POSTGRES.getLogs(), "deadlock detected")).isEqualTo(deadlocksBefore);
        ev("D3 " + RACE_ITERATIONS + " runs, same shipment+type: " + summary);
    }

    @Test
    void d4_bulkCreateRacingManualCreateOfDifferentTypesOnTheSameShipment() throws Exception {
        long deadlocksBefore = count(POSTGRES.getLogs(), "deadlock detected");
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            Fx a = seed();
            Fx b = seedType(a);
            CountDownLatch go = new CountDownLatch(1);
            Future<CreateResult> bf = async(() -> {
                go.await();
                return bulk(a);
            });
            Future<Object> mf = async(() -> {
                go.await();
                return manual(b);
            });
            go.countDown();
            Settled bs = settle(bf);
            Settled ms = settle(mf);
            assertNoDatabaseErrors("D4#" + i, bs, ms);
            assertThat(bs.error).isNull();
            assertThat(ms.error).isNull();
            assertThat(((CreateResult) bs.value).created()).isTrue();
            assertThat(docs(a.type)).isEqualTo(1);
            assertThat(docs(b.type)).isEqualTo(1);
            assertThat(counter(a)).isEqualTo(1);
            assertThat(counter(b)).isEqualTo(1);
        }
        assertThat(orphanOutbox()).isZero();
        assertThat(count(POSTGRES.getLogs(), "deadlock detected")).isEqualTo(deadlocksBefore);
        ev("D4 " + RACE_ITERATIONS + " runs, different types on one shipment: both created every time");
    }

    @Test
    void d5_bulkRetryRacingManualRequeueOfTheSameFailedDocument() throws Exception {
        long deadlocksBefore = count(POSTGRES.getLogs(), "deadlock detected");
        List<String> summary = new ArrayList<>();
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            Fx fx = seed();
            UUID docId = bulk(fx).document().getId();
            assertThat(ctx.getBean(GeneratedDocumentService.class).markGenerationFailed(docId, 1, "x")).isTrue();
            CountDownLatch go = new CountDownLatch(1);
            Future<RetryResult> bf = async(() -> {
                go.await();
                return retry(fx, docId);
            });
            Future<Object> mf = async(() -> {
                go.await();
                return ctx.getBean(DocumentGenerationController.class).requeue(docId, null);
            });
            go.countDown();
            Settled b = settle(bf);
            Settled m = settle(mf);
            assertNoDatabaseErrors("D5#" + i, b, m);
            for (Settled s : List.of(b, m)) {
                if (s.error != null) {
                    assertThat(s.error).as("only the documented conflict types are acceptable")
                            .isInstanceOfAny(ConflictException.class, OptimisticLockingFailureException.class);
                }
            }
            int successes = (b.error == null && ((RetryResult) b.value).status() == RetryResult.Status.REQUEUED ? 1 : 0)
                    + (m.error == null ? 1 : 0);
            assertThat(successes).as("exactly one requeue effect").isEqualTo(1);
            assertThat(one("SELECT generation_attempts FROM edms.generated_documents WHERE id = '" + docId + "'"))
                    .isEqualTo("2");
            assertThat(one("SELECT count(*) FROM edms.outbox_messages WHERE aggregate_id = '" + docId + "'"))
                    .isEqualTo("2");
            summary.add("bulk=" + (b.error == null ? ((RetryResult) b.value).status() : b.error.getClass().getSimpleName())
                    + " manual=" + (m.error == null ? "202" : m.error.getClass().getSimpleName()));
        }
        assertThat(count(POSTGRES.getLogs(), "deadlock detected")).isEqualTo(deadlocksBefore);
        ev("D5 " + RACE_ITERATIONS + " runs: " + summary);
    }

    @Test
    void d6_bulkCreateRacingAShipmentLockHolderThatTakesNoNumbering() throws Exception {
        long deadlocksBefore = count(POSTGRES.getLogs(), "deadlock detected");
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            Fx fx = seed();
            CountDownLatch go = new CountDownLatch(1);
            Future<CreateResult> bf = async(() -> {
                go.await();
                return bulk(fx);
            });
            Future<Object> cf = async(() -> {
                go.await();
                return ctx.getBean(ShipmentCustomValuesService.class).replace(fx.shipment, Map.of("k", "v"));
            });
            go.countDown();
            Settled b = settle(bf);
            Settled c = settle(cf);
            assertNoDatabaseErrors("D6#" + i, b, c);
            assertThat(b.error).isNull();
            assertThat(c.error).isNull();
            assertThat(((CreateResult) b.value).created()).isTrue();
            assertThat(docs(fx.type)).isEqualTo(1);
            assertThat(one("SELECT custom_values FROM edms.shipments WHERE id = '" + fx.shipment + "'"))
                    .contains("\"k\"");
        }
        assertThat(count(POSTGRES.getLogs(), "deadlock detected")).isEqualTo(deadlocksBefore);
        ev("D6 " + RACE_ITERATIONS + " runs, bulk create vs shipment custom-values PUT: both completed every time");
    }

    // ------------------------------------------------------------------ D7: update() attach against a bulk create

    /**
     * Spec 011 S-06, {@code final-plan.md} 12.3 / 12.5: tests the hypothesis that {@code GeneratedDocumentService.update}
     * flushes its dirty document before it takes the shipment lock (which would take the document row first and the
     * shipment second, the reverse of the retry's order). Scope: ONE dirty field ({@code runtimeValues}, the only
     * mutable mapped field), ONE attach to a shipment, held by a real bulk create that is stopped, by a table lock on
     * {@code outbox_messages}, after it has taken the numbering row and the shipment row. It cannot form a lock cycle
     * with the bulk create (update needs a DRAFT, the retry a FAILED document), so it observes the update's lock
     * state while it waits; it does NOT establish general deadlock freedom, other dirty fields, or the interplay with
     * {@code addDocument}/{@code removeDocument}.
     *
     * <p>
     * Evidence, in order of weight: (1) the server log of the update's own backend, from an offset taken before the
     * update starts: the shipment lock statement precedes the UPDATE of the document; (2) a row-lock probe on the
     * document while the update waits; (3) the wait events and statements of both blocked backends. Nothing is read from
     * {@code outbox_messages} before the holder has released.
     */
    @Test
    void d7_updateAttachWaitsForTheShipmentLockWithoutHoldingItsDocumentRow() throws Exception {
        long deadlocksBefore = count(POSTGRES.getLogs(), "deadlock detected");
        Fx fx = seed();
        Fx other = seedType(fx);
        UUID x = seedUnlinkedDraft(other);
        long versionBefore = Long.parseLong(one("SELECT coalesce(version, 0) FROM edms.generated_documents WHERE id = '"
                + x + "'"));

        Connection holder = tx();
        Future<CreateResult> bulkFuture = null;
        Future<Object> updateFuture = null;
        Settled bulkSettled;
        Settled updateSettled;
        String shipmentProbe;
        String numberingProbe;
        String documentProbe;
        long updatePid;
        int logOffset;
        try {
            long holderPid = pid(holder);
            update(holder, "SET LOCAL lock_timeout = '10s'");
            update(holder, "LOCK TABLE edms.outbox_messages IN ACCESS EXCLUSIVE MODE");

            bulkFuture = async(() -> bulk(fx));
            long bulkPid = awaitBlocked(holderPid, bulkFuture);
            awaitWaitingOn(bulkPid, Set.of("relation"), "outbox_messages");
            shipmentProbe = lockProbe("shipments", fx.shipment);
            numberingProbe = lockProbe("numbering_configurations", fx.numbering);

            logOffset = POSTGRES.getLogs().length();
            updateFuture = async(() -> ctx.getBean(GeneratedDocumentService.class).update(x,
                    new GeneratedDocumentRequest(null, other.type, null, null, null, null, null, null,
                            Map.of("k", "v"), fx.shipment)));
            updatePid = awaitBlockedReportingOutcome(bulkPid, updateFuture,
                    "shipment probe=" + shipmentProbe + ", numbering probe=" + numberingProbe);
            awaitWaitingOn(updatePid, Set.of("transactionid", "tuple"), "shipments", "for no key update");
            documentProbe = lockProbe("generated_documents", x);
        } finally {
            try {
                holder.rollback();
                holder.close();
            } catch (SQLException ignored) {
                // closing rolls back
            }
            bulkSettled = settleQuietly(bulkFuture);
            updateSettled = settleQuietly(updateFuture);
        }

        // ---- after the release and both futures settled
        assertThat(shipmentProbe).as("the stopped bulk create holds the shipment row").isEqualTo("55P03");
        assertThat(numberingProbe).as("the stopped bulk create holds the numbering row").isEqualTo("55P03");
        assertThat(documentProbe).as("the waiting update holds no lock on its document (NO_ROW or 55P03 fail)")
                .isEqualTo("ACQUIRED");
        assertThat(bulkSettled.error).as("bulk create").isNull();
        assertThat(((CreateResult) bulkSettled.value).created()).isTrue();
        assertThat(updateSettled.error).as("update attach").isNull();

        assertThat(one("SELECT shipment_id FROM edms.generated_documents WHERE id = '" + x + "'"))
                .isEqualTo(fx.shipment.toString());
        assertThat(one("SELECT status FROM edms.generated_documents WHERE id = '" + x + "'")).isEqualTo("DRAFT");
        assertThat(one("SELECT runtime_values FROM edms.generated_documents WHERE id = '" + x + "'")).contains("\"k\"");
        assertThat(Long.parseLong(one("SELECT coalesce(version, 0) FROM edms.generated_documents WHERE id = '" + x
                + "'"))).as("the UPDATE ran once").isEqualTo(versionBefore + 1);
        assertThat(docs(fx.type)).isEqualTo(1);
        assertThat(counter(fx)).isEqualTo(1);
        assertThat(outboxFor(fx.type)).as("the bulk document's outbox row").isEqualTo(1);
        assertThat(outboxFor(other.type)).as("the update queues nothing").isZero();
        assertThat(orphanOutbox()).isZero();
        assertThat(count(POSTGRES.getLogs(), "deadlock detected")).isEqualTo(deadlocksBefore);

        // ---- the update's own statements, from the offset, by its backend: the lock comes before the UPDATE
        String logs = POSTGRES.getLogs();
        assertThat(logs.length()).as("HARNESS: the server log only grows").isGreaterThanOrEqualTo(logOffset);
        String tag = " [" + updatePid + "] ";
        List<String> lines = logs.substring(logOffset).lines().filter(l -> l.contains(tag)).toList();
        assertThat(lines).as("HARNESS: no log line carries the update backend's pid " + updatePid
                + " (is log_line_prefix applied?)").isNotEmpty();
        int lock = firstMatch(lines, "(?i)from edms\\.shipments.*for (no key )?update");
        int write = firstMatch(lines, "(?i)update edms\\.generated_documents");
        assertThat(lock).as("HARNESS: the update's shipment lock statement is not in the log").isGreaterThanOrEqualTo(0);
        assertThat(write).as("HARNESS: the update's UPDATE of the document is not in the log")
                .isGreaterThanOrEqualTo(0);
        assertThat(lock).as("the shipment lock statement precedes the UPDATE of the document").isLessThan(write);
        ev("D7 update(attach) backend pid=" + updatePid + ": shipment lock at log line " + lock + ", document UPDATE at "
                + write + "; document probe=" + documentProbe + ", shipment probe=" + shipmentProbe);
    }

    private static int firstMatch(List<String> lines, String regex) {
        Pattern pattern = Pattern.compile(regex);
        for (int i = 0; i < lines.size(); i++) {
            if (pattern.matcher(lines.get(i)).find()) {
                return i;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------ application calls

    /** What the executor no longer returns: the decision of a create item, as the assertions below read it. */
    private record CreateResult(com.almanara.edms.document.generated.entity.GeneratedDocument document, boolean created) {
    }

    private static CreateResult bulk(Fx fx) {
        ShipmentBulkItemExecutor executor = ctx.getBean(ShipmentBulkItemExecutor.class);
        ItemDecision decision = inItemTransaction(() -> executor.decideCreate(new CreateCommand(fx.shipment, fx.type,
                "EXCEL", false, null, "tester", Map.of(), List.of(), TABLES)));
        return switch (decision.outcome()) {
            case QUEUED -> new CreateResult(decision.document(), true);
            case IN_PROGRESS, ALREADY_EXISTS, EXISTING_FAILED -> new CreateResult(decision.document(), false);
            default -> throw new IllegalStateException("Bulk item not created: " + decision.outcome());
        };
    }

    private static RetryResult retry(Fx fx, UUID docId) {
        ShipmentBulkItemExecutor executor = ctx.getBean(ShipmentBulkItemExecutor.class);
        ItemDecision decision = inItemTransaction(() -> executor.decideRetry(
                new RetryCommand(fx.shipment, docId, "tester", false, null, TABLES)));
        RetryResult.Status status = switch (decision.outcome()) {
            case REQUEUED -> RetryResult.Status.REQUEUED;
            case IN_PROGRESS -> RetryResult.Status.IN_PROGRESS;
            case ALREADY_EXISTS -> RetryResult.Status.ALREADY_EXISTS;
            case REJECTED -> RetryResult.Status.REJECTED;
            case LOST_RACE -> RetryResult.Status.LOST_RACE;
            default -> throw new IllegalStateException("Unexpected retry outcome: " + decision.outcome());
        };
        return new RetryResult(status, decision.document(), decision.refreshed(), decision.reason());
    }

    /** The runner's REQUIRES_NEW transaction; a decision that must not commit is rolled back, a failure rethrown. */
    private static ItemDecision inItemTransaction(BulkTransactionRunner.Body<ItemDecision> body) {
        BulkTransactionRunner.RunOutcome<ItemDecision> outcome = ctx.getBean(BulkTransactionRunner.class).run(body,
                ItemDecision::mustRollBack);
        if (outcome.bodyFailure() instanceof RuntimeException e) {
            throw e;
        }
        if (outcome.bodyFailure() != null) {
            throw new IllegalStateException(outcome.bodyFailure());
        }
        assertThat(outcome.classification()).isIn(BulkTransactionRunner.Classification.COMMITTED,
                BulkTransactionRunner.Classification.CONFIRMED_ROLLBACK);
        return outcome.result();
    }

    private static Object manual(Fx fx) {
        return ctx.getBean(DocumentGenerationController.class).generateUnified(
                new UnifiedDocumentGenerationRequest(fx.type, "EXCEL", List.of(), Map.of(), false, null, fx.shipment));
    }

    private static <T> Future<T> async(Callable<T> body) {
        return pool.submit(() -> {
            SecurityContextHolder.getContext()
                    .setAuthentication(new UsernamePasswordAuthenticationToken("tester", null, List.of()));
            try {
                return body.call();
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    private record Settled(Object value, Throwable error) {
    }

    private static Settled settle(Future<?> f) throws InterruptedException {
        try {
            return new Settled(f.get(90, TimeUnit.SECONDS), null);
        } catch (ExecutionException e) {
            return new Settled(null, e.getCause());
        } catch (java.util.concurrent.TimeoutException e) {
            throw new AssertionError("HARNESS: an application call did not finish within 90 s", e);
        }
    }

    private static void assertNoDatabaseErrors(String label, Settled... results) {
        for (Settled s : results) {
            if (s.error == null) {
                continue;
            }
            String state = sqlState(s.error);
            assertThat(state).as(label + ": deadlock/serialization/lock-timeout error " + s.error).isNotIn("40P01",
                    "40001", "55P03");
        }
    }

    private static String sqlState(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause() == c ? null : c.getCause()) {
            if (c instanceof SQLException e && e.getSQLState() != null) {
                return e.getSQLState();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ fixtures and probes

    private record Fx(UUID shipment, UUID type, String code, UUID numbering) {
    }

    private static Fx seed() throws SQLException {
        UUID customer = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'E3')", customer,
                    "C" + customer.toString().substring(0, 8));
            update(c, "INSERT INTO edms.shipments (id, shipment_number, customer_id) VALUES (?, ?, ?)", shipment,
                    "S" + shipment.toString().substring(0, 8), customer);
        }
        return type(shipment);
    }

    private static Fx seedType(Fx base) throws SQLException {
        return type(base.shipment);
    }

    private static Fx type(UUID shipment) throws SQLException {
        UUID type = UUID.randomUUID();
        UUID numbering = UUID.randomUUID();
        UUID template = UUID.randomUUID();
        String code = "T" + type.toString().substring(0, 6).toUpperCase();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'E3')", type, code);
            update(c, """
                    INSERT INTO edms.numbering_configurations
                        (id, document_type_id, prefix, sequence_start, current_sequence, padding, reset_policy)
                    VALUES (?, ?, ?, 1, 0, 6, 'NEVER')""", numbering, type, code);
            update(c, "INSERT INTO edms.templates (id, document_type_id, name, format) VALUES (?, ?, 'T', 'EXCEL')",
                    template, type);
            update(c, """
                    INSERT INTO edms.template_versions (id, template_id, version_number, status, source_type)
                    VALUES (?, ?, 1, 'PUBLISHED', 'UPLOADED_EXCEL')""", UUID.randomUUID(), template);
        }
        return new Fx(shipment, type, code, numbering);
    }

    private static int docs(UUID type) throws SQLException {
        return Integer.parseInt(one("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = '" + type + "'"));
    }

    private static int distinctNumbers(UUID type) throws SQLException {
        return Integer.parseInt(
                one("SELECT count(DISTINCT document_number) FROM edms.generated_documents WHERE document_type_id = '"
                        + type + "'"));
    }

    private static long counter(Fx fx) throws SQLException {
        return Long.parseLong(one("SELECT current_sequence FROM edms.numbering_configurations WHERE id = '" + fx.numbering + "'"));
    }

    private static int outboxFor(UUID type) throws SQLException {
        return Integer.parseInt(one("""
                SELECT count(*) FROM edms.outbox_messages o JOIN edms.generated_documents d ON d.id = o.aggregate_id
                WHERE d.document_type_id = '""" + type + "'"));
    }

    private static int orphanOutbox() throws SQLException {
        return Integer.parseInt(one("""
                SELECT count(*) FROM edms.outbox_messages o WHERE o.type = 'DOCUMENT_GENERATION'
                  AND NOT EXISTS (SELECT 1 FROM edms.generated_documents d WHERE d.id = o.aggregate_id)"""));
    }

    /** SQLSTATE if the row cannot be locked right now, null if it can (autocommit: the probe releases at once). */
    private static String nowait(String table, UUID id) throws SQLException {
        try (Connection p = raw(); PreparedStatement ps = p.prepareStatement(
                "SELECT 1 FROM edms." + table + " WHERE id = ? FOR UPDATE NOWAIT")) {
            ps.setObject(1, id);
            ps.execute();
            return null;
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /**
     * Whether the row can be locked right now: {@code ACQUIRED} (released at once, autocommit), {@code NO_ROW} (no such
     * row: proves nothing about locks), or the SQLSTATE of the failure ({@code 55P03} = held by another transaction).
     */
    private static String lockProbe(String table, UUID id) throws SQLException {
        try (Connection p = raw(); PreparedStatement ps = p.prepareStatement(
                "SELECT 1 FROM edms." + table + " WHERE id = ? FOR UPDATE NOWAIT")) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? "ACQUIRED" : "NO_ROW";
            }
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    /** Waits until the backend shows a Lock wait of one of the events on a statement containing all the parts. */
    private static void awaitWaitingOn(long pid, Set<String> waitEvents, String... queryParts) throws SQLException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        String last = null;
        try (Connection p = raw(); PreparedStatement ps = p.prepareStatement(
                "SELECT wait_event_type, wait_event, query FROM pg_stat_activity WHERE pid = ?")) {
            while (System.nanoTime() < deadline) {
                ps.setLong(1, pid);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        String query = rs.getString(3) == null ? "" : rs.getString(3).toLowerCase();
                        last = rs.getString(1) + "/" + rs.getString(2) + " " + query;
                        boolean matches = "Lock".equals(rs.getString(1)) && waitEvents.contains(rs.getString(2));
                        for (String part : queryParts) {
                            matches &= query.contains(part);
                        }
                        if (matches) {
                            return;
                        }
                    }
                }
                LockSupport.parkNanos(2_000_000L);
            }
        }
        throw new AssertionError("HARNESS: backend " + pid + " is not waiting as planned (" + waitEvents + ", "
                + List.of(queryParts) + "); last seen: " + last);
    }

    private static Settled settleQuietly(Future<?> f) throws InterruptedException {
        return f == null ? null : settle(f);
    }

    /** A committed, unlinked, synced DRAFT with no runtime values: the only state in which a link may change. */
    private static UUID seedUnlinkedDraft(Fx fx) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, """
                    INSERT INTO edms.generated_documents
                        (id, document_type_id, document_number, status, file_name, storage_key)
                    VALUES (?, ?, ?, 'DRAFT', 'draft.xlsx', ?)""", id, fx.type, "D7-" + id.toString().substring(0, 8),
                    "d7/" + id);
        }
        return id;
    }

    /**
     * D7 only: {@link #awaitBlocked} for a call that may finish before it is ever seen blocked. In that case the
     * completed outcome is read (it is done, so nothing waits) and reported, with the original exception as the cause,
     * instead of the bare harness message. A call that finished normally is reported as such: it does not verify the
     * lock order.
     */
    private static Long awaitBlockedReportingOutcome(long holderPid, Future<?> f, String capturedProbes)
            throws Exception {
        try {
            return awaitBlocked(holderPid, f);
        } catch (AssertionError harness) {
            if (!f.isDone()) {
                throw harness;
            }
            try {
                Object value = f.get();
                throw new AssertionError(harness.getMessage() + "; the call COMPLETED NORMALLY with "
                        + (value == null ? "null" : value.getClass().getName())
                        + " (this does not verify the lock order); " + capturedProbes, harness);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                throw new AssertionError(harness.getMessage() + "; the call FAILED with " + cause.getClass().getName()
                        + ": " + cause.getMessage() + "; " + capturedProbes, cause);
            }
        }
    }

    private static Long awaitBlocked(long holderPid, Future<?> f) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        try (Connection p = raw(); PreparedStatement ps = p.prepareStatement(
                "SELECT pid FROM pg_stat_activity WHERE ?::int = ANY(pg_blocking_pids(pid))")) {
            while (System.nanoTime() < deadline) {
                ps.setLong(1, holderPid);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return rs.getLong(1);
                    }
                }
                if (f.isDone()) {
                    throw new AssertionError("HARNESS: the application call finished before it was seen blocked by "
                            + holderPid);
                }
                LockSupport.parkNanos(2_000_000L);
            }
        }
        throw new AssertionError("HARNESS: nothing blocked by pid " + holderPid + " within 30 s");
    }

    /** Records the lock clause Hibernate sent for the shipment lock and the numbering update, from the server log. */
    private static void sqlEvidence() {
        String logs = POSTGRES.getLogs();
        Matcher m = Pattern.compile("(?i)from edms\\.shipments[^\\n]*?(for (?:no key )?update[^\\n]{0,24})").matcher(logs);
        List<String> clauses = new ArrayList<>();
        while (m.find() && clauses.size() < 3) {
            clauses.add(m.group(1).trim());
        }
        ev("D shipment lock clause emitted by the app (findByIdForUpdate): " + clauses);
        assertThat(clauses).as("HARNESS: the shipment lock statement must appear in the server log").isNotEmpty();
        ev("D numbering statement present in log: "
                + logs.contains("UPDATE numbering_configurations") + " (single atomic UPDATE ... RETURNING)");
    }

    private static int count(String text, String needle) {
        int n = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            n++;
        }
        return n;
    }

    private static void ev(String s) {
        System.out.println("[S1-EVIDENCE] " + s);
    }

    private static Connection raw() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection tx() throws SQLException {
        Connection c = raw();
        c.setAutoCommit(false);
        OPEN.add(c);
        return c;
    }

    private static long pid(Connection c) throws SQLException {
        String v = one(c, "SELECT pg_backend_pid()");
        c.commit();
        return Long.parseLong(v);
    }

    private static String one(String sql) throws SQLException {
        try (Connection c = raw()) {
            return one(c, sql);
        }
    }

    private static String one(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static int rows(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            int n = 0;
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    n++;
                }
            }
            return n;
        }
    }

    private static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            return ps.executeUpdate();
        }
    }

    private static void bind(PreparedStatement ps, Object[] params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            ps.setObject(i + 1, params[i]);
        }
    }
}
