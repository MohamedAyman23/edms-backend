package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.aop.support.AopUtils;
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
import com.almanara.edms.common.service.SequenceNumberService;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.engine.controller.DocumentGenerationController;
import com.almanara.edms.document.engine.dto.SelectionRequest;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.dto.UnifiedDocumentGenerationRequest;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.generated.GeneratedDocumentMapperImpl;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.numbering.NumberingConfigurationMapperImpl;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationRequest;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionMapperImpl;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.selection.ShipmentGenerationAccess;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.config.GovernmentFileStorageCleanupProperties;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkItemRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;
import com.almanara.edms.shipment.dto.ShipmentRequest;
import com.almanara.edms.shipment.mapper.ContainerMapperImpl;
import com.almanara.edms.shipment.mapper.GovernmentFileMapperImpl;
import com.almanara.edms.shipment.mapper.ShipmentMapperImpl;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ContainerService;
import com.almanara.edms.shipment.service.GovernmentFileService;
import com.almanara.edms.shipment.service.GovernmentFileStorageCleanupService;
import com.almanara.edms.shipment.service.GovernmentFileStorageCleanupWorker;
import com.almanara.edms.shipment.service.ShipmentCustomValuesService;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService.Caller;
import com.almanara.edms.shipment.service.ShipmentService;
import com.almanara.edms.support.V1ChainPostgres;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 S-06: concurrency and lock order of the bulk orchestrator against a real PostgreSQL. Complements
 * {@code BulkManualLockOrderPostgresTest}, which proves the lock order of the executor bodies and of the manual path
 * (D1 and D2 are the two deterministic lock-order probes; D3 to D6 bounded races); this class drives the real
 * {@link ShipmentBulkGenerationService} so that the cheap read, the per-item transaction and the classification are
 * part of what is raced.
 *
 * <p>
 * Coverage against the S-06 acceptance text:
 * <ul>
 * <li>identical concurrent bulk requests create at most one document per type: {@code identicalBulkRequests...}</li>
 * <li>two bulk requests with different type orders: {@code bulkRequestsWithOppositeTypeOrders...}</li>
 * <li>manual and bulk create of one type: {@code bulkRacingManualCreate...} (the two lock-order directions are the
 * deterministic D1 and D2 probes of the evidence class)</li>
 * <li>deterministic manual-then-bulk and bulk-then-manual (spec DUP): {@code aBulkRequestAfterACommittedManualCreate...}
 * and {@code aManualCreateAfterACommittedBulkCreate...}</li>
 * <li>bulk retry and the manual {@code /requeue}:{@code bulkRetryRacingManualRequeue...}</li>
 * <li>bulk retry and each shipment writer through its real service: custom-values PUT
 * ({@code ShipmentCustomValuesService.replace}), shipment update with replace-all document links
 * ({@code ShipmentService.update}), link ({@code addDocument}), unlink ({@code removeDocument}) and the saved selection
 * PUT ({@code ShipmentDocumentSelectionService.replace}); method security and controllers are not involved</li>
 * <li>RA-03, retry-all ({@code retryFailed}) against unlink of the retried document, unlink of another document, the
 * custom-values PUT, the shipment update PUT and the saved selection PUT, each in both lock orders: the order is
 * forced by queueing the two calls on a held shipment row (not a free race) and checked by a witness (the unlink's
 * 409 message, or which write's {@code updated_at} is earlier); the {@code retryAll...InBothLockOrders} tests</li>
 * <li>numbering configuration update against a bulk create ({@code NumberingService.updateConfiguration}, scheme
 * unchanged)</li>
 * <li>lock failure gives {@code FAILED_TO_QUEUE}, retryable, and no residue: the two {@code lockFailure...} tests,
 * using a raw transaction that holds the shipment row, and the connection {@code lock_timeout} below</li>
 * </ul>
 *
 * <p>
 * Boundaries: V1 to V32 in a loopback-bound disposable container ({@link V1ChainPostgres}); races are finite runs and
 * show the absence of deadlock, 55P03 and 500s in those runs, never freedom from them; the schedule of the two
 * threads is not controlled, so which side wins differs per run and the assertions hold for either. Every application
 * connection sets {@code lock_timeout} (below), so a wait that would be unbounded elsewhere ends in SQLSTATE 55P03.
 * Mocked: file storage, the data fetcher, the data-access guard, signatures, the engine, RabbitMQ, the saved-selection
 * service and {@code resolveShipmentTables}.
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentBulkConcurrencyPostgresTest {

    private static final String USER = "tester";
    private static final String LOCK_TIMEOUT = "5s";
    private static final String SELECTED_TABLE = "customers";
    private static final int RACE_ITERATIONS = 5;
    private static final List<TableData> TABLES = List.of(new TableData("shipments", List.of(Map.of("id", "s"))));

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    private static AnnotationConfigApplicationContext ctx;
    private static ExecutorService pool;

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, GeneratedDocumentService.class,
            GeneratedDocumentMapperImpl.class, NumberingService.class, NumberingConfigurationMapperImpl.class,
            DocumentSelectionService.class, DocumentSelectionMapperImpl.class, DocumentTypeReadiness.class,
            ShipmentBulkItemExecutor.class, BulkTransactionRunner.class, OutboxMessagePublisher.class,
            AuditLogService.class, ShipmentCustomValuesService.class, ShipmentBulkGenerationService.class,
            DocumentGenerationController.class, ShipmentDocumentSelectionService.class, ShipmentService.class,
            ShipmentMapperImpl.class, ContainerMapperImpl.class, GovernmentFileMapperImpl.class,
            ContainerService.class, SequenceNumberService.class, GovernmentFileService.class,
            GovernmentFileStorageCleanupService.class, GovernmentFileStorageCleanupWorker.class,
            GovernmentFileStorageCleanupProperties.class })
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
            when(fetcher.isTableRegistered("shipments")).thenReturn(true);
            when(fetcher.isTableRegistered(SELECTED_TABLE)).thenReturn(true);
            doReturn((Class) Object.class).when(fetcher).resolveEntityClass(SELECTED_TABLE);
            return fetcher;
        }

        /** The real resolver, except that the shipment tables of a batch are fixed. */
        @Bean
        DocumentDataResolver documentDataResolver(DocumentSelectionRepository selectionRepository,
                ShipmentRepository shipmentRepository, DataFetcherService dataFetcherService,
                com.almanara.edms.company.CompanyRepository companyRepository) {
            DocumentDataResolver resolver = spy(
                    new DocumentDataResolver(selectionRepository, shipmentRepository, dataFetcherService, companyRepository));
            doReturn(TABLES).when(resolver).resolveShipmentTables(any());
            return resolver;
        }

        @Bean
        ShipmentGenerationAccess shipmentGenerationAccess() {
            return mock(ShipmentGenerationAccess.class);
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
        ctx = new AnnotationConfigApplicationContext();
        // V1-V32 on a loopback-bound disposable container (decisions 18, R9-Q2/R9-Q3 option c)
        List<String> properties = new ArrayList<>(V1ChainPostgres.properties(POSTGRES));
        properties.addAll(List.of(
                "spring.datasource.hikari.connection-init-sql=SET lock_timeout = '" + LOCK_TIMEOUT + "'",
                "spring.datasource.hikari.maximum-pool-size=10",
                "app.outbox.confirm-timeout-ms=50"));
        TestPropertyValues.of(properties.toArray(String[]::new)).applyTo(ctx);
        ctx.register(TestConfig.class);
        ctx.register(Configurations.getClasses(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class)));
        ctx.refresh();
        V1ChainPostgres.assertAtTarget(ctx.getBean(DataSource.class));
    }

    @AfterAll
    static void stop() {
        pool.shutdownNow();
        ctx.close();
    }

    @BeforeEach
    void authenticate() {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(USER, null, List.of()));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ concurrent bulk requests

    @Test
    void identicalBulkRequestsCreateAtMostOneDocumentPerType() throws Exception {
        long deadlocksBefore = deadlocks();
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            UUID shipment = seedShipment();
            List<Fx> fixtures = List.of(seedType(), seedType(), seedType());
            UUID[] order = types(fixtures, false);

            List<ShipmentBulkGenerationResponse> responses = twoBulkRequests(shipment, order, order);

            assertOneDocumentPerType("identical#" + i, fixtures, responses);
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
        assertThat(orphanOutbox()).isZero();
    }

    @Test
    void bulkRequestsWithOppositeTypeOrdersCreateOneDocumentPerTypeWithoutDeadlock() throws Exception {
        long deadlocksBefore = deadlocks();
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            UUID shipment = seedShipment();
            List<Fx> fixtures = List.of(seedType(), seedType(), seedType());

            List<ShipmentBulkGenerationResponse> responses = twoBulkRequests(shipment, types(fixtures, false),
                    types(fixtures, true));

            assertOneDocumentPerType("opposite#" + i, fixtures, responses);
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
        assertThat(orphanOutbox()).isZero();
    }

    @Test
    void bulkRacingManualCreateOfTheSameTypeLeavesConsistentDocumentsNumbersAndOutboxRows() throws Exception {
        long deadlocksBefore = deadlocks();
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            UUID shipment = seedShipment();
            Fx fx = seedType();
            CountDownLatch go = new CountDownLatch(1);
            Future<ShipmentBulkGenerationResponse> bulk = async(() -> {
                go.await();
                return generate(shipment, fx.type);
            });
            Future<Object> manual = async(() -> {
                go.await();
                return ctx.getBean(DocumentGenerationController.class).generateUnified(
                        new UnifiedDocumentGenerationRequest(fx.type, "EXCEL", List.of(), Map.of(), false, null,
                                shipment));
            });
            go.countDown();
            Settled b = settle(bulk);
            Settled m = settle(manual);

            assertThat(b.error).as("bulk never throws").isNull();
            assertThat(m.error).as("manual create always succeeds").isNull();
            ShipmentBulkItemResult item = ((ShipmentBulkGenerationResponse) b.value).items().get(0);
            assertThat(item.outcome()).isIn(BulkItemOutcome.QUEUED, BulkItemOutcome.IN_PROGRESS,
                    BulkItemOutcome.ALREADY_EXISTS);
            int docs = docs(fx.type);
            assertThat(docs).as("manual document, plus the bulk one when it won the duplicate check")
                    .isEqualTo(item.outcome() == BulkItemOutcome.QUEUED ? 2 : 1);
            assertThat(counter(fx)).as("counter equals committed documents").isEqualTo(docs);
            assertThat(outboxFor(fx.type)).as("one outbox row per committed document").isEqualTo(docs);
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
        assertThat(orphanOutbox()).isZero();
    }

    // ------------------------------------------------------------------ bulk retry against other writers

    @Test
    void bulkRetryRacingManualRequeueRequeuesTheDocumentExactlyOnce() throws Exception {
        long deadlocksBefore = deadlocks();
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            UUID shipment = seedShipment();
            Fx fx = seedType();
            UUID document = failedDocument(shipment, fx);
            CountDownLatch go = new CountDownLatch(1);
            Future<ShipmentBulkGenerationResponse> bulk = async(() -> {
                go.await();
                return generate(shipment, fx.type);
            });
            Future<Object> manual = async(() -> {
                go.await();
                return ctx.getBean(DocumentGenerationController.class).requeue(document, null);
            });
            go.countDown();
            Settled b = settle(bulk);
            Settled m = settle(manual);

            assertThat(b.error).as("bulk never throws").isNull();
            if (m.error != null) {
                assertThat(m.error).as("only the documented conflict types are acceptable")
                        .isInstanceOfAny(ConflictException.class, OptimisticLockingFailureException.class);
            }
            ShipmentBulkItemResult item = ((ShipmentBulkGenerationResponse) b.value).items().get(0);
            assertThat(item.outcome()).isIn(BulkItemOutcome.REQUEUED, BulkItemOutcome.IN_PROGRESS);
            int effects = (item.outcome() == BulkItemOutcome.REQUEUED ? 1 : 0) + (m.error == null ? 1 : 0);
            assertThat(effects).as("exactly one requeue effect").isEqualTo(1);
            assertThat(attempts(document)).isEqualTo(2);
            assertThat(status(document)).isEqualTo("PROCESSING");
            assertThat(outboxForDocument(document)).as("the create row and one requeue row").isEqualTo(2);
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
    }

    @Test
    void bulkRetryRacingACustomValuesPutBothCompleteWithoutDeadlock() throws Exception {
        long deadlocksBefore = deadlocks();
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            UUID shipment = seedShipment();
            Fx fx = seedType();
            UUID document = failedDocument(shipment, fx);
            CountDownLatch go = new CountDownLatch(1);
            Future<ShipmentBulkGenerationResponse> bulk = async(() -> {
                go.await();
                return generate(shipment, fx.type);
            });
            Future<Object> put = async(() -> {
                go.await();
                return ctx.getBean(ShipmentCustomValuesService.class).replace(shipment, Map.of("k", "v"));
            });
            go.countDown();
            Settled b = settle(bulk);
            Settled p = settle(put);

            assertThat(b.error).isNull();
            assertThat(p.error).isNull();
            assertThat(((ShipmentBulkGenerationResponse) b.value).items().get(0).outcome())
                    .isEqualTo(BulkItemOutcome.REQUEUED);
            assertThat(attempts(document)).isEqualTo(2);
            assertThat(status(document)).isEqualTo("PROCESSING");
            assertThat(one("SELECT custom_values FROM edms.shipments WHERE id = '" + shipment + "'")).contains("\"k\"");
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
    }

    @Test
    void bulkRetryRacingAShipmentUpdateThatReplacesTheDocumentLinksBothComplete() throws Exception {
        long deadlocksBefore = deadlocks();
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            UUID shipment = seedShipment();
            Fx fx = seedType();
            UUID document = failedDocument(shipment, fx);
            ShipmentRequest request = updateRequest(customerOf(shipment), List.of(document));

            Settled[] settled = raceBulkRetryAgainst(shipment, fx,
                    () -> ctx.getBean(ShipmentService.class).update(shipment, request));

            assertThat(settled[1].error).as("shipment update").isNull();
            assertRetryRequeued(settled[0], document);
            assertThat(linkedShipment(document)).isEqualTo(shipment.toString());
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
    }

    @Test
    void bulkRetryRacingALinkOfAnotherDocumentBothComplete() throws Exception {
        long deadlocksBefore = deadlocks();
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            UUID shipment = seedShipment();
            Fx fx = seedType();
            UUID document = failedDocument(shipment, fx);
            UUID unlinked = seedUnlinkedDraft(seedType());

            Settled[] settled = raceBulkRetryAgainst(shipment, fx, () -> {
                ctx.getBean(ShipmentService.class).addDocument(shipment, unlinked);
                return null;
            });

            assertThat(settled[1].error).as("link").isNull();
            assertRetryRequeued(settled[0], document);
            assertThat(linkedShipment(unlinked)).isEqualTo(shipment.toString());
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
    }

    @Test
    void bulkRetryRacingAnUnlinkOfTheRetriedDocumentLeavesItLinkedAndRequeuedOrConflicts() throws Exception {
        long deadlocksBefore = deadlocks();
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            UUID shipment = seedShipment();
            Fx fx = seedType();
            UUID document = failedDocument(shipment, fx);

            Settled[] settled = raceBulkRetryAgainst(shipment, fx, () -> {
                ctx.getBean(ShipmentService.class).removeDocument(shipment, document);
                return null;
            });

            // a FAILED (or, once requeued, PROCESSING) document cannot change its link: the unlink loses with a 409
            assertThat(settled[1].error).as("unlink of a document that is not a synced DRAFT")
                    .isInstanceOf(ConflictException.class);
            assertRetryRequeued(settled[0], document);
            assertThat(linkedShipment(document)).isEqualTo(shipment.toString());
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
    }

    @Test
    void bulkRetryRacingASavedSelectionPutBothComplete() throws Exception {
        long deadlocksBefore = deadlocks();
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            UUID shipment = seedShipment();
            Fx fx = seedType();
            Fx other = seedType();
            UUID document = failedDocument(shipment, fx);

            Settled[] settled = raceBulkRetryAgainst(shipment, fx, () -> ctx.getBean(ShipmentDocumentSelectionService.class)
                    .replace(shipment, List.of(fx.type, other.type), new Caller(true, true)));

            assertThat(settled[1].error).as("saved selection PUT").isNull();
            assertRetryRequeued(settled[0], document);
            assertThat(one("SELECT count(*) FROM edms.shipment_document_selections WHERE shipment_id = '" + shipment
                    + "'")).isEqualTo("2");
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
    }

    // ------------------------------------------------------------------ retry-all against unlink and PUTs (RA-03)

    @Test
    void retryAllAndAnUnlinkOfTheRetriedDocumentInBothLockOrders() throws Exception {
        long deadlocksBefore = deadlocks();
        for (boolean writerFirst : new boolean[] { true, false }) {
            String label = order(writerFirst);
            UUID shipment = seedShipment();
            Fx fx = seedType();
            UUID document = failedDocument(shipment, fx);

            Settled[] settled = retryAllQueuedWith(shipment, writerFirst, () -> {
                ctx.getBean(ShipmentService.class).removeDocument(shipment, document);
                return null;
            });

            // the link of a FAILED or PROCESSING document cannot change: 409 in both orders, and the message shows
            // which state the unlink saw under the lock, so it is also the order witness
            assertThat(settled[1].error).as(label + ": unlink").isInstanceOf(ConflictException.class)
                    .hasMessageContaining(writerFirst ? "has failed" : "status: PROCESSING");
            assertRetryAllRequeued(label, settled[0], shipment, fx, document);
            assertThat(linkedShipment(document)).as(label).isEqualTo(shipment.toString());
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
    }

    @Test
    void retryAllAndAnUnlinkOfAnotherDocumentInBothLockOrders() throws Exception {
        long deadlocksBefore = deadlocks();
        for (boolean writerFirst : new boolean[] { true, false }) {
            String label = order(writerFirst);
            UUID shipment = seedShipment();
            Fx fx = seedType();
            UUID document = failedDocument(shipment, fx);
            UUID draft = seedLinkedDraft(shipment, seedType());

            Settled[] settled = retryAllQueuedWith(shipment, writerFirst, () -> {
                ctx.getBean(ShipmentService.class).removeDocument(shipment, draft);
                return null;
            });

            assertThat(settled[1].error).as(label + ": unlink of a synced DRAFT").isNull();
            assertThat(linkedShipment(draft)).as(label + ": the draft is unlinked").isNull();
            assertRetryAllRequeued(label, settled[0], shipment, fx, document);
            assertWriteOrder(label, writerFirst, "SELECT updated_at FROM edms.generated_documents WHERE id = '" + draft
                    + "'", document);
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
    }

    @Test
    void retryAllAndACustomValuesPutInBothLockOrders() throws Exception {
        long deadlocksBefore = deadlocks();
        for (boolean writerFirst : new boolean[] { true, false }) {
            String label = order(writerFirst);
            UUID shipment = seedShipment();
            Fx fx = seedType();
            UUID document = failedDocument(shipment, fx);
            String runtimeValuesBefore = runtimeValuesOf(document);

            Settled[] settled = retryAllQueuedWith(shipment, writerFirst,
                    () -> ctx.getBean(ShipmentCustomValuesService.class).replace(shipment, Map.of("k", "v")));

            assertThat(settled[1].error).as(label + ": custom-values PUT").isNull();
            assertThat(one("SELECT custom_values FROM edms.shipments WHERE id = '" + shipment + "'")).as(label)
                    .contains("\"k\"");
            assertRetryAllRequeued(label, settled[0], shipment, fx, document);
            // a retry keeps the document's runtime values (spec RETRY, AC8), whichever side committed first
            assertThat(runtimeValuesOf(document)).as(label + ": runtime values kept").isEqualTo(runtimeValuesBefore);
            assertThat(auditRows(shipment, "CUSTOM_VALUES_UPDATE")).as(label + ": PUT audit rows").isEqualTo(1);
            assertWriteOrder(label, writerFirst, "SELECT updated_at FROM edms.shipments WHERE id = '" + shipment + "'",
                    document);
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
    }

    @Test
    void retryAllAndAShipmentUpdateThatReplacesTheDocumentLinksInBothLockOrders() throws Exception {
        long deadlocksBefore = deadlocks();
        for (boolean writerFirst : new boolean[] { true, false }) {
            String label = order(writerFirst);
            UUID shipment = seedShipment();
            Fx fx = seedType();
            UUID document = failedDocument(shipment, fx);
            UUID draft = seedUnlinkedDraft(seedType());
            // replace-all: keeps the retried document and attaches the draft
            ShipmentRequest request = updateRequest(customerOf(shipment), List.of(document, draft));

            Settled[] settled = retryAllQueuedWith(shipment, writerFirst,
                    () -> ctx.getBean(ShipmentService.class).update(shipment, request));

            assertThat(settled[1].error).as(label + ": shipment update").isNull();
            assertThat(linkedShipment(document)).as(label).isEqualTo(shipment.toString());
            assertThat(linkedShipment(draft)).as(label + ": the draft is attached").isEqualTo(shipment.toString());
            assertRetryAllRequeued(label, settled[0], shipment, fx, document);
            assertWriteOrder(label, writerFirst, "SELECT updated_at FROM edms.generated_documents WHERE id = '" + draft
                    + "'", document);
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
    }

    @Test
    void retryAllAndASavedSelectionPutInBothLockOrders() throws Exception {
        long deadlocksBefore = deadlocks();
        for (boolean writerFirst : new boolean[] { true, false }) {
            String label = order(writerFirst);
            UUID shipment = seedShipment();
            Fx fx = seedType();
            Fx other = seedType();
            UUID document = failedDocument(shipment, fx);

            Settled[] settled = retryAllQueuedWith(shipment, writerFirst, () -> ctx.getBean(
                    ShipmentDocumentSelectionService.class).replace(shipment, List.of(fx.type, other.type),
                            new Caller(true, true)));

            assertThat(settled[1].error).as(label + ": saved selection PUT").isNull();
            assertThat(one("SELECT count(*) FROM edms.shipment_document_selections WHERE shipment_id = '" + shipment
                    + "'")).as(label).isEqualTo("2");
            assertRetryAllRequeued(label, settled[0], shipment, fx, document);
            assertThat(one("SELECT count(*) FROM edms.audit_logs WHERE entity_type = 'ShipmentDocumentSelection'"
                    + " AND entity_id = '" + shipment + "' AND action = 'SELECTION_UPDATE'")).as(label + ": PUT audit")
                    .isEqualTo("1");
            assertWriteOrder(label, writerFirst, "SELECT max(created_at) FROM edms.shipment_document_selections"
                    + " WHERE shipment_id = '" + shipment + "'", document);
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
    }

    @Test
    void numberingConfigurationUpdateRacingBulkCreateKeepsTheCounterAndTheDocumentConsistent() throws Exception {
        long deadlocksBefore = deadlocks();
        for (int i = 0; i < RACE_ITERATIONS; i++) {
            UUID shipment = seedShipment();
            Fx fx = seedType();
            // the scheme is unchanged, so the update is valid before and after the first number is issued
            NumberingConfigurationRequest request = new NumberingConfigurationRequest(fx.type, fx.code.substring(0, 10),
                    null, 1L, 6, "NEVER", null);
            CountDownLatch go = new CountDownLatch(1);
            Future<ShipmentBulkGenerationResponse> bulk = async(() -> {
                go.await();
                return generate(shipment, fx.type);
            });
            Future<Object> update = async(() -> {
                go.await();
                return ctx.getBean(NumberingService.class).updateConfiguration(fx.numbering, request);
            });
            go.countDown();
            Settled b = settle(bulk);
            Settled u = settle(update);

            assertThat(b.error).as("bulk never throws").isNull();
            assertThat(u.error).as("numbering update").isNull();
            assertThat(((ShipmentBulkGenerationResponse) b.value).items().get(0).outcome())
                    .isEqualTo(BulkItemOutcome.QUEUED);
            assertThat(docs(fx.type)).isEqualTo(1);
            assertThat(counter(fx)).as("the update did not disturb the issued number").isEqualTo(1);
            assertThat(outboxFor(fx.type)).isEqualTo(1);
        }
        assertThat(deadlocks()).as("deadlocks in the server log").isEqualTo(deadlocksBefore);
    }

    // ------------------------------------------------------------------ sequenced manual and bulk (spec DUP)

    /** Manual committed first, then bulk (spec 011 DUP): bulk reports the manual document and writes nothing. */
    @Test
    void aBulkRequestAfterACommittedManualCreateReportsTheManualDocumentAndWritesNothing() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType();

        UUID manual = manualCreate(shipment, fx.type);
        assertThat(docs(fx.type)).isEqualTo(1);
        assertThat(counter(fx)).as("the manual number").isEqualTo(1);
        assertThat(outboxFor(fx.type)).isEqualTo(1);
        // the consumer is not running, so the manual document stays in flight: DUP precedence gives IN_PROGRESS
        assertThat(status(manual)).isEqualTo("PROCESSING");
        assertThat(liveDocs(shipment, fx.type)).as("one live document").isEqualTo(1);
        assertThat(numberOf(manual)).as("the first number of the scheme").isEqualTo(fx.code + "000001");

        ShipmentBulkItemResult item = generate(shipment, fx.type).items().get(0);

        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(item.documentId()).as("reports the manual document").isEqualTo(manual);
        assertThat(docs(fx.type)).as("no duplicate document").isEqualTo(1);
        assertThat(counter(fx)).as("bulk consumed no number").isEqualTo(1);
        assertThat(outboxFor(fx.type)).as("no outbox row from bulk").isEqualTo(1);
        assertThat(attempts(manual)).as("the manual document was not queued again").isEqualTo(1);
        assertThat(selectionsFor(fx.type)).isZero();
        assertThat(liveDocs(shipment, fx.type)).as("still one live document").isEqualTo(1);
        assertThat(numberOf(manual)).as("the number is unchanged").isEqualTo(fx.code + "000001");
        assertThat(orphanOutbox()).isZero();

        // once the manual document has finished (fixture: the consumer's result set directly), the report changes
        update("UPDATE edms.generated_documents SET status = 'COMPLETED' WHERE id = ?", manual);
        ShipmentBulkItemResult later = generate(shipment, fx.type).items().get(0);
        assertThat(later.outcome()).isEqualTo(BulkItemOutcome.ALREADY_EXISTS);
        assertThat(later.documentId()).isEqualTo(manual);
        assertThat(docs(fx.type)).isEqualTo(1);
        assertThat(liveDocs(shipment, fx.type)).isEqualTo(1);
        assertThat(counter(fx)).isEqualTo(1);
        assertThat(outboxFor(fx.type)).isEqualTo(1);
        assertThat(orphanOutbox()).isZero();
    }

    /** Bulk committed first, then manual (spec 011 DUP): manual succeeds and adds a second document, no error. */
    @Test
    void aManualCreateAfterACommittedBulkCreateAddsASecondDocumentWithItsOwnNumber() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType();

        ShipmentBulkItemResult first = generate(shipment, fx.type).items().get(0);
        assertThat(first.outcome()).isEqualTo(BulkItemOutcome.QUEUED);
        UUID bulk = first.documentId();
        assertThat(counter(fx)).isEqualTo(1);
        assertThat(numberOf(bulk)).as("the first number of the scheme").isEqualTo(fx.code + "000001");

        UUID manual = manualCreate(shipment, fx.type);

        assertThat(manual).isNotEqualTo(bulk);
        assertThat(docs(fx.type)).as("both documents exist").isEqualTo(2);
        assertThat(distinctNumbers(fx.type)).as("distinct numbers").isEqualTo(2);
        assertThat(numberOf(bulk)).as("the bulk number is unchanged").isEqualTo(fx.code + "000001");
        assertThat(numberOf(manual)).as("the next number of the scheme").isEqualTo(fx.code + "000002");
        assertThat(liveDocs(shipment, fx.type)).as("two live documents").isEqualTo(2);
        assertThat(counter(fx)).as("one number per document").isEqualTo(2);
        assertThat(outboxFor(fx.type)).as("one outbox row per document").isEqualTo(2);
        assertThat(outboxForDocument(bulk)).isEqualTo(1);
        assertThat(outboxForDocument(manual)).isEqualTo(1);
        assertThat(status(bulk)).isEqualTo("PROCESSING");
        assertThat(status(manual)).isEqualTo("PROCESSING");
        assertThat(linkedShipment(bulk)).isEqualTo(shipment.toString());
        assertThat(linkedShipment(manual)).isEqualTo(shipment.toString());
        assertThat(orphanOutbox()).isZero();

        // a later bulk request does not create a third document: both are in flight (PROCESSING wins in DUP) ...
        ShipmentBulkItemResult later = generate(shipment, fx.type).items().get(0);
        assertThat(later.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(docs(fx.type)).isEqualTo(2);
        assertThat(liveDocs(shipment, fx.type)).isEqualTo(2);
        assertThat(counter(fx)).isEqualTo(2);
        assertThat(orphanOutbox()).isZero();

        // ... and ALREADY_EXISTS once neither is in flight (fixture: the consumer's result set directly)
        update("UPDATE edms.generated_documents SET status = 'COMPLETED' WHERE document_type_id = ?", fx.type);
        ShipmentBulkItemResult done = generate(shipment, fx.type).items().get(0);
        assertThat(done.outcome()).isEqualTo(BulkItemOutcome.ALREADY_EXISTS);
        assertThat(docs(fx.type)).isEqualTo(2);
        assertThat(liveDocs(shipment, fx.type)).isEqualTo(2);
        assertThat(counter(fx)).isEqualTo(2);
        assertThat(outboxFor(fx.type)).isEqualTo(2);
        assertThat(orphanOutbox()).isZero();
    }

    // ------------------------------------------------------------------ runtime values on update (regression)

    /**
     * Regression for the generic document PUT: a stored NULL {@code runtime_values} loads as the converter's immutable
     * {@code Map.of()}, and the mapper used to {@code clear()} it. The values are read back from the database, not from
     * the entity; the version is only required to move (its exact step is not assumed).
     */
    @Test
    void updatingADocumentWhoseStoredRuntimeValuesAreNullPersistsTheNewValues() throws Exception {
        Fx fx = seedType();
        UUID document = seedUnlinkedDraft(fx);
        long versionBefore = versionOf(document);
        assertThat(runtimeValuesOf(document)).as("seeded NULL").isNull();

        ctx.getBean(GeneratedDocumentService.class).update(document, runtimeValuesRequest(fx.type, Map.of("k", "v")));

        assertThat(runtimeValuesOf(document)).isEqualTo("{\"k\":\"v\"}");
        assertThat(versionOf(document)).as("the document row was updated").isGreaterThan(versionBefore);
    }

    @Test
    void updatingADocumentWithStoredRuntimeValuesReplacesThemInTheDatabase() throws Exception {
        Fx fx = seedType();
        UUID document = seedUnlinkedDraft(fx);
        update("UPDATE edms.generated_documents SET runtime_values = '{\"a\":\"1\"}' WHERE id = ?", document);
        long versionBefore = versionOf(document);

        ctx.getBean(GeneratedDocumentService.class).update(document, runtimeValuesRequest(fx.type, Map.of("k", "v")));

        assertThat(runtimeValuesOf(document)).as("replaced, not merged").isEqualTo("{\"k\":\"v\"}");
        assertThat(versionOf(document)).as("the change was detected and written").isGreaterThan(versionBefore);
    }

    // ------------------------------------------------------------------ lock failure

    @Test
    void lockFailureOnCreateIsRetryableAndLeavesNoDocumentNumberSelectionOrOutboxRow() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType();
        ShipmentBulkGenerationResponse failed;
        try (Connection holder = holdShipment(shipment)) {
            failed = generateWithSelection(shipment, fx.type);
            holder.rollback();
        }

        ShipmentBulkItemResult item = failed.items().get(0);
        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(item.retryable()).isTrue();
        assertThat(item.reason()).isEqualTo("TRANSIENT_DATABASE_CONFLICT");
        assertThat(item.documentId()).isNull();
        assertThat(docs(fx.type)).isZero();
        assertThat(counter(fx)).as("the number taken before the shipment lock was rolled back").isZero();
        assertThat(selectionsFor(fx.type)).isZero();
        assertThat(outboxFor(fx.type)).isZero();

        ShipmentBulkItemResult again = generate(shipment, fx.type).items().get(0);
        assertThat(again.outcome()).as("a resubmission after the holder left").isEqualTo(BulkItemOutcome.QUEUED);
        assertThat(counter(fx)).isEqualTo(1);
        assertThat(outboxFor(fx.type)).isEqualTo(1);
    }

    @Test
    void lockFailureOnRetryIsRetryableAndLeavesTheFailedDocumentUntouched() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType();
        UUID document = failedDocument(shipment, fx);
        String snapshotBefore = one("SELECT coalesce(data_snapshot::text, '') FROM edms.generated_documents WHERE id = '"
                + document + "'");
        ShipmentBulkGenerationResponse failed;
        try (Connection holder = holdShipment(shipment)) {
            failed = generate(shipment, fx.type);
            holder.rollback();
        }

        ShipmentBulkItemResult item = failed.items().get(0);
        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(item.retryable()).isTrue();
        assertThat(item.reason()).isEqualTo("TRANSIENT_DATABASE_CONFLICT");
        assertThat(status(document)).isEqualTo("FAILED");
        assertThat(attempts(document)).isEqualTo(1);
        assertThat(outboxForDocument(document)).as("only the create row").isEqualTo(1);
        assertThat(one("SELECT coalesce(data_snapshot::text, '') FROM edms.generated_documents WHERE id = '" + document
                + "'")).as("snapshot unchanged").isEqualTo(snapshotBefore);

        ShipmentBulkItemResult again = generate(shipment, fx.type).items().get(0);
        assertThat(again.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(attempts(document)).isEqualTo(2);
    }

    // ------------------------------------------------------------------ assertions and calls

    private static void assertOneDocumentPerType(String label, List<Fx> fixtures,
            List<ShipmentBulkGenerationResponse> responses) throws SQLException {
        for (ShipmentBulkGenerationResponse response : responses) {
            assertThat(response.items()).as(label).hasSize(fixtures.size());
            assertThat(response.items()).as(label + ": no item failed to queue")
                    .extracting(ShipmentBulkItemResult::outcome)
                    .isSubsetOf(BulkItemOutcome.QUEUED, BulkItemOutcome.IN_PROGRESS, BulkItemOutcome.ALREADY_EXISTS);
        }
        for (Fx fx : fixtures) {
            long queued = responses.stream().flatMap(r -> r.items().stream())
                    .filter(item -> fx.type.equals(item.documentTypeId()))
                    .filter(item -> item.outcome() == BulkItemOutcome.QUEUED).count();
            assertThat(queued).as(label + ": exactly one request queued the type").isEqualTo(1);
            assertThat(docs(fx.type)).as(label + ": documents of the type").isEqualTo(1);
            assertThat(counter(fx)).as(label + ": the loser's number was rolled back").isEqualTo(1);
            assertThat(outboxFor(fx.type)).as(label + ": one outbox row").isEqualTo(1);
        }
    }

    private static List<ShipmentBulkGenerationResponse> twoBulkRequests(UUID shipment, UUID[] first, UUID[] second)
            throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        Future<ShipmentBulkGenerationResponse> a = async(() -> {
            go.await();
            return generate(shipment, first);
        });
        Future<ShipmentBulkGenerationResponse> b = async(() -> {
            go.await();
            return generate(shipment, second);
        });
        go.countDown();
        Settled sa = settle(a);
        Settled sb = settle(b);
        assertThat(sa.error).as("a bulk request never throws").isNull();
        assertThat(sb.error).as("a bulk request never throws").isNull();
        return List.of((ShipmentBulkGenerationResponse) sa.value, (ShipmentBulkGenerationResponse) sb.value);
    }

    private static UUID[] types(List<Fx> fixtures, boolean reversed) {
        List<UUID> ids = new ArrayList<>(fixtures.stream().map(f -> f.type).toList());
        if (reversed) {
            java.util.Collections.reverse(ids);
        }
        return ids.toArray(UUID[]::new);
    }

    private static ShipmentBulkGenerationResponse generate(UUID shipment, UUID... types) {
        List<ShipmentBulkItemRequest> items = new ArrayList<>();
        for (UUID type : types) {
            items.add(new ShipmentBulkItemRequest(type, null, null, null, null, null));
        }
        return ctx.getBean(ShipmentBulkGenerationService.class).generate(shipment,
                new ShipmentBulkGenerationRequest(items));
    }

    private static ShipmentBulkGenerationResponse generateWithSelection(UUID shipment, UUID... types) {
        List<ShipmentBulkItemRequest> items = new ArrayList<>();
        for (UUID type : types) {
            items.add(new ShipmentBulkItemRequest(type, null, null, null, null,
                    List.of(new SelectionRequest(SELECTED_TABLE, List.of(UUID.randomUUID()), List.of("company_name")))));
        }
        return ctx.getBean(ShipmentBulkGenerationService.class).generate(shipment,
                new ShipmentBulkGenerationRequest(items));
    }

    /** The bulk retry of the failed document raced against one other writer; [0] is the bulk, [1] the writer. */
    private static Settled[] raceBulkRetryAgainst(UUID shipment, Fx fx, Callable<Object> writer) throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        Future<ShipmentBulkGenerationResponse> bulk = async(() -> {
            go.await();
            return generate(shipment, fx.type);
        });
        Future<Object> other = async(() -> {
            go.await();
            return writer.call();
        });
        go.countDown();
        return new Settled[] { settle(bulk), settle(other) };
    }

    private static void assertRetryRequeued(Settled bulk, UUID document) throws SQLException {
        assertThat(bulk.error).as("bulk never throws").isNull();
        assertThat(((ShipmentBulkGenerationResponse) bulk.value).items().get(0).outcome())
                .isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(attempts(document)).isEqualTo(2);
        assertThat(status(document)).isEqualTo("PROCESSING");
    }

    private static ShipmentRequest updateRequest(UUID customer, List<UUID> documentIds) {
        return new ShipmentRequest(null, customer, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, documentIds);
    }

    private static UUID customerOf(UUID shipment) throws SQLException {
        return UUID.fromString(one("SELECT customer_id FROM edms.shipments WHERE id = '" + shipment + "'"));
    }

    private static String linkedShipment(UUID document) throws SQLException {
        return one("SELECT shipment_id FROM edms.generated_documents WHERE id = '" + document + "'");
    }

    /** A synced DRAFT with no shipment: the only state in which a link may change. */
    private static UUID seedUnlinkedDraft(Fx fx) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, """
                    INSERT INTO edms.generated_documents
                        (id, document_type_id, document_number, status, file_name, storage_key)
                    VALUES (?, ?, ?, 'DRAFT', 'draft.xlsx', ?)""", id, fx.type, "DR-" + id.toString().substring(0, 8),
                    "s06/" + id);
        }
        return id;
    }

    /** A synced DRAFT linked to the shipment: one whose link may change. */
    private static UUID seedLinkedDraft(UUID shipment, Fx fx) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, """
                    INSERT INTO edms.generated_documents
                        (id, document_type_id, document_number, status, file_name, storage_key, shipment_id)
                    VALUES (?, ?, ?, 'DRAFT', 'draft.xlsx', ?, ?)""", id, fx.type, "DL-" + id.toString().substring(0, 8),
                    "s06/" + id, shipment);
        }
        return id;
    }

    /** A document created by a bulk request and then failed by the consumer's own transition (attempt 1). */
    private static UUID failedDocument(UUID shipment, Fx fx) {
        ShipmentBulkItemResult created = generate(shipment, fx.type).items().get(0);
        assertThat(created.outcome()).isEqualTo(BulkItemOutcome.QUEUED);
        UUID id = created.documentId();
        assertThat(ctx.getBean(GeneratedDocumentService.class).markGenerationFailed(id, 1, "x")).isTrue();
        return id;
    }

    /** A transaction that holds the shipment row, as any writer of the shipment does until it commits. */
    private static Connection holdShipment(UUID shipment) throws SQLException {
        Connection c = raw();
        c.setAutoCommit(false);
        try (PreparedStatement ps = c.prepareStatement("SELECT id FROM edms.shipments WHERE id = ? FOR UPDATE")) {
            ps.setObject(1, shipment);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
            }
        }
        return c;
    }

    /**
     * Retry-all and one writer of the shipment, queued on the shipment row lock in a fixed order: a raw transaction
     * holds the row, the first call is started and seen waiting on that lock, then the second, then the row is
     * released. PostgreSQL grants a contended row lock to its waiters in queue order, so the first call's transaction
     * commits before the second's lock is granted. Retry-all's reads before the lock (candidates, live documents,
     * shipment tables) run before either. [0] is retry-all, [1] the writer.
     */
    private static Settled[] retryAllQueuedWith(UUID shipment, boolean writerFirst, Callable<Object> writer)
            throws Exception {
        Callable<Object> retryAll = () -> ctx.getBean(ShipmentBulkGenerationService.class).retryFailed(shipment, null);
        assertThat(shipmentLockWaiters()).as("HARNESS: no lock waiter before the race").isZero();
        List<Future<Object>> started = new ArrayList<>();
        try (Connection holder = holdShipment(shipment)) {
            try {
                started.add(async(writerFirst ? writer : retryAll));
                awaitShipmentLockWaiters(1);
                started.add(async(writerFirst ? retryAll : writer));
                awaitShipmentLockWaiters(2);
            } finally {
                holder.rollback();
            }
        } catch (Exception | Error e) {
            started.forEach(f -> f.cancel(true));
            throw e;
        }
        Settled first = settle(started.get(0));
        Settled second = settle(started.get(1));
        return writerFirst ? new Settled[] { second, first } : new Settled[] { first, second };
    }

    private static String order(boolean writerFirst) {
        return writerFirst ? "writer first" : "retry-all first";
    }

    private static int shipmentLockWaiters() throws SQLException {
        return Integer.parseInt(one("""
                SELECT count(*) FROM pg_stat_activity
                WHERE datname = current_database() AND wait_event_type = 'Lock'
                  AND query ILIKE '%shipments%' AND query ILIKE '%for%update%'"""));
    }

    /** Bounded observation of the server (not a fixed sleep): waits until {@code expected} backends wait on a shipment lock. */
    private static void awaitShipmentLockWaiters(int expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            if (shipmentLockWaiters() >= expected) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("HARNESS: " + expected + " calls were not seen waiting on the shipment lock within 30 s");
    }

    /**
     * Retry-all's single item requeued the document exactly once: the response, the row, one new outbox row, no
     * number taken, one request audit row that records the outcome.
     */
    private static void assertRetryAllRequeued(String label, Settled retryAll, UUID shipment, Fx fx, UUID document)
            throws SQLException {
        assertThat(retryAll.error).as(label + ": retry-all never throws").isNull();
        ShipmentBulkGenerationResponse response = (ShipmentBulkGenerationResponse) retryAll.value;
        assertThat(response.items()).as(label + ": retry-all items").hasSize(1);
        ShipmentBulkItemResult item = response.items().get(0);
        assertThat(item.documentId()).as(label).isEqualTo(document);
        assertThat(item.outcome()).as(label + ": retry-all outcome").isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(item.refreshed()).as(label + ": an unsynced bulk candidate is refreshed").isTrue();
        assertThat(status(document)).as(label).isEqualTo("PROCESSING");
        assertThat(attempts(document)).as(label).isEqualTo(2);
        assertThat(outboxForDocument(document)).as(label + ": the create row and one requeue row").isEqualTo(2);
        assertThat(counter(fx)).as(label + ": retry-all takes no number").isEqualTo(1);
        assertThat(auditRows(shipment, "BULK_DOCUMENT_RETRY_FAILED")).as(label + ": retry-all audit rows").isEqualTo(1);
        assertThat(one("SELECT new_value FROM edms.audit_logs WHERE entity_type = 'Shipment'"
                + " AND entity_id = '" + shipment + "' AND action = 'BULK_DOCUMENT_RETRY_FAILED'")).as(label + ": audited outcome").contains("REQUEUED")
                .doesNotContain("interrupted");
    }

    /**
     * Order witness: the writer's write and the requeue's {@code updated_at} are both stamped after their lock was
     * granted, so the first transaction's stamp is strictly earlier.
     */
    private static void assertWriteOrder(String label, boolean writerFirst, String writerStampSql, UUID document)
            throws SQLException {
        String requeueStamp = "(SELECT updated_at FROM edms.generated_documents WHERE id = '" + document + "')";
        String writerStamp = "(" + writerStampSql + ")";
        String sql = writerFirst ? "SELECT " + writerStamp + " < " + requeueStamp
                : "SELECT " + requeueStamp + " < " + writerStamp;
        assertThat(one(sql)).as(label + ": the first transaction's write is the earlier one").isEqualTo("t");
    }

    private static int auditRows(UUID shipment, String action) throws SQLException {
        return Integer.parseInt(one("SELECT count(*) FROM edms.audit_logs WHERE entity_type = 'Shipment' AND entity_id = '"
                + shipment + "' AND action = '" + action + "'"));
    }

    private static <T> Future<T> async(Callable<T> body) {
        return pool.submit(() -> {
            SecurityContextHolder.getContext()
                    .setAuthentication(new UsernamePasswordAuthenticationToken(USER, null, List.of()));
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

    // ------------------------------------------------------------------ fixtures and probes

    private record Fx(UUID type, String code, UUID numbering) {
    }

    private static UUID seedShipment() throws SQLException {
        UUID customer = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'S06')", customer,
                    "C" + customer.toString().substring(0, 8));
            update(c, "INSERT INTO edms.shipments (id, shipment_number, customer_id) VALUES (?, ?, ?)", shipment,
                    "S" + shipment.toString().substring(0, 8), customer);
        }
        return shipment;
    }

    private static Fx seedType() throws SQLException {
        UUID type = UUID.randomUUID();
        UUID numbering = UUID.randomUUID();
        UUID template = UUID.randomUUID();
        String code = "OK" + type.toString().substring(0, 8).toUpperCase();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'S06')", type, code);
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
        return new Fx(type, code, numbering);
    }

    private static long deadlocks() {
        String logs = POSTGRES.getLogs();
        int n = 0;
        for (int i = logs.indexOf("deadlock detected"); i >= 0; i = logs.indexOf("deadlock detected", i + 17)) {
            n++;
        }
        return n;
    }

    /** The real manual path (202 with the new document); the controller's own transaction commits on return. */
    private static UUID manualCreate(UUID shipment, UUID type) {
        DocumentGenerationController controller = ctx.getBean(DocumentGenerationController.class);
        assertThat(AopUtils.isAopProxy(controller)).as("the controller bean is the transactional proxy").isTrue();
        var response = controller.generateUnified(
                new UnifiedDocumentGenerationRequest(type, "EXCEL", List.of(), Map.of(), false, null, shipment));
        assertThat(response.getStatusCode().value()).isEqualTo(202);
        return response.getBody().document().id();
    }

    private static void update(String sql, Object... params) throws SQLException {
        try (Connection c = raw()) {
            update(c, sql, params);
        }
    }

    /** The live documents of DUP: active and not CANCELLED, of one type on one shipment. */
    private static int liveDocs(UUID shipment, UUID type) throws SQLException {
        return Integer.parseInt(one("SELECT count(*) FROM edms.generated_documents WHERE shipment_id = '" + shipment
                + "' AND document_type_id = '" + type + "' AND is_active AND status <> 'CANCELLED'"));
    }

    private static String numberOf(UUID document) throws SQLException {
        return one("SELECT document_number FROM edms.generated_documents WHERE id = '" + document + "'");
    }

    private static GeneratedDocumentRequest runtimeValuesRequest(UUID type, Map<String, String> values) {
        return new GeneratedDocumentRequest(null, type, null, null, null, null, null, null, values, null);
    }

    private static String runtimeValuesOf(UUID document) throws SQLException {
        return one("SELECT runtime_values FROM edms.generated_documents WHERE id = '" + document + "'");
    }

    private static long versionOf(UUID document) throws SQLException {
        return Long.parseLong(one("SELECT version FROM edms.generated_documents WHERE id = '" + document + "'"));
    }

    private static int distinctNumbers(UUID type) throws SQLException {
        return Integer.parseInt(
                one("SELECT count(DISTINCT document_number) FROM edms.generated_documents WHERE document_type_id = '"
                        + type + "'"));
    }

    private static int docs(UUID type) throws SQLException {
        return Integer.parseInt(one("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = '" + type + "'"));
    }

    private static long counter(Fx fx) throws SQLException {
        return Long.parseLong(
                one("SELECT current_sequence FROM edms.numbering_configurations WHERE id = '" + fx.numbering + "'"));
    }

    private static int attempts(UUID document) throws SQLException {
        return Integer.parseInt(one("SELECT generation_attempts FROM edms.generated_documents WHERE id = '" + document + "'"));
    }

    private static String status(UUID document) throws SQLException {
        return one("SELECT status FROM edms.generated_documents WHERE id = '" + document + "'");
    }

    private static int outboxFor(UUID type) throws SQLException {
        return Integer.parseInt(one("""
                SELECT count(*) FROM edms.outbox_messages o JOIN edms.generated_documents d ON d.id = o.aggregate_id
                WHERE d.document_type_id = '""" + type + "'"));
    }

    private static int outboxForDocument(UUID document) throws SQLException {
        return Integer.parseInt(one("SELECT count(*) FROM edms.outbox_messages WHERE aggregate_id = '" + document + "'"));
    }

    private static int selectionsFor(UUID type) throws SQLException {
        return Integer.parseInt(one("""
                SELECT count(*) FROM edms.document_selections s
                JOIN edms.generated_documents d ON d.id = s.generated_document_id
                WHERE d.document_type_id = '""" + type + "'"));
    }

    private static int orphanOutbox() throws SQLException {
        return Integer.parseInt(one("""
                SELECT count(*) FROM edms.outbox_messages o WHERE o.type = 'DOCUMENT_GENERATION'
                  AND NOT EXISTS (SELECT 1 FROM edms.generated_documents d WHERE d.id = o.aggregate_id)"""));
    }

    private static Connection raw() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static String one(String sql) throws SQLException {
        try (Connection c = raw(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            return ps.executeUpdate();
        }
    }
}
