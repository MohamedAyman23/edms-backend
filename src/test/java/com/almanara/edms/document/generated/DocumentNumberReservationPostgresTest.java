package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.ClockConfig;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.DuplicateResourceException;
import com.almanara.edms.common.exception.UniqueIndexViolations;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.numbering.NumberingConfigurationMapperImpl;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.numbering.dto.NumberingConfigurationRequest;
import com.almanara.edms.document.type.DocumentTypeMapperImpl;
import com.almanara.edms.document.type.DocumentTypeService;
import com.almanara.edms.document.type.dto.DocumentTypeRequest;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.support.V1ChainPostgres;

/**
 * Spec 015 on a real PostgreSQL, through the real {@link GeneratedDocumentService#create}: a manual number is
 * registered (reserved) by its document, automatic allocation skips registered numbers, duplicates are refused
 * predictably (409) also under concurrency, rollbacks leave no gap or stuck series, a format change keeps every
 * registered number, and the document-type update vs allocation race (AC-10a) ends without a deadlock. A disposable,
 * loopback-bound container migrated through V34 only. Skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class DocumentNumberReservationPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");

    private static AnnotationConfigApplicationContext ctx;
    private static ExecutorService pool;

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, GeneratedDocumentService.class,
            GeneratedDocumentMapperImpl.class, NumberingService.class, NumberingConfigurationMapperImpl.class,
            DocumentTypeService.class, DocumentTypeMapperImpl.class })
    static class TestConfig {

        @Bean
        FileStorageService fileStorageService() {
            return mock(FileStorageService.class);
        }

        @Bean
        AuditLogService auditLogService() {
            return mock(AuditLogService.class);
        }

        @Bean
        DocumentDataResolver documentDataResolver() {
            return mock(DocumentDataResolver.class);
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
        List<String> properties = new ArrayList<>(V1ChainPostgres.properties(POSTGRES));
        properties.addAll(List.of(
                // a hang guard only, far above any expected wait: a lock timeout fails the test (AC-10, D15-13)
                "spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'",
                "spring.datasource.hikari.maximum-pool-size=30"));
        TestPropertyValues.of(properties.toArray(String[]::new)).applyTo(ctx);
        ctx.register(TestConfig.class);
        ctx.register(Configurations.getClasses(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class)));
        ctx.refresh();
        // fresh database: V1-V32 and V34, no version 33 (parked ledger), no ledger tables
        V1ChainPostgres.assertAtTarget(ctx.getBean(DataSource.class));
    }

    @AfterAll
    static void stop() {
        if (pool != null) {
            pool.shutdownNow();
        }
        if (ctx != null) {
            ctx.close();
        }
    }

    // ==================== manual reservation and skipping ====================

    /** The owner's example: the sequence is at 41, 45 is entered manually; automatic numbers go 42, 43, 44, 46. */
    @Test
    void aManualNumberAheadOfTheSequenceIsReservedAndSkipped() throws Exception {
        Fx fx = seed("DASHED", "MONTHLY", 4, 41, month());
        String manual = fx.code + "-" + yyyymm() + "-0045";

        assertThat(create(fx.type, manual)).isEqualTo(manual);
        assertThat(counter(fx)).as("a manual number does not move the counter").isEqualTo(41);

        List<String> automatic = List.of(create(fx.type, null), create(fx.type, null), create(fx.type, null),
                create(fx.type, null));
        assertThat(automatic).containsExactly(number(fx, 42), number(fx, 43), number(fx, 44), number(fx, 46));
        assertThat(counter(fx)).isEqualTo(46);
    }

    @Test
    void aManualNumberAlreadyUsedIsRefusedWith409() throws Exception {
        Fx fx = seed("DASHED", "MONTHLY", 5, 0, null);
        String issued = create(fx.type, null);

        assertThatThrownBy(() -> create(fx.type, issued)).isInstanceOf(DuplicateResourceException.class);
        assertThatThrownBy(() -> create(fx.type, " " + issued + " ")).as("trimmed before the check")
                .isInstanceOf(DuplicateResourceException.class);
        assertThat(documents(issued)).isEqualTo(1);
    }

    @Test
    void aManualNumberNotProducibleByTheTypesConfigurationIsRefusedWith400() throws Exception {
        Fx fx = seed("DASHED", "MONTHLY", 5, 0, null);

        assertThatThrownBy(() -> create(fx.type, fx.code + "-202613-00001")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> create(fx.type, "OTHER-1")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> create(fx.type, "bad number")).isInstanceOf(BadRequestException.class);
        assertThat(documentsOfType(fx.type)).isZero();
    }

    @Test
    void aCompactSeriesKeepsItsExactNumbersAndSkipsAReservedOne() throws Exception {
        Fx fx = seed("COMPACT", "NEVER", 6, 0, null);
        assertThat(create(fx.type, fx.code + "000002")).isEqualTo(fx.code + "000002");

        assertThat(List.of(create(fx.type, null), create(fx.type, null)))
                .containsExactly(fx.code + "000001", fx.code + "000003");
    }

    // ==================== rollback and recovery ====================

    @Test
    void aRolledBackCreateReturnsItsNumberAndItsSkips() throws Exception {
        Fx fx = seed("DASHED", "NEVER", 5, 41, null);
        create(fx.type, fx.code + "-00042");
        TransactionTemplate tx = tx();

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            assertThat(createInTransaction(fx.type, null)).isEqualTo(fx.code + "-00043"); // skipped 42
            throw new IllegalStateException("roll back");
        })).hasMessage("roll back");

        assertThat(counter(fx)).as("the skip and the allocation are rolled back").isEqualTo(41);
        assertThat(create(fx.type, null)).as("no gap, no stuck series").isEqualTo(fx.code + "-00043");
    }

    // ==================== concurrency ====================

    @Test
    void concurrentAutomaticAllocationsAreDistinctAndGapFreeAroundAReservedNumber() throws Exception {
        Fx fx = seed("DASHED", "NEVER", 5, 0, null);
        create(fx.type, fx.code + "-00010");
        int callers = 20;
        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            tasks.add(() -> create(fx.type, null));
        }
        Set<String> issued = new TreeSet<>();
        for (Future<String> f : pool.invokeAll(tasks)) {
            issued.add(f.get(60, TimeUnit.SECONDS));
        }
        Set<String> expected = new TreeSet<>();
        for (int i = 1; i <= callers + 1; i++) {
            if (i != 10) {
                expected.add(fx.code + "-" + String.format("%05d", i));
            }
        }
        assertThat(issued).isEqualTo(expected);
    }

    /** Same manual number, same type: the configuration row lock serializes the checks; exactly one wins (409). */
    @Test
    void concurrentManualSubmissionsOfOneNumberRegisterItOnce() throws Exception {
        Fx fx = seed("DASHED", "NEVER", 5, 0, null);
        String manual = fx.code + "-00007";
        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> create(fx.type, manual));
        }
        int won = 0;
        for (Future<String> f : pool.invokeAll(tasks)) {
            try {
                f.get(60, TimeUnit.SECONDS);
                won++;
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(DuplicateResourceException.class);
            }
        }
        assertThat(won).isEqualTo(1);
        assertThat(documents(manual)).isEqualTo(1);
    }

    /**
     * Without a configuration nothing is locked: the unique document number decides, and the loser's violation is the
     * recognized document-number conflict the handler answers with 409.
     */
    @Test
    void aManualNumberRaceWithoutConfigurationIsARecognizedUniqueConflict() throws Exception {
        Fx fx = seed("DASHED", "NEVER", 5, 0, null);
        UUID freeType = seedTypeWithoutConfiguration();
        String manual = "FREE-" + fx.code;
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<String> first = pool.submit(() -> tx().execute(status -> {
            String number = createInTransaction(freeType, manual);
            inserted.countDown();
            await(release);
            return number;
        }));
        assertThat(inserted.await(30, TimeUnit.SECONDS)).isTrue();
        Future<String> second = pool.submit(() -> create(freeType, manual));
        Thread.sleep(700);
        assertThat(second.isDone()).as("waits on the first insert's unique index entry").isFalse();
        release.countDown();

        assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(manual);
        assertThatThrownBy(() -> second.get(30, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .cause().isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(e -> assertThat(UniqueIndexViolations.violatesAnyOf(e,
                        UniqueIndexViolations.DOCUMENT_NUMBER_INDEXES)).isTrue());
        assertThat(documents(manual)).isEqualTo(1);
    }

    /** Automatic first, holding the row: the manual number it is about to issue is then refused (409). */
    @Test
    void manualWaitsForAnInFlightAllocationOfTheSameNumberAndIsRefused() throws Exception {
        Fx fx = seed("DASHED", "NEVER", 5, 41, null);
        String contested = fx.code + "-00042";
        Holder automatic = hold(() -> createInTransaction(fx.type, null));

        Future<String> manual = pool.submit(() -> create(fx.type, contested));
        Thread.sleep(700);
        assertThat(manual.isDone()).as("the manual check waits for the configuration row").isFalse();
        automatic.release();

        assertThat(automatic.result()).isEqualTo(contested);
        assertThatThrownBy(() -> manual.get(30, TimeUnit.SECONDS)).cause()
                .isInstanceOf(DuplicateResourceException.class);
    }

    /** Manual first, holding the row: the waiting allocation sees the registered number and skips it. */
    @Test
    void anAllocationWaitsForAnInFlightManualNumberAndSkipsIt() throws Exception {
        Fx fx = seed("DASHED", "NEVER", 5, 41, null);
        String contested = fx.code + "-00042";
        Holder manual = hold(() -> createInTransaction(fx.type, contested));

        Future<String> automatic = pool.submit(() -> create(fx.type, null));
        Thread.sleep(700);
        assertThat(automatic.isDone()).as("the allocation waits for the configuration row").isFalse();
        manual.release();

        assertThat(manual.result()).isEqualTo(contested);
        assertThat(automatic.get(30, TimeUnit.SECONDS)).isEqualTo(fx.code + "-00043");
    }

    /** A manual number matching another type's series locks that series too (FR-N11c), so it is skipped there. */
    @Test
    void aManualNumberOfAnotherSeriesShapeIsSkippedByThatSeries() throws Exception {
        Fx series = seed("DASHED", "NEVER", 5, 0, null);
        UUID freeType = seedTypeWithoutConfiguration();
        Holder manual = hold(() -> createInTransaction(freeType, series.code + "-00001"));

        Future<String> automatic = pool.submit(() -> create(series.type, null));
        Thread.sleep(700);
        assertThat(automatic.isDone()).as("the other series' row is locked by the manual check").isFalse();
        manual.release();

        assertThat(automatic.get(30, TimeUnit.SECONDS)).isEqualTo(series.code + "-00002");
    }

    // ==================== format changes ====================

    /** An unissued series may switch to DASHED; numbers registered in the new format are skipped, not reused. */
    @Test
    void aFormatChangeKeepsRegisteredNumbersAndSkipsThem() throws Exception {
        Fx fx = seed("COMPACT", "MONTHLY", 5, 0, null);
        UUID freeType = seedTypeWithoutConfiguration();
        create(freeType, fx.code + "-" + yyyymm() + "-00001");
        NumberingService numbering = ctx.getBean(NumberingService.class);

        numbering.updateConfiguration(fx.config,
                new NumberingConfigurationRequest(fx.type, fx.code, null, 1L, 5, "MONTHLY", "DASHED"));

        assertThat(create(fx.type, null)).isEqualTo(fx.code + "-" + yyyymm() + "-00002");
        assertThatThrownBy(() -> numbering.updateConfiguration(fx.config,
                new NumberingConfigurationRequest(fx.type, fx.code, null, 1L, 5, "MONTHLY", "COMPACT")))
                .as("the series is now issued").isInstanceOf(ConflictException.class);
    }

    /** FR-N10b: overlapping scheme writes serialize on the scheme lock; the second sees the first and is refused. */
    @Test
    void overlappingSchemeWritesSerializeAndTheSecondIsRefused() throws Exception {
        UUID a = seedTypeWithoutConfiguration();
        UUID b = seedTypeWithoutConfiguration();
        String code = "W" + UUID.randomUUID().toString().substring(0, 6).toUpperCase().replace('-', '0');
        NumberingService numbering = ctx.getBean(NumberingService.class);
        Holder first = hold(() -> numbering.createConfiguration(
                new NumberingConfigurationRequest(a, code, null, 1L, 5, "MONTHLY", "DASHED")).prefix());

        Future<?> second = pool.submit(() -> numbering.createConfiguration(
                new NumberingConfigurationRequest(b, code + "-" + yyyymm() + "-", null, 1L, 5, "NEVER", "COMPACT")));
        Thread.sleep(700);
        assertThat(second.isDone()).as("waits for the scheme lock").isFalse();
        first.release();

        assertThat(first.result()).isEqualTo(code);
        assertThatThrownBy(() -> second.get(30, TimeUnit.SECONDS)).cause().isInstanceOf(ConflictException.class)
                .hasMessageContaining("overlaps");
    }

    // ==================== AC-10a: document-type update vs allocation ====================

    /**
     * The allocation holds the configuration row and has not inserted its document yet; the document-type update
     * (new code, numbering fields equal to the stored ones) must not write its document_types row before it gets the
     * configuration row lock, or the document insert (KEY SHARE on that row) would deadlock with it.
     */
    @Test
    void aDocumentTypeUpdateWaitingBehindAnAllocationDoesNotDeadlock() throws Exception {
        Fx fx = seed("DASHED", "NEVER", 5, 0, null);
        CountDownLatch allocated = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<String> allocation = pool.submit(() -> tx().execute(status -> {
            String number = ctx.getBean(NumberingService.class).generateNextNumber(fx.code);
            allocated.countDown();
            await(release);
            // the document insert of GeneratedDocumentService.create, after the allocation (KEY SHARE on the type)
            new JdbcTemplate(ctx.getBean(DataSource.class)).update("INSERT INTO generated_documents "
                    + "(id, document_number, document_type_id, status, file_name, storage_key) "
                    + "VALUES (?, ?, ?, 'DRAFT', 'f.xlsx', 'k')", UUID.randomUUID(), number, fx.type);
            return number;
        }));
        assertThat(allocated.await(30, TimeUnit.SECONDS)).isTrue();

        Future<?> update = pool.submit(() -> ctx.getBean(DocumentTypeService.class).update(fx.type,
                new DocumentTypeRequest(fx.code + "X", "Reserved", null, fx.code, null, 5, 1L, "NEVER", null,
                        "DASHED")));
        Thread.sleep(700);
        assertThat(update.isDone()).as("the update waits for the configuration row").isFalse();
        release.countDown();

        assertThat(allocation.get(30, TimeUnit.SECONDS)).isEqualTo(fx.code + "-00001");
        update.get(30, TimeUnit.SECONDS); // no 40P01, no 55P03, no 409
        assertThat(single("SELECT code FROM edms.document_types WHERE id = ?", fx.type)).isEqualTo(fx.code + "X");
        assertThat(counter(fx)).isEqualTo(1);
    }

    @Test
    void anAllocationWaitingBehindADocumentTypeUpdateDoesNotDeadlock() throws Exception {
        Fx fx = seed("DASHED", "NEVER", 5, 0, null);
        Holder update = hold(() -> {
            ctx.getBean(DocumentTypeService.class).update(fx.type, new DocumentTypeRequest(fx.code + "Y", "Reserved",
                    null, fx.code, null, 5, 1L, "NEVER", null, "DASHED"));
            return "updated";
        });

        Future<String> allocation = pool.submit(() -> create(fx.type, null));
        Thread.sleep(700);
        assertThat(allocation.isDone()).as("the allocation waits for the configuration row").isFalse();
        update.release();

        assertThat(update.result()).isEqualTo("updated");
        assertThat(allocation.get(30, TimeUnit.SECONDS)).isEqualTo(fx.code + "-00001");
    }

    // ==================== S-1: a configuration moved to a type whose code changes concurrently ====================

    @Test
    void movingAConfigurationRacingACodeChangeOfItsNewTypeEndsWithoutDeadlockEitherWay() throws Exception {
        for (boolean moveFirst : new boolean[] { true, false }) {
            Fx fx = seed("DASHED", "NEVER", 5, 0, null);
            UUID target = seedTypeWithoutConfiguration();
            String targetCode = single("SELECT code FROM edms.document_types WHERE id = ?", target);
            Callable<String> move = () -> {
                ctx.getBean(NumberingService.class).updateConfiguration(fx.config,
                        new NumberingConfigurationRequest(target, fx.code, null, 1L, 5, "NEVER", "DASHED"));
                flush(); // the configuration row now references the target: KEY SHARE on its document_types row
                return "moved";
            };
            Callable<String> rename = () -> {
                ctx.getBean(DocumentTypeService.class).update(target,
                        new DocumentTypeRequest(targetCode + "Z", "Reserved", null, null, null, null, null, null,
                                null));
                flush(); // the code change: FOR UPDATE on the target's document_types row
                return "renamed";
            };
            Holder first = hold(moveFirst ? move : rename);
            Future<String> second = pool.submit(() -> tx().execute(status -> call(moveFirst ? rename : move)));
            Thread.sleep(700);
            assertThat(second.isDone()).as("the second waits on the target's document_types row").isFalse();
            first.release();

            assertThat(first.result()).isEqualTo(moveFirst ? "moved" : "renamed");
            assertThat(second.get(30, TimeUnit.SECONDS)).isEqualTo(moveFirst ? "renamed" : "moved");
            assertThat(single("SELECT document_type_id FROM edms.numbering_configurations WHERE id = ?", fx.config))
                    .isEqualTo(target.toString());
            assertThat(single("SELECT code FROM edms.document_types WHERE id = ?", target)).isEqualTo(targetCode + "Z");
        }
    }

    private static void flush() {
        ctx.getBean(com.almanara.edms.document.numbering.NumberingConfigurationRepository.class).flush();
    }

    private static String call(Callable<String> work) {
        try {
            return work.call();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ==================== helpers ====================

    private record Fx(UUID type, String code, UUID config) {
    }

    /** Work held open in its own transaction until {@link #release()}; {@link #result()} waits for the commit. */
    private record Holder(Future<String> future, CountDownLatch gate) {
        void release() {
            gate.countDown();
        }

        String result() throws Exception {
            return future.get(30, TimeUnit.SECONDS);
        }
    }

    private static Holder hold(Callable<String> work) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<String> future = pool.submit(() -> tx().execute(status -> {
            String result;
            try {
                result = work.call();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            } finally {
                done.countDown();
            }
            await(release);
            return result;
        }));
        assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(future.isDone()).as("the held work succeeded and waits for release").isFalse();
        return new Holder(future, release);
    }

    private static TransactionTemplate tx() {
        return new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
    }

    private static String create(UUID type, String number) {
        return createInTransaction(type, number);
    }

    private static String createInTransaction(UUID type, String number) {
        return ctx.getBean(GeneratedDocumentService.class).create(new GeneratedDocumentRequest(number, type, null,
                null, null, null, null, "EXCEL", null, null)).documentNumber();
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

    private static String month() {
        return LocalDate.now(CAIRO).format(DateTimeFormatter.ofPattern("yyyy-MM"));
    }

    private static String yyyymm() {
        return LocalDate.now(CAIRO).format(DateTimeFormatter.ofPattern("yyyyMM"));
    }

    private static String number(Fx fx, int sequence) {
        return fx.code + "-" + yyyymm() + "-" + String.format("%04d", sequence);
    }

    /** A document type with a published EXCEL template and a numbering configuration whose prefix is the code. */
    private static Fx seed(String format, String policy, int padding, long current, String period) throws SQLException {
        UUID type = seedTypeWithoutConfiguration();
        String code = single("SELECT code FROM edms.document_types WHERE id = ?", type);
        UUID config = UUID.randomUUID();
        try (Connection c = raw(); PreparedStatement ps = c.prepareStatement("""
                INSERT INTO edms.numbering_configurations (id, document_type_id, prefix, sequence_start,
                    current_sequence, padding, reset_policy, number_format, current_period)
                VALUES (?, ?, ?, 1, ?, ?, ?, ?, ?)""")) {
            ps.setObject(1, config);
            ps.setObject(2, type);
            ps.setString(3, code);
            ps.setLong(4, current);
            ps.setInt(5, padding);
            ps.setString(6, policy);
            ps.setString(7, format);
            ps.setString(8, period);
            ps.executeUpdate();
        }
        return new Fx(type, code, config);
    }

    /** A document type (code: upper-case letters and digits, a valid DASHED code) with a published EXCEL template. */
    private static UUID seedTypeWithoutConfiguration() throws SQLException {
        UUID type = UUID.randomUUID();
        UUID template = UUID.randomUUID();
        String code = "R" + type.toString().replace("-", "").substring(0, 7).toUpperCase();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'Reserved')", type, code);
            update(c, "INSERT INTO edms.templates (id, document_type_id, name, format) VALUES (?, ?, 'T', 'EXCEL')",
                    template, type);
            update(c, """
                    INSERT INTO edms.template_versions (id, template_id, version_number, status, source_type)
                    VALUES (?, ?, 1, 'PUBLISHED', 'UPLOADED_EXCEL')""", UUID.randomUUID(), template);
        }
        return type;
    }

    private static void update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            ps.executeUpdate();
        }
    }

    private static long counter(Fx fx) throws SQLException {
        return Long.parseLong(single("SELECT current_sequence FROM edms.numbering_configurations WHERE id = ?",
                fx.config));
    }

    private static long documents(String number) throws SQLException {
        return Long.parseLong(single("SELECT count(*) FROM edms.generated_documents WHERE document_number = ?",
                number));
    }

    private static long documentsOfType(UUID type) throws SQLException {
        return Long.parseLong(single("SELECT count(*) FROM edms.generated_documents WHERE document_type_id = ?",
                type));
    }

    private static String single(String sql, Object param) throws SQLException {
        try (Connection c = raw(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    private static Connection raw() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
