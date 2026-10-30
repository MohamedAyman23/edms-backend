package com.almanara.edms.document.numbering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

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
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.ClockConfig;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationRequest;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.type.DocumentTypeMapperImpl;
import com.almanara.edms.document.type.DocumentTypeRepository;
import com.almanara.edms.document.type.DocumentTypeService;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.support.LoopbackContainers;

/**
 * Spec 010 numbering history on a real PostgreSQL: counter races (T034), no reuse after soft deletion (T035) and the
 * issued-history guards on purge, document-type deletion and reassignment (T036). NEXT_SEQUENCE_SQL moves current_sequence without bumping the
 * entity version, and a JPA save writes every mapped column. A configuration loaded before a concurrent allocation
 * and saved after it would write the old counter back. Each test pauses a write between load and save (the same
 * statements as the service path named in it), allocates through the real NumberingService meanwhile, and asserts the
 * safe outcome. Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class NumberingCounterRacePostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, NumberingService.class,
            NumberingConfigurationMapperImpl.class, DocumentTypeService.class, DocumentTypeMapperImpl.class })
    static class TestConfig {

        @Bean
        AuditLogService auditLogService() {
            return mock(AuditLogService.class);
        }

        @Bean
        DocumentCodeGenerator documentCodeGenerator() {
            return mock(DocumentCodeGenerator.class);
        }
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues(
                        // like the dev/prod URLs: NEXT_SEQUENCE_SQL names its table without a schema
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl()
                                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms",
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.schemas=edms",
                        "spring.flyway.create-schemas=true",
                        "spring.flyway.locations=classpath:db/migration",
                        "spring.jpa.hibernate.ddl-auto=none",
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    @BeforeEach
    void schema() throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS edms");
        }
    }

    /** applyDocumentTypeNumbering / updateConfiguration: the guard saw no issued numbers, then the first is issued. */
    @Test
    void aSchemeChangeRacingTheFirstAllocationKeepsTheIssuedCounter() {
        runner().run(context -> {
            String prefix = "S" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
            UUID configId = newConfiguration(prefix, 0);

            String issued = raceWithAllocation(context, configId, prefix, config -> config.setSuffix("-B"));

            assertThat(issued).isEqualTo(prefix + "000001");
            assertThat(counter(configId)).as("counter after the racing save").isEqualTo(1);
        });
    }

    /**
     * deleteConfiguration (soft delete) while a document is numbered: the number already issued stays issued, and a
     * soft-deleted configuration then refuses further allocation (BR-012, 409), so nothing is ever reissued.
     */
    @Test
    void aSoftDeleteRacingAnAllocationDoesNotReissueTheNumber() {
        runner().run(context -> {
            String prefix = "D" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
            UUID configId = newConfiguration(prefix, 5);

            String issued = raceWithAllocation(context, configId, prefix, config -> config.setActive(false));

            assertThat(issued).isEqualTo(prefix + "000006");
            assertThatThrownBy(() -> numbering(context).generateNextNumber(prefix))
                    .isInstanceOf(com.almanara.edms.common.exception.ConflictException.class);
            assertThat(counter(configId)).as("counter is not advanced by the refused allocation").isEqualTo(6);
        });
    }

    /** updateConfiguration while the first number is being issued: the guard must see it (409), not the stale 0. */
    @Test
    void aConfigurationUpdateWaitsForAnInFlightAllocationAndThenRefusesTheChange() {
        runner().run(context -> {
            String prefix = "U" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
            UUID configId = newConfiguration(prefix, 0);
            NumberingConfigurationRequest change =
                    new NumberingConfigurationRequest(typeIdOf(configId), prefix, "-B", 1L, 6, "NEVER", null);

            assertChangeWaitsForAllocationAndIsRefused(context, prefix,
                    () -> numbering(context).updateConfiguration(configId, change));

            assertThat(suffix(configId)).isNull();
            assertThat(counter(configId)).isEqualTo(1);
        });
    }

    /** The document-type pass-through while the first number is being issued: same guard, same outcome. */
    @Test
    void aDocumentTypeNumberingChangeWaitsForAnInFlightAllocationAndThenRefusesIt() {
        runner().run(context -> {
            String prefix = "T" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
            UUID configId = newConfiguration(prefix, 0);
            DocumentType type = context.getBean(DocumentTypeRepository.class).findById(typeIdOf(configId))
                    .orElseThrow();

            assertChangeWaitsForAllocationAndIsRefused(context, prefix,
                    () -> numbering(context).applyDocumentTypeNumbering(type, null, "-B", null, null, null, null));

            assertThat(suffix(configId)).isNull();
            assertThat(counter(configId)).isEqualTo(1);
        });
    }

    /**
     * Spec 010 T035 requirement: no allocated number is reused. Numbers 1–4 issued, their documents and the
     * configuration soft-deleted: the counter stays at 4 and the next number is 5.
     */
    @Test
    void softDeletionNeverRewindsTheCounter() {
        runner().run(context -> {
            String prefix = "K" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
            UUID configId = newConfiguration(prefix, 0);
            NumberingService numbering = numbering(context);
            for (int i = 1; i <= 4; i++) {
                insertSoftDeletedDocument(typeIdOf(configId), numbering.generateNextNumber(prefix));
            }

            numbering.deleteConfiguration(configId);

            assertThat(column(configId, "is_active", Boolean.class)).isFalse();
            assertThat(counter(configId)).isEqualTo(4);
            // A soft-deleted configuration refuses allocation (BR-012): reactivate the row directly, so this only
            // checks that nothing was rewound.
            try (Connection c = connection(); PreparedStatement ps = c.prepareStatement(
                    "UPDATE edms.numbering_configurations SET is_active = true WHERE id = ?")) {
                ps.setObject(1, configId);
                ps.executeUpdate();
            }
            assertThat(numbering.generateNextNumber(prefix)).isEqualTo(prefix + "000005");
        });
    }

    // ----- T036: numbering history guards -----

    @Test
    void purgingAnIssuedConfigurationIsRefusedAndKeepsTheCounter() {
        runner().run(context -> {
            String prefix = uniqueCode("P");
            UUID configId = newConfiguration(prefix, 0);
            numbering(context).generateNextNumber(prefix);

            assertThatThrownBy(() -> numbering(context).purgeConfiguration(configId))
                    .isInstanceOf(IllegalStateException.class);

            assertThat(exists("numbering_configurations", configId)).isTrue();
            assertThat(counter(configId)).isEqualTo(1);
        });
    }

    /** A YEARLY restart at sequence_start 0 leaves current_sequence at 0; current_period still shows the issue. */
    @Test
    void purgingAPeriodSeriesThatIssuedNumberZeroIsRefused() {
        runner().run(context -> {
            String prefix = uniqueCode("Z");
            UUID configId = newConfiguration(prefix, 0, 0, "YEARLY");
            String issued = numbering(context).generateNextNumber(prefix);

            assertThat(issued).endsWith("000000");
            assertThat(counter(configId)).isZero();
            assertThatThrownBy(() -> numbering(context).purgeConfiguration(configId))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(exists("numbering_configurations", configId)).isTrue();
        });
    }

    @Test
    void purgingAnUnissuedConfigurationStillWorks() {
        runner().run(context -> {
            UUID configId = newConfiguration(uniqueCode("Q"), 0);

            numbering(context).purgeConfiguration(configId);

            assertThat(exists("numbering_configurations", configId)).isFalse();
        });
    }

    @Test
    void aSoftDeletedIssuedConfigurationStillBlocksDocumentTypeDeletionAndPurge() {
        runner().run(context -> {
            String prefix = uniqueCode("B");
            UUID configId = newConfiguration(prefix, 0);
            UUID typeId = typeIdOf(configId);
            numbering(context).generateNextNumber(prefix);
            numbering(context).deleteConfiguration(configId);
            DocumentTypeService types = context.getBean(DocumentTypeService.class);

            assertThatThrownBy(() -> types.delete(typeId)).isInstanceOf(IllegalStateException.class);
            execute("UPDATE edms.document_types SET is_active = false WHERE id = ?", typeId);
            assertThatThrownBy(() -> types.purge(typeId)).isInstanceOf(IllegalStateException.class);

            assertThat(exists("document_types", typeId)).isTrue();
            assertThat(exists("numbering_configurations", configId)).isTrue();
            assertThat(counter(configId)).isEqualTo(1);
        });
    }

    @Test
    void anUnissuedSoftDeletedConfigurationDoesNotBlockDocumentTypeDeletionOrPurge() {
        runner().run(context -> {
            UUID configId = newConfiguration(uniqueCode("N"), 0);
            UUID typeId = typeIdOf(configId);
            numbering(context).deleteConfiguration(configId);
            DocumentTypeService types = context.getBean(DocumentTypeService.class);

            types.delete(typeId);
            types.purge(typeId);

            assertThat(exists("document_types", typeId)).isFalse();
            assertThat(exists("numbering_configurations", configId)).isFalse();
        });
    }

    @Test
    void anIssuedConfigurationCannotMoveToAnotherDocumentType() {
        runner().run(context -> {
            String prefix = uniqueCode("M");
            UUID configId = newConfiguration(prefix, 0);
            UUID ownType = typeIdOf(configId);
            UUID otherType = newType(uniqueCode("O"));
            numbering(context).generateNextNumber(prefix);

            assertThatThrownBy(() -> numbering(context).updateConfiguration(configId,
                    new NumberingConfigurationRequest(otherType, prefix, null, 1L, 6, "NEVER", null)))
                    .isInstanceOf(IllegalStateException.class);

            assertThat(typeIdOf(configId)).isEqualTo(ownType);
            assertThat(counter(configId)).isEqualTo(1);
            assertThat(context.getBean(NumberingConfigurationRepository.class).existsByDocumentTypeId(otherType))
                    .isFalse();
        });
    }

    @Test
    void anUnissuedConfigurationCanStillMoveToAnotherDocumentType() {
        runner().run(context -> {
            String prefix = uniqueCode("V");
            UUID configId = newConfiguration(prefix, 0);
            UUID otherType = newType(uniqueCode("W"));

            numbering(context).updateConfiguration(configId,
                    new NumberingConfigurationRequest(otherType, prefix, null, 1L, 6, "NEVER", null));

            assertThat(typeIdOf(configId)).isEqualTo(otherType);
        });
    }

    /**
     * Issues the first number in a transaction that stays open, starts {@code change} meanwhile, and expects it to
     * wait for the allocation to commit (row lock) and then be refused because a number is now issued.
     */
    private static void assertChangeWaitsForAllocationAndIsRefused(ApplicationContext context, String typeCode,
            Runnable change) throws Exception {
        TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        CountDownLatch issued = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<String> allocation = executor.submit(() -> tx.execute(status -> {
                String number = numbering(context).generateNextNumber(typeCode);
                issued.countDown();
                await(release);
                return number;
            }));
            assertThat(issued.await(30, TimeUnit.SECONDS)).isTrue();

            Future<?> attempt = executor.submit(change);
            assertThatThrownBy(() -> attempt.get(1500, TimeUnit.MILLISECONDS))
                    .as("the change waits while the allocation holds the row")
                    .isInstanceOf(TimeoutException.class);

            release.countDown();
            assertThat(allocation.get(30, TimeUnit.SECONDS)).isEqualTo(typeCode + "000001");
            assertThatThrownBy(() -> attempt.get(30, TimeUnit.SECONDS))
                    .as("the change is refused once the number is issued")
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(IllegalStateException.class);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    /**
     * Loads the configuration in one transaction, issues a number through NumberingService in another (committed),
     * then applies {@code change} and saves in the first. Returns the number issued in between.
     */
    private static String raceWithAllocation(ApplicationContext context, UUID configId, String typeCode,
            Consumer<NumberingConfiguration> change) throws Exception {
        TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        NumberingConfigurationRepository configurations = context.getBean(NumberingConfigurationRepository.class);
        CountDownLatch loaded = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> write = executor.submit(() -> tx.executeWithoutResult(status -> {
                NumberingConfiguration config = configurations.findById(configId).orElseThrow();
                loaded.countDown();
                await(release);
                change.accept(config);
                configurations.saveAndFlush(config);
            }));
            assertThat(loaded.await(30, TimeUnit.SECONDS)).isTrue();

            String issued = numbering(context).generateNextNumber(typeCode);

            release.countDown();
            write.get(30, TimeUnit.SECONDS);
            return issued;
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private static NumberingService numbering(ApplicationContext context) {
        return context.getBean(NumberingService.class);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** A document type whose code equals the prefix, with a NEVER-reset configuration at the given counter. */
    private static UUID newConfiguration(String code, long current) throws SQLException {
        return newConfiguration(code, current, 1, "NEVER");
    }

    private static UUID newConfiguration(String code, long current, long start, String policy) throws SQLException {
        UUID typeId = newType(code);
        UUID id = UUID.randomUUID();
        try (Connection c = connection(); PreparedStatement ps = c.prepareStatement("""
                INSERT INTO edms.numbering_configurations
                    (id, document_type_id, prefix, sequence_start, current_sequence, padding, reset_policy)
                VALUES (?, ?, ?, ?, ?, 6, ?)""")) {
            ps.setObject(1, id);
            ps.setObject(2, typeId);
            ps.setString(3, code);
            ps.setLong(4, start);
            ps.setLong(5, current);
            ps.setString(6, policy);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID newType(String code) throws SQLException {
        UUID typeId = UUID.randomUUID();
        try (Connection c = connection(); PreparedStatement ps = c.prepareStatement(
                "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'Race')")) {
            ps.setObject(1, typeId);
            ps.setString(2, code);
            ps.executeUpdate();
        }
        return typeId;
    }

    private static void execute(String sql, UUID id) throws SQLException {
        try (Connection c = connection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, id);
            ps.executeUpdate();
        }
    }

    private static boolean exists(String table, UUID id) throws SQLException {
        try (Connection c = connection(); PreparedStatement ps = c.prepareStatement(
                "SELECT count(*) FROM edms." + table + " WHERE id = ?")) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1) > 0;
            }
        }
    }

    private static String uniqueCode(String letter) {
        return letter + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
    }

    private static void insertSoftDeletedDocument(UUID typeId, String documentNumber) throws SQLException {
        try (Connection c = connection(); PreparedStatement ps = c.prepareStatement("""
                INSERT INTO edms.generated_documents
                    (id, document_number, document_type_id, status, file_name, storage_key, is_active)
                VALUES (?, ?, ?, 'DRAFT', 'f.pdf', 'k', false)""")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setString(2, documentNumber);
            ps.setObject(3, typeId);
            ps.executeUpdate();
        }
    }

    private static long counter(UUID configId) throws SQLException {
        return column(configId, "current_sequence", Long.class);
    }

    private static String suffix(UUID configId) throws SQLException {
        return column(configId, "suffix", String.class);
    }

    private static UUID typeIdOf(UUID configId) throws SQLException {
        return column(configId, "document_type_id", UUID.class);
    }

    private static <T> T column(UUID configId, String column, Class<T> type) throws SQLException {
        try (Connection c = connection(); PreparedStatement ps = c.prepareStatement(
                "SELECT " + column + " FROM edms.numbering_configurations WHERE id = ?")) {
            ps.setObject(1, configId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, type);
            }
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
