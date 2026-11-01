package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
import java.util.concurrent.TimeoutException;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.ClockConfig;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.dto.TableData;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.generated.GeneratedDocumentMapperImpl;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.numbering.NumberingConfigurationMapperImpl;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionMapperImpl;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ShipmentCustomValuesService;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;
import com.almanara.edms.support.V1ChainPostgres;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 RA-03: PostgreSQL evidence for {@link ShipmentBulkGenerationService#retryFailed} (RETRY-ALL, decisions D-D
 * and Q-UC) on the v1 chain (V1 to V32, {@link V1ChainPostgres}).
 *
 * <p>
 * Boundaries: mocked are file storage, the data-access guard, signatures, the engine, RabbitMQ and the saved-selection
 * service. The {@code DataFetcherService} is the real one (needed by the row-limit case); the shipment tables of a
 * request are fixed by a resolver spy, as in the other bulk PostgreSQL tests. The orchestrator, executor, document,
 * numbering and outbox services, the runner and the repositories are real. Documents are seeded by SQL, as a committed
 * bulk create followed by a failed generation leaves them. The two retry-all calls, and a manual requeue that commits
 * during a retry-all, are forced to overlap by holding the shipment row until the waiters are seen in
 * {@code pg_stat_activity}; the retry-all against manual-requeue race is a finite run behind latches, not a statement
 * about every interleaving. HTTP and method security are not involved.
 *
 * <p>
 * A candidate whose document another request requeued between the candidate read and the item's cheap duplicate
 * read is that live document itself and is reported {@code IN_PROGRESS} with its own id; the race tests accept only
 * {@code REQUEUED} and {@code IN_PROGRESS}, and never a second requeue.
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentBulkRetryAllPostgresTest {

    private static final String USER = "tester";
    private static final String REASON_NO_LONGER_RETRYABLE = "DOCUMENT_NO_LONGER_RETRYABLE";
    private static final TableData SHIPMENT_TABLE = new TableData("shipments", List.of(Map.of("id", "s")));
    private static final List<TableData> TABLES = List.of(SHIPMENT_TABLE);
    private static final long WAIT_SECONDS = 30;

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
            DataFetcherService.class })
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

        /** The real resolver, except that the shipment tables of a request are fixed. */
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
        ShipmentDocumentSelectionService shipmentDocumentSelectionService() {
            return mock(ShipmentDocumentSelectionService.class);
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
        List<String> properties = new ArrayList<>(V1ChainPostgres.properties(POSTGRES));
        properties.add("spring.datasource.hikari.connection-init-sql=SET lock_timeout = '60s'");
        properties.add("spring.datasource.hikari.maximum-pool-size=10");
        properties.add("app.outbox.confirm-timeout-ms=50");
        ctx = new AnnotationConfigApplicationContext();
        TestPropertyValues.of(properties).applyTo(ctx);
        // user configuration first, auto-configurations after it (the order ApplicationContextRunner uses)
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

    // ------------------------------------------------------------------ 1. eligibility matrix

    @Test
    void onlyTheFailedUnsyncedActiveBulkDocumentOfThisShipmentIsRequeued() throws Exception {
        UUID shipment = seedShipment();
        UUID otherShipment = seedShipment();
        UUID eligible = seedDoc(shipment, seedType(code(1), false), "FAILED", true, false, true, Instant.now());
        UUID manual = seedDoc(shipment, seedType(code(2), false), "FAILED", false, false, true, Instant.now());
        UUID synced = seedDoc(shipment, seedType(code(3), false), "FAILED", true, true, true, Instant.now());
        UUID inactive = seedDoc(shipment, seedType(code(4), false), "FAILED", true, false, false, Instant.now());
        UUID elsewhere = seedDoc(otherShipment, seedType(code(5), false), "FAILED", true, false, true, Instant.now());
        UUID processing = seedDoc(shipment, seedType(code(6), false), "PROCESSING", true, false, true, Instant.now());
        UUID completed = seedDoc(shipment, seedType(code(7), false), "COMPLETED", true, false, true, Instant.now());
        List<UUID> untouched = List.of(manual, synced, inactive, elsewhere, processing, completed);
        Map<UUID, Long> versions = new java.util.HashMap<>();
        for (UUID id : untouched) {
            versions.put(id, versionOf(id));
        }
        long versionBefore = versionOf(eligible);

        ShipmentBulkGenerationResponse response = retryAll(shipment);

        assertThat(response.shipmentId()).isEqualTo(shipment);
        assertThat(response.items()).hasSize(1);
        ShipmentBulkItemResult item = response.items().get(0);
        assertThat(item.documentId()).isEqualTo(eligible);
        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(status(eligible)).isEqualTo("PROCESSING");
        assertThat(attempts(eligible)).isEqualTo(2);
        assertThat(versionOf(eligible)).isGreaterThan(versionBefore);
        assertThat(outbox(eligible)).as("exactly one new outbox row").isEqualTo(1);
        for (UUID id : untouched) {
            assertThat(attempts(id)).as("attempts of " + id).isEqualTo(1);
            assertThat(versionOf(id)).as("version of " + id).isEqualTo(versions.get(id));
            assertThat(outbox(id)).as("outbox of " + id).isZero();
        }
        assertThat(status(manual)).isEqualTo("FAILED");
        assertThat(status(synced)).isEqualTo("FAILED");
        assertThat(status(inactive)).isEqualTo("FAILED");
        assertThat(status(elsewhere)).isEqualTo("FAILED");
        assertThat(status(processing)).isEqualTo("PROCESSING");
        assertThat(status(completed)).isEqualTo("COMPLETED");
    }

    // ------------------------------------------------------------------ 2. empty and unknown shipments

    @Test
    void anEmptyShipmentGivesNoItemsAndAnUnknownOrInactiveShipmentIsNotFound() throws Exception {
        UUID empty = seedShipment();
        UUID inactive = seedShipment();
        seedDoc(inactive, seedType(code(1), false), "FAILED", true, false, true, Instant.now());
        try (Connection c = raw()) {
            update(c, "UPDATE edms.shipments SET is_active = false WHERE id = ?", inactive);
        }

        assertThat(retryAll(empty).items()).isEmpty();
        assertThatThrownBy(() -> retryAll(UUID.randomUUID())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> retryAll(inactive)).isInstanceOf(ResourceNotFoundException.class);
    }

    // ------------------------------------------------------------------ 3. the 50-document bound

    @Test
    void fiftyEligibleDocumentsAreAllRequeued() throws Exception {
        UUID shipment = seedShipment();
        List<UUID> docs = seedFailedDocuments(shipment, 50, 1);

        ShipmentBulkGenerationResponse response = retryAll(shipment);

        assertThat(response.items()).hasSize(50);
        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome).containsOnly(BulkItemOutcome.REQUEUED);
        for (UUID doc : docs) {
            assertThat(status(doc)).isEqualTo("PROCESSING");
            assertThat(outbox(doc)).isEqualTo(1);
        }
    }

    @Test
    void fiftyOneEligibleDocumentsGiveTheFirstFiftyByTypeCodeAndTheNextCallTheRest() throws Exception {
        UUID shipment = seedShipment();
        List<UUID> docs = seedFailedDocuments(shipment, 51, 1);

        ShipmentBulkGenerationResponse first = retryAll(shipment);

        assertThat(first.items()).extracting(ShipmentBulkItemResult::documentId)
                .containsExactlyElementsOf(docs.subList(0, 50));
        assertThat(first.items()).extracting(ShipmentBulkItemResult::outcome).containsOnly(BulkItemOutcome.REQUEUED);
        UUID last = docs.get(50);
        assertThat(status(last)).as("the 51st waits").isEqualTo("FAILED");
        assertThat(attempts(last)).isEqualTo(1);
        assertThat(outbox(last)).isZero();

        ShipmentBulkGenerationResponse second = retryAll(shipment);

        assertThat(second.items()).hasSize(1);
        assertThat(second.items().get(0).documentId()).isEqualTo(last);
        assertThat(second.items().get(0).outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(status(last)).isEqualTo("PROCESSING");
        assertThat(attempts(last)).isEqualTo(2);
        for (UUID doc : docs) {
            assertThat(attempts(doc)).as("every document requeued exactly once").isEqualTo(2);
            assertThat(outbox(doc)).isEqualTo(1);
        }
    }

    // ------------------------------------------------------------------ 4. decision D-D

    @Test
    void aCandidateBlockedByALiveManualSiblingIsNotListedAndTakesNoPlaceInTheFifty() throws Exception {
        UUID shipment = seedShipment();
        // the blocked types sort first, so a listed blocked document would push an eligible one out of the fifty
        Fx draftType = seedType(code(0), false);
        UUID blockedByDraft = seedDoc(shipment, draftType, "FAILED", true, false, true, Instant.now());
        seedDoc(shipment, draftType, "DRAFT", false, true, true, Instant.now());
        Fx completedType = seedType(code(1), false);
        UUID blockedByCompleted = seedDoc(shipment, completedType, "FAILED", true, false, true, Instant.now());
        seedDoc(shipment, completedType, "COMPLETED", false, true, true, Instant.now());
        List<UUID> docs = seedFailedDocuments(shipment, 50, 2);

        ShipmentBulkGenerationResponse response = retryAll(shipment);

        assertThat(response.items()).extracting(ShipmentBulkItemResult::documentId).containsExactlyElementsOf(docs);
        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome).containsOnly(BulkItemOutcome.REQUEUED);
        for (UUID blocked : List.of(blockedByDraft, blockedByCompleted)) {
            assertThat(status(blocked)).isEqualTo("FAILED");
            assertThat(attempts(blocked)).isEqualTo(1);
            assertThat(outbox(blocked)).isZero();
        }
    }

    @Test
    void ofTwoFailedCandidatesOfOneTypeTheNewerIsRequeuedAndTheOlderIsRejectedAsItself() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType(code(1), false);
        UUID older = seedDoc(shipment, fx, "FAILED", true, false, true, Instant.now().minus(1, ChronoUnit.HOURS));
        UUID newer = seedDoc(shipment, fx, "FAILED", true, false, true, Instant.now());

        ShipmentBulkGenerationResponse response = retryAll(shipment);

        assertThat(response.items()).hasSize(2);
        ShipmentBulkItemResult newerItem = itemFor(response, newer);
        ShipmentBulkItemResult olderItem = itemFor(response, older);
        assertThat(newerItem.outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
        assertThat(olderItem.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(olderItem.reason()).isEqualTo(REASON_NO_LONGER_RETRYABLE);
        assertThat(olderItem.documentId()).as("the candidate itself, never the blocking one").isEqualTo(older);
        assertThat(status(newer)).isEqualTo("PROCESSING");
        assertThat(attempts(newer)).isEqualTo(2);
        assertThat(outbox(newer)).isEqualTo(1);
        assertThat(status(older)).isEqualTo("FAILED");
        assertThat(attempts(older)).isEqualTo(1);
        assertThat(outbox(older)).isZero();
    }

    // ------------------------------------------------------------------ 5. no numbering counter lock

    @Test
    void retryAllCompletesWhileAnotherConnectionHoldsTheTypesNumberingCounter() throws Exception {
        UUID shipment = seedShipment();
        Fx fx = seedType(code(1), true);
        UUID doc = seedDoc(shipment, fx, "FAILED", true, false, true, Instant.now());

        try (Connection lock = raw()) {
            lock.setAutoCommit(false);
            try (PreparedStatement ps = lock
                    .prepareStatement("SELECT id FROM edms.numbering_configurations WHERE id = ? FOR UPDATE")) {
                ps.setObject(1, fx.numbering());
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).as("HARNESS: the counter row is locked by the test").isTrue();
                }
            }
            try {
                ShipmentBulkGenerationResponse response = await(async(() -> retryAll(shipment)));

                assertThat(response.items()).hasSize(1);
                assertThat(response.items().get(0).documentId()).isEqualTo(doc);
                assertThat(response.items().get(0).outcome()).isEqualTo(BulkItemOutcome.REQUEUED);
            } finally {
                lock.rollback();
            }
        }
        assertThat(status(doc)).isEqualTo("PROCESSING");
        assertThat(counter(fx)).as("the counter was not touched").isZero();
    }

    // ------------------------------------------------------------------ 6. two retry-all calls together

    @Test
    void twoConcurrentRetryAllCallsRequeueEachDocumentExactlyOnce() throws Exception {
        UUID shipment = seedShipment();
        List<UUID> docs = seedFailedDocuments(shipment, 3, 1);

        // both calls are seen waiting on the held shipment row, so both read the same three candidates first: for each
        // document the second call to reach it finds it already requeued (the race branch is forced, not hoped for)
        List<ShipmentBulkItemResult> items = new ArrayList<>();
        for (ShipmentBulkGenerationResponse response : heldOnShipmentLock(shipment, 2, () -> retryAll(shipment))) {
            assertThat(response.items()).extracting(ShipmentBulkItemResult::documentId)
                    .as("each call reports every candidate it read").containsExactlyInAnyOrderElementsOf(docs);
            items.addAll(response.items());
        }

        for (UUID doc : docs) {
            assertThat(items.stream().filter(i -> doc.equals(i.documentId())).map(ShipmentBulkItemResult::outcome))
                    .as("reports of " + doc).containsExactlyInAnyOrder(BulkItemOutcome.REQUEUED,
                            BulkItemOutcome.IN_PROGRESS);
            assertThat(status(doc)).isEqualTo("PROCESSING");
            assertThat(attempts(doc)).as("one new attempt").isEqualTo(2);
            assertThat(outbox(doc)).as("one outbox row").isEqualTo(1);
        }
    }

    // ------------------------------------------------------------------ 7. retry-all against a manual requeue

    @Test
    void retryAllRacingAManualRequeueOfTheSameDocumentHasExactlyOneWinner() throws Exception {
        UUID shipment = seedShipment();
        UUID doc = seedDoc(shipment, seedType(code(1), false), "FAILED", true, false, true, Instant.now());
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);

        Future<ShipmentBulkGenerationResponse> retry = async(
                () -> startedTogether(ready, go, () -> retryAll(shipment)));
        Future<Boolean> manual = async(() -> startedTogether(ready, go, () -> manualRequeue(doc)));
        assertThat(ready.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("HARNESS: both callers are waiting").isTrue();
        go.countDown();
        ShipmentBulkGenerationResponse response = await(retry);
        boolean manualWon = await(manual);

        // the retry-all item is absent only when the manual requeue committed before the candidates were read
        for (ShipmentBulkItemResult item : response.items()) {
            assertThat(item.documentId()).isEqualTo(doc);
            assertThat(acceptable(item)).as("outcome " + item.outcome() + "/" + item.reason()).isTrue();
        }
        boolean retryWon = response.items().stream().anyMatch(i -> i.outcome() == BulkItemOutcome.REQUEUED);
        assertThat(manualWon ^ retryWon).as("exactly one requeue wins").isTrue();
        assertThat(status(doc)).isEqualTo("PROCESSING");
        assertThat(attempts(doc)).as("attempts +1 once").isEqualTo(2);
        assertThat(outbox(doc)).as("one outbox row").isEqualTo(1);
    }

    @Test
    void aManualRequeueCommittedWhileRetryAllWaitsOnTheShipmentIsReportedInProgressAndNotRequeuedAgain()
            throws Exception {
        UUID shipment = seedShipment();
        UUID doc = seedDoc(shipment, seedType(code(1), false), "FAILED", true, false, true, Instant.now());
        Future<ShipmentBulkGenerationResponse> retry = null;

        // retry-all has read the document as a FAILED candidate and waits on the shipment row; the manual requeue
        // (which does not take that row) commits meanwhile, so the item finds it requeued once it gets the lock
        try (Connection holder = holdShipment(shipment)) {
            try {
                retry = async(() -> retryAll(shipment));
                awaitShipmentLockWaiters(1);
                assertThat(manualRequeue(doc)).as("the manual requeue commits while the row is held").isTrue();
            } finally {
                holder.rollback();
            }
        } catch (Exception | Error e) {
            if (retry != null) {
                retry.cancel(true);
            }
            throw e;
        }

        ShipmentBulkGenerationResponse response = await(retry);
        assertThat(response.items()).hasSize(1);
        ShipmentBulkItemResult item = response.items().get(0);
        assertThat(item.documentId()).isEqualTo(doc);
        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.IN_PROGRESS);
        assertThat(status(doc)).isEqualTo("PROCESSING");
        assertThat(attempts(doc)).as("attempts +1 once, by the manual requeue").isEqualTo(2);
        assertThat(outbox(doc)).as("one outbox row").isEqualTo(1);
    }

    /** The manual endpoint's work: requeue and one outbox row in one transaction; false when it lost. */
    private static boolean manualRequeue(UUID doc) {
        PlatformTransactionManager transactionManager = ctx.getBean(PlatformTransactionManager.class);
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                GeneratedDocument queued = ctx.getBean(GeneratedDocumentService.class).requeueForGeneration(doc,
                        "manual");
                ctx.getBean(OutboxMessagePublisher.class).saveOutboxMessage(doc, "DOCUMENT_GENERATION",
                        new DocumentGenerationMessage(UUID.randomUUID(), null, doc, "EXCEL", "manual", false, null,
                                queued.getGenerationAttempts()));
            });
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ 8. FX-03 end to end

    @Test
    void aStoredSelectionOverTheRowLimitIsRejectedAsSelectionInvalidAndNothingIsWritten() throws Exception {
        UUID shipment = seedShipment();
        UUID doc = seedDoc(shipment, seedType(code(1), false), "FAILED", true, false, true, Instant.now());
        List<String> rowIds = new ArrayList<>();
        for (int i = 0; i <= DataFetcherService.DEFAULT_MAX_SELECTED_ROWS; i++) {
            rowIds.add("\"" + UUID.randomUUID() + "\"");
        }
        try (Connection c = raw()) {
            update(c, """
                    INSERT INTO edms.document_selections (id, generated_document_id, table_name, row_ids, field_names)
                    VALUES (?, ?, 'customers', ?::jsonb, '["company_name"]'::jsonb)""", UUID.randomUUID(), doc,
                    "[" + String.join(",", rowIds) + "]");
        }

        ShipmentBulkGenerationResponse response = retryAll(shipment);

        assertThat(response.items()).hasSize(1);
        ShipmentBulkItemResult item = response.items().get(0);
        assertThat(item.outcome()).isEqualTo(BulkItemOutcome.REJECTED);
        assertThat(item.reason()).isEqualTo("SELECTION_INVALID");
        assertThat(item.documentId()).isEqualTo(doc);
        assertThat(status(doc)).isEqualTo("FAILED");
        assertThat(attempts(doc)).isEqualTo(1);
        assertThat(outbox(doc)).isZero();
    }

    // ------------------------------------------------------------------ calls and synchronization

    private static ShipmentBulkGenerationResponse retryAll(UUID shipment) {
        return ctx.getBean(ShipmentBulkGenerationService.class).retryFailed(shipment, null);
    }

    private static ShipmentBulkItemResult itemFor(ShipmentBulkGenerationResponse response, UUID document) {
        ShipmentBulkItemResult found = response.items().stream().filter(i -> document.equals(i.documentId()))
                .findFirst().orElse(null);
        assertThat(found).as("an item for " + document).isNotNull();
        return found;
    }

    /** What a concurrent retry-all item may be: never a second requeue, a rejection or a failure (see the class note). */
    private static boolean acceptable(ShipmentBulkItemResult item) {
        return item.outcome() == BulkItemOutcome.REQUEUED || item.outcome() == BulkItemOutcome.IN_PROGRESS;
    }

    private static <T> T startedTogether(CountDownLatch ready, CountDownLatch go, Callable<T> body) throws Exception {
        ready.countDown();
        if (!go.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
            throw new IllegalStateException("HARNESS: the start signal never came");
        }
        return body.call();
    }

    /**
     * Starts {@code n} copies of {@code body} while a raw transaction holds the shipment row, waits until all of them
     * wait on that lock, releases it and returns their results. The holder is released and the calls are cancelled
     * even when the wait fails.
     */
    private static <T> List<T> heldOnShipmentLock(UUID shipment, int n, Callable<T> body) throws Exception {
        List<Future<T>> futures = new ArrayList<>();
        try (Connection holder = holdShipment(shipment)) {
            try {
                for (int i = 0; i < n; i++) {
                    futures.add(async(body));
                }
                awaitShipmentLockWaiters(n);
            } finally {
                holder.rollback();
            }
        } catch (Exception | Error e) {
            futures.forEach(f -> f.cancel(true));
            throw e;
        }
        List<T> results = new ArrayList<>();
        for (Future<T> f : futures) {
            results.add(await(f));
        }
        return results;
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
        } catch (SQLException | RuntimeException | Error e) {
            c.close();
            throw e;
        }
        return c;
    }

    /** Bounded observation of the server (not a fixed sleep): waits until {@code expected} backends wait on a shipment lock. */
    private static void awaitShipmentLockWaiters(int expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            int waiting = Integer.parseInt(one("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname = current_database() AND wait_event_type = 'Lock'
                      AND query ILIKE '%shipments%' AND query ILIKE '%for%update%'"""));
            if (waiting >= expected) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("HARNESS: " + expected + " calls were not seen waiting on the shipment lock within "
                + WAIT_SECONDS + " s");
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

    /** The result of a call, within a bound; an exception of the call fails the test with it as the cause. */
    private static <T> T await(Future<T> future) throws Exception {
        try {
            return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw new AssertionError("the call failed: " + e.getCause(), e.getCause());
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new AssertionError("HARNESS: a call did not finish within " + WAIT_SECONDS + " s", e);
        }
    }

    // ------------------------------------------------------------------ fixtures and probes

    private record Fx(UUID type, String code, UUID templateVersion, UUID numbering) {
    }

    /** A 12-character type code (the column holds 20) that sorts by {@code index} and is unique across tests. */
    private static String code(int index) {
        return "R" + String.format("%03d", index) + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    /** {@code count} types with ascending codes starting at {@code firstIndex}, each with one eligible FAILED document. */
    private static List<UUID> seedFailedDocuments(UUID shipment, int count, int firstIndex) throws SQLException {
        List<UUID> docs = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            docs.add(seedDoc(shipment, seedType(code(firstIndex + i), false), "FAILED", true, false, true,
                    Instant.now()));
        }
        return docs;
    }

    private static UUID seedShipment() throws SQLException {
        UUID customer = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'RA03')", customer,
                    "C" + customer.toString().substring(0, 8));
            update(c, "INSERT INTO edms.shipments (id, shipment_number, customer_id) VALUES (?, ?, ?)", shipment,
                    "S" + shipment.toString().substring(0, 8), customer);
        }
        return shipment;
    }

    /** A type with a template and a published uploaded-Excel version (a retry needs it for the message format). */
    private static Fx seedType(String code, boolean withNumbering) throws SQLException {
        UUID type = UUID.randomUUID();
        UUID numbering = UUID.randomUUID();
        UUID template = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'RA03')", type, code);
            if (withNumbering) {
                update(c, """
                        INSERT INTO edms.numbering_configurations
                            (id, document_type_id, prefix, sequence_start, current_sequence, padding, reset_policy)
                        VALUES (?, ?, ?, 1, 0, 6, 'NEVER')""", numbering, type, code.substring(0, 10));
            }
            update(c, "INSERT INTO edms.templates (id, document_type_id, name, format) VALUES (?, ?, 'T', 'EXCEL')",
                    template, type);
            update(c, """
                    INSERT INTO edms.template_versions (id, template_id, version_number, status, source_type)
                    VALUES (?, ?, 1, 'PUBLISHED', 'UPLOADED_EXCEL')""", version, template);
        }
        return new Fx(type, code, version, numbering);
    }

    /** A document as a committed bulk create and a failed generation leave it (attempt 1). */
    private static UUID seedDoc(UUID shipment, Fx fx, String status, boolean bulk, boolean synced, boolean active,
            Instant createdAt) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, """
                    INSERT INTO edms.generated_documents
                        (id, document_type_id, template_version_id, shipment_id, document_number, status, file_name,
                         storage_key, generation_attempts, is_active, synced, bulk_generated, data_snapshot, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, 'ra03.xlsx', ?, 1, ?, ?, ?, '[]'::jsonb, ?)""", id, fx.type(),
                    fx.templateVersion(), shipment, "RA3-" + id, status, "ra03/" + id, active, synced, bulk,
                    Timestamp.from(createdAt));
        }
        return id;
    }

    private static String status(UUID document) throws SQLException {
        return one("SELECT status FROM edms.generated_documents WHERE id = '" + document + "'");
    }

    private static int attempts(UUID document) throws SQLException {
        return Integer.parseInt(one("SELECT generation_attempts FROM edms.generated_documents WHERE id = '" + document + "'"));
    }

    private static long versionOf(UUID document) throws SQLException {
        return Long.parseLong(one("SELECT version FROM edms.generated_documents WHERE id = '" + document + "'"));
    }

    private static int outbox(UUID document) throws SQLException {
        return Integer.parseInt(one("SELECT count(*) FROM edms.outbox_messages WHERE aggregate_id = '" + document + "'"));
    }

    private static long counter(Fx fx) throws SQLException {
        return Long.parseLong(
                one("SELECT current_sequence FROM edms.numbering_configurations WHERE id = '" + fx.numbering() + "'"));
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
