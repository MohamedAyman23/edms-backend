package com.almanara.edms.document.numbering;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration.ResetPolicy;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.type.entity.DocumentType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Real PostgreSQL locking tests. CI supplies EDMS_TEST_JDBC_URL/USER/PASSWORD;
 * without an explicit test database this class is reported as skipped.
 * Only a randomly named schema created by this class is modified or dropped.
 */
@EnabledIfEnvironmentVariable(named = "EDMS_TEST_JDBC_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NumberingConcurrencyTest {

    private static final Instant JANUARY_2027 = Instant.parse("2027-01-01T12:00:00Z");

    private String schema;
    private JdbcTemplate jdbc;
    private EntityManagerFactory entityManagerFactory;
    private EntityManager entityManager;
    private NumberingConfigurationRepository repository;
    private TransactionTemplate transactions;
    private NumberingService service;

    @BeforeAll
    void startPersistence() {
        var dataSource = new DriverManagerDataSource(
                System.getenv("EDMS_TEST_JDBC_URL"),
                System.getenv().getOrDefault("EDMS_TEST_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("EDMS_TEST_JDBC_PASSWORD", "postgres"));
        var connectionProperties = new Properties();
        connectionProperties.setProperty("options", "-c lock_timeout=15000 -c statement_timeout=20000");
        dataSource.setConnectionProperties(connectionProperties);
        jdbc = new JdbcTemplate(dataSource);
        schema = "numbering_concurrency_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE SCHEMA " + schema);

        var factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(dataSource);
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        // DocumentType references Template (default template), which references TemplateVersion and Signature.
        factory.setPackagesToScan(
                NumberingConfiguration.class.getPackageName(), DocumentType.class.getPackageName(),
                Template.class.getPackageName(), Signature.class.getPackageName());
        factory.setJpaPropertyMap(Map.of(
                "hibernate.hbm2ddl.auto", "create-drop",
                "hibernate.default_schema", schema,
                "hibernate.show_sql", "false"));
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();
        entityManager = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        repository = new JpaRepositoryFactory(entityManager)
                .getRepository(NumberingConfigurationRepository.class);

        var transactionManager = new JpaTransactionManager(entityManagerFactory);
        transactions = new TransactionTemplate(transactionManager);

        // Other document-type repository queries reference unrelated document entities.
        // The allocator's existence check is stubbed; its repository, ORM, locks,
        // service implementation and transaction interceptor are the real ones.
        var documentTypes = mock(DocumentTypeRepository.class);
        when(documentTypes.existsByCode(anyString())).thenReturn(true);
        var target = new NumberingService(repository, mock(NumberingConfigurationMapper.class),
                mock(AuditLogService.class), documentTypes, Clock.fixed(JANUARY_2027, ZoneOffset.UTC));
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(
                transactionManager, new AnnotationTransactionAttributeSource()));
        service = (NumberingService) proxy.getProxy();
    }

    @BeforeEach
    void removeFixtures() {
        transactions.executeWithoutResult(status -> {
            entityManager.createQuery("delete from NumberingConfiguration").executeUpdate();
            entityManager.createQuery("delete from DocumentType").executeUpdate();
        });
    }

    @AfterAll
    void stopPersistence() {
        try {
            if (entityManagerFactory != null) {
                entityManagerFactory.close();
            }
        } finally {
            if (jdbc != null && schema != null) {
                jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }

    @Test
    void simultaneousYearlyRolloverResetsOnceAndAllocatesEveryNumberOnce() throws Exception {
        seedConfiguration(ResetPolicy.YEARLY, "2026", 900L, 100L);

        assertThat(allocateConcurrently(12)).containsExactlyInAnyOrderElementsOf(
                LongStream.range(100, 112).mapToObj(n -> "INV27" + String.format(Locale.ROOT, "%06d", n)).toList());
        assertCounter("2027", 111L);
    }

    @Test
    void simultaneousMonthlyRolloverResetsOnceAndIncludesBothYearAndMonth() throws Exception {
        seedConfiguration(ResetPolicy.MONTHLY, "2026-12", 900L, 100L);

        assertThat(allocateConcurrently(12)).containsExactlyInAnyOrderElementsOf(
                LongStream.range(100, 112).mapToObj(n -> "INV202701" + String.format(Locale.ROOT, "%06d", n)).toList());
        assertCounter("2027-01", 111L);
    }

    @Test
    void concurrentRequestsInCurrentPeriodContinueThePersistedCounter() throws Exception {
        seedConfiguration(ResetPolicy.YEARLY, "2027", 500L, 100L);

        assertThat(allocateConcurrently(12)).containsExactlyInAnyOrderElementsOf(
                LongStream.range(501, 513).mapToObj(n -> "INV27" + String.format(Locale.ROOT, "%06d", n)).toList());
        assertCounter("2027", 512L);
    }

    @Test
    void failedSurroundingDocumentTransactionRollsBackBothResetAndAllocation() {
        seedConfiguration(ResetPolicy.YEARLY, "2026", 900L, 100L);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            assertThat(service.generateNextNumber("INVOICE")).isEqualTo("INV27000100");
            throw new IllegalStateException("Document save failed");
        })).isInstanceOf(IllegalStateException.class).hasMessage("Document save failed");

        assertCounter("2026", 900L);
        assertThat(service.generateNextNumber("INVOICE")).isEqualTo("INV27000100");
        assertCounter("2027", 100L);
    }

    private void seedConfiguration(ResetPolicy policy, String period, long current, long start) {
        transactions.executeWithoutResult(status -> {
            var type = new DocumentType();
            type.setCode("INVOICE");
            type.setName("Invoice");
            type.setCreatedAt(JANUARY_2027);
            type.setUpdatedAt(JANUARY_2027);
            entityManager.persist(type);

            var configuration = new NumberingConfiguration();
            configuration.setDocumentType(type);
            configuration.setPrefix("INV");
            configuration.setResetPolicy(policy);
            configuration.setSequencePeriod(period);
            configuration.setCurrentSequence(current);
            configuration.setSequenceStart(start);
            configuration.setCreatedAt(JANUARY_2027);
            configuration.setUpdatedAt(JANUARY_2027);
            entityManager.persist(configuration);
        });
    }

    private List<String> allocateConcurrently(int count) throws Exception {
        var ready = new CountDownLatch(count);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(count)) {
            List<Future<String>> requests = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                requests.add(workers.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting for concurrent requests");
                    }
                    return service.generateNextNumber("INVOICE");
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<String> numbers = new ArrayList<>();
            for (var request : requests) {
                numbers.add(request.get(30, TimeUnit.SECONDS));
            }
            return numbers;
        } finally {
            start.countDown();
        }
    }

    private void assertCounter(String period, long current) {
        transactions.executeWithoutResult(status -> {
            var configuration = repository.findByDocumentTypeCode("INVOICE").orElseThrow();
            assertThat(configuration.getSequencePeriod()).isEqualTo(period);
            assertThat(configuration.getCurrentSequence()).isEqualTo(current);
        });
    }
}
