package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkReconciliationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkReconciliationResponse.Item;
import com.almanara.edms.shipment.dto.ShipmentResponse;
import com.almanara.edms.support.V1ChainPostgres;

import jakarta.persistence.EntityManagerFactory;

/**
 * Spec 011 S-08: the reconciliation read ({@link ShipmentBulkReconciliationService#reconcile}, the call behind the GET)
 * against a real PostgreSQL at V32.
 *
 * <p>
 * Boundaries. The real service, repositories, Hibernate and Flyway run; the controller, HTTP and method security are not
 * involved (the service is called directly, on a thread with no transaction). Caching: spring caching is enabled with a
 * {@link ConcurrentMapCacheManager}, but the real {@code ShipmentService} (fifteen collaborators, none relevant to the
 * read under test) is not built. Instead the {@code "shipment"} entry, keyed by the shipment id exactly as
 * {@code ShipmentService.findById} keys it, is warmed directly with a stale {@link ShipmentResponse} (the type that
 * method caches) that lists the documents in their old state. The test then shows that the reconciliation read neither
 * consults nor changes that entry and reports the database state. It does not prove that
 * {@code ShipmentService.findById} itself is cached. The requeue and the consumer's completion are simulated by SQL
 * updates that write the columns {@code GeneratedDocumentService.requeueForGeneration} writes (status, generation
 * status, attempts, version); neither real path runs here. The real requeue followed by the GET is covered over HTTP by
 * {@code ShipmentBulkGenerationIT} (S-14).
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentBulkReconciliationPostgresTest {

    private static final String USER = "tester";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    private static AnnotationConfigApplicationContext ctx;
    private static JdbcTemplate jdbc;
    private static Statistics statistics;

    @Configuration
    @EnableCaching
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ShipmentBulkReconciliationService.class })
    static class TestConfig {

        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("shipment", "shipmentList");
        }
    }

    @BeforeAll
    static void start() {
        List<String> properties = new ArrayList<>(V1ChainPostgres.properties(POSTGRES));
        properties.add("spring.jpa.properties.hibernate.generate_statistics=true");
        ctx = new AnnotationConfigApplicationContext();
        TestPropertyValues.of(properties.toArray(String[]::new)).applyTo(ctx);
        ctx.register(TestConfig.class);
        ctx.register(Configurations.getClasses(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class)));
        ctx.refresh();
        DataSource dataSource = ctx.getBean(DataSource.class);
        V1ChainPostgres.assertAtTarget(dataSource);
        jdbc = new JdbcTemplate(dataSource);
        statistics = ctx.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
        assertThat(statistics.isStatisticsEnabled()).as("hibernate statistics").isTrue();
    }

    @AfterAll
    static void stop() {
        ctx.close();
    }

    // ------------------------------------------------------------------ the tests

    @Test
    void reconciliationReportsTheCurrentDatabaseStateNotACachedShipment() {
        UUID shipment = seedShipment();
        UUID failedType = seedType();
        UUID processingType = seedType();
        UUID failedDoc = seedDocument(shipment, failedType, "FAILED", "FAILED", 1, 20);
        UUID processingDoc = seedDocument(shipment, processingType, "PROCESSING", "GENERATING", 1, 10);

        // warm the "shipment" cache with a snapshot that shows the documents as they are now
        ShipmentResponse stale = staleShipment(shipment, List.of(
                staleDocument(failedDoc, failedType, shipment, "FAILED"),
                staleDocument(processingDoc, processingType, shipment, "PROCESSING")));
        Cache cache = ctx.getBean(CacheManager.class).getCache("shipment");
        assertThat(cache).isNotNull();
        cache.put(shipment, stale);
        assertThat(cache.get(shipment, ShipmentResponse.class)).as("warmed").isSameAs(stale);

        Map<UUID, Item> before = byType(reconcile(shipment));
        assertThat(before.get(failedType).documentStatus()).isEqualTo("FAILED");
        assertThat(before.get(failedType).attempt()).isEqualTo(1);
        assertThat(before.get(failedType).failed()).isTrue();
        assertThat(before.get(processingType).documentStatus()).isEqualTo("PROCESSING");

        // change the rows directly, as the requeue and the consumer would: FAILED -> PROCESSING (+1 attempt),
        // PROCESSING -> COMPLETED
        assertThat(jdbc.update("UPDATE edms.generated_documents SET status = 'PROCESSING', generation_status = 'QUEUED',"
                + " generation_attempts = generation_attempts + 1, version = version + 1 WHERE id = ?", failedDoc))
                .isEqualTo(1);
        assertThat(jdbc.update("UPDATE edms.generated_documents SET status = 'COMPLETED', generation_status = 'COMPLETED',"
                + " version = version + 1 WHERE id = ?", processingDoc)).isEqualTo(1);

        Map<UUID, Item> after = byType(reconcile(shipment));

        Item requeued = after.get(failedType);
        assertThat(requeued.documentId()).isEqualTo(failedDoc);
        assertThat(requeued.documentStatus()).as("requeued document status").isEqualTo("PROCESSING");
        assertThat(requeued.generationStatus()).isEqualTo("QUEUED");
        assertThat(requeued.attempt()).as("requeued document attempts").isEqualTo(2);
        assertThat(requeued.failed()).isFalse();
        assertThat(requeued.failureReason()).isNull();

        Item completed = after.get(processingType);
        assertThat(completed.documentId()).isEqualTo(processingDoc);
        assertThat(completed.documentStatus()).as("completed document status").isEqualTo("COMPLETED");
        assertThat(completed.generationStatus()).isEqualTo("COMPLETED");
        assertThat(completed.attempt()).isEqualTo(1);

        // the cached snapshot is still the stale one: the read neither used it nor refreshed or evicted it
        assertThat(cache.get(shipment, ShipmentResponse.class)).as("cache entry untouched").isSameAs(stale);
        assertThat(stale.documents().get(0).status()).as("the cache really was stale").isEqualTo("FAILED");
    }

    @Test
    void reconciliationRunsWithoutACallerTransactionAndMapsEveryExposedField() {
        UUID shipment = seedShipment();
        UUID type = seedType();
        UUID doc = seedDocument(shipment, type, "FAILED", "FAILED", 3, 5);
        seedDocument(shipment, seedType(), "DRAFT", "PENDING", 0, 1);

        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("caller transaction").isFalse();
        assertThat(TransactionSynchronizationManager.isSynchronizationActive()).as("caller synchronization").isFalse();

        assertThatCode(() -> {
            ShipmentBulkReconciliationResponse response = reconcile(shipment);
            assertThat(response.shipmentId()).isEqualTo(shipment);
            assertThat(response.generatedAt()).isNotNull();
            assertThat(response.items()).hasSize(2);
            Item item = byType(response).get(type);
            assertThat(item.documentTypeId()).isEqualTo(type);
            assertThat(item.documentId()).isEqualTo(doc);
            assertThat(item.documentNumber()).isNotBlank();
            assertThat(item.documentStatus()).isEqualTo("FAILED");
            assertThat(item.generationStatus()).isEqualTo("FAILED");
            assertThat(item.attempt()).isEqualTo(3);
            assertThat(item.origin()).isNotNull();
            assertThat(item.createdAt()).isNotNull();
            assertThat(item.createdBy()).isEqualTo("seed");
            assertThat(item.failed()).isTrue();
            assertThat(item.failureReason()).isEqualTo(ShipmentBulkReconciliationService.FAILURE_REASON);
            assertThat(item.documentsOfType()).isEqualTo(1);
        }).doesNotThrowAnyException();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @Test
    void reconciliationWritesNothing() {
        UUID shipment = seedShipment();
        UUID type = seedType();
        seedDocument(shipment, type, "FAILED", "FAILED", 2, 30);
        seedDocument(shipment, type, "COMPLETED", "COMPLETED", 1, 20);
        seedDocument(shipment, seedType(), "PROCESSING", "GENERATING", 1, 10);

        List<Map<String, Object>> documentsBefore = documentRows();
        long outboxBefore = count("outbox_messages");
        long auditBefore = count("audit_logs");

        ShipmentBulkReconciliationResponse response = reconcile(shipment);
        assertThat(response.items()).hasSize(2);
        reconcile(shipment);

        assertThat(documentRows()).as("generated_documents rows").isEqualTo(documentsBefore);
        assertThat(count("outbox_messages")).as("outbox rows").isEqualTo(outboxBefore);
        assertThat(count("audit_logs")).as("audit rows").isEqualTo(auditBefore);
    }

    @Test
    void statementCountDoesNotGrowWithTheNumberOfDocuments() {
        // one throwaway call so one-time initialization is not counted
        UUID warmup = seedShipment();
        seedDocuments(warmup, 1);
        reconcile(warmup);

        long one = statementsFor(1);
        long ten = statementsFor(10);
        long thirty = statementsFor(30);
        String observed = "prepared statements for 1 / 10 / 30 documents of distinct types: " + one + " / " + ten
                + " / " + thirty;

        assertThat(thirty).as(observed).isEqualTo(ten);
        assertThat(ten).as(observed).isEqualTo(one);
    }

    // ------------------------------------------------------------------ helpers

    private static ShipmentBulkReconciliationResponse reconcile(UUID shipment) {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(USER, null, List.of()));
        try {
            return ctx.getBean(ShipmentBulkReconciliationService.class).reconcile(shipment, null);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static Map<UUID, Item> byType(ShipmentBulkReconciliationResponse response) {
        return response.items().stream().collect(Collectors.toMap(Item::documentTypeId, Function.identity()));
    }

    private static long statementsFor(int documents) {
        UUID shipment = seedShipment();
        seedDocuments(shipment, documents);
        statistics.clear();
        ShipmentBulkReconciliationResponse response = reconcile(shipment);
        assertThat(response.items()).as("one item per distinct type").hasSize(documents);
        return statistics.getPrepareStatementCount();
    }

    private static void seedDocuments(UUID shipment, int count) {
        for (int i = 0; i < count; i++) {
            seedDocument(shipment, seedType(), "COMPLETED", "COMPLETED", 1, count - i);
        }
    }

    private static UUID seedShipment() {
        UUID customer = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        jdbc.update("INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'S08')", customer,
                "C" + customer.toString().substring(0, 8));
        jdbc.update("INSERT INTO edms.shipments (id, shipment_number, customer_id) VALUES (?, ?, ?)", shipment,
                "S" + shipment.toString().substring(0, 8), customer);
        return shipment;
    }

    private static UUID seedType() {
        UUID type = UUID.randomUUID();
        jdbc.update("INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'S08')", type,
                "RC" + type.toString().substring(0, 8).toUpperCase());
        return type;
    }

    /** A bulk generated, unsynced document of the shipment, created {@code ageMinutes} minutes ago. */
    private static UUID seedDocument(UUID shipment, UUID type, String status, String generationStatus, int attempts,
            int ageMinutes) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO edms.generated_documents
                    (id, document_number, document_type_id, status, file_name, storage_key, generation_status,
                     generation_attempts, is_active, synced, bulk_generated, shipment_id, created_at, updated_at,
                     created_by)
                VALUES (?, ?, ?, ?, 'f.xlsx', ?, ?, ?, TRUE, FALSE, TRUE, ?,
                        now() - make_interval(mins => ?), now() - make_interval(mins => ?), 'seed')""",
                id, "D" + id.toString().replace("-", "").substring(0, 20), type, status, "key/" + id,
                generationStatus, attempts, shipment, ageMinutes, ageMinutes);
        return id;
    }

    private static List<Map<String, Object>> documentRows() {
        return jdbc.queryForList("SELECT * FROM edms.generated_documents ORDER BY id");
    }

    private static long count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM edms." + table, Long.class);
    }

    private static GeneratedDocumentResponse staleDocument(UUID id, UUID type, UUID shipment, String status) {
        return new GeneratedDocumentResponse(id, "STALE", type, null, null, null, shipment, null, status, null, null,
                null, null, null, false, null, true, null, null, null, null, null);
    }

    private static ShipmentResponse staleShipment(UUID id, List<GeneratedDocumentResponse> documents) {
        // positional: id, number, then 28 nulls (customer .. containers), documents, governmentFiles, active, 4 audit
        return new ShipmentResponse(id, "STALE",
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null,
                documents, null, true, null, null, null, null);
    }
}
