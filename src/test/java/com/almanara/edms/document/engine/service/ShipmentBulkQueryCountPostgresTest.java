package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.ClockConfig;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.common.DocumentCodeGenerator;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.generated.GeneratedDocumentMapperImpl;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.numbering.NumberingConfigurationMapperImpl;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionMapperImpl;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.type.DocumentTypeReadiness;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.shipment.dto.BulkItemOutcome;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkGenerationResponse;
import com.almanara.edms.shipment.dto.ShipmentBulkItemRequest;
import com.almanara.edms.shipment.dto.ShipmentBulkItemResult;
import com.almanara.edms.shipment.service.ShipmentCustomValuesService;
import com.almanara.edms.shipment.service.ShipmentDocumentSelectionService;
import com.almanara.edms.support.V1ChainPostgres;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 S-10 (AC11, PERF query shape): the number of statements a bulk request issues, against a real PostgreSQL.
 * For N = 1, 5, 10 and 50 items on a fresh shipment each, the shipment-derived table reads must not depend on N
 * (the shipment tables are resolved once per batch), and the total statement count must grow linearly with a constant
 * per-item cost. No absolute threshold is asserted (DEC-08): only equalities between the runs; every observed number is
 * in the assertion messages and in one printed summary line.
 *
 * <p>
 * How statements are captured, and the limits:
 * <ul>
 * <li>A Hibernate {@link StatementInspector} ({@link RecordingInspector}) records every SQL string Hibernate prepares
 * on the thread that runs the measured request, inside or outside a transaction, into a static thread-safe list. The
 * outbox fast path publishes on its own threads after each commit (AUD-27); those statements are not part of the
 * request and are not counted (they would otherwise land in whichever measurement happens to be running). Statements that do not go through Hibernate are not
 * seen: <b>JdbcTemplate statements are not captured</b> (nor is the test's own raw JDBC seeding and probing, nor Flyway).
 * If production code issues JDBC outside Hibernate, it is outside these counts. Hibernate statistics are on as well; the
 * statement count they report is printed as a cross-check and is not asserted (it is global, so it also includes the
 * outbox fast-path threads and is not deterministic).</li>
 * <li>Shipment-derived reads (a): statements whose primary table (the first {@code FROM}) is one of the tables
 * {@code DocumentDataResolver.shipmentSources} reads, excluding row-lock statements ({@code FOR UPDATE} /
 * {@code FOR NO KEY UPDATE}: the per-item shipment lock is a lock, not a table resolution read). A looser count of
 * every statement mentioning one of those tables (joins included) is printed for the evidence row only.</li>
 * <li>The resolver, the fetcher, the orchestrator, the executor, numbering, documents, outbox and all repositories are
 * real; file storage, the engine, signatures, RabbitMQ and the data-access guard are mocks. Items carry no selections.
 * The executor's work after the request (the asynchronous generation) is not part of the request and is not run.</li>
 * <li>Flyway runs the V1 chain to V32 ({@link V1ChainPostgres}). The company row, if any, is whatever the migrations
 * seed; the test adds none.</li>
 * </ul>
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentBulkQueryCountPostgresTest {

    private static final String USER = "tester";
    private static final int[] SIZES = { 1, 5, 10, 50 };

    /** The tables {@code DocumentDataResolver.shipmentSources} reads (Port serves the loading and discharge aliases). */
    private static final Set<String> SHIPMENT_TABLES = Set.of("shipments", "containers", "customers", "consignees",
            "notify_parties", "ports", "incoterms", "shipping_terms", "shipping_lines", "freight_forwarders",
            "companies");

    private static final Pattern PRIMARY_TABLE = Pattern.compile("(?is)\\bfrom\\s+(?:edms\\.)?\"?(\\w+)");
    private static final Pattern LOCK = Pattern.compile("(?is)\\bfor\\s+(?:no\\s+key\\s+)?update\\b");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    /** Every SQL string Hibernate prepared, in order. Written by the inspector, read by the test thread. */
    private static final List<String> STATEMENTS = new CopyOnWriteArrayList<>();
    /** The thread whose statements are recorded: the one running the measured request. */
    private static volatile Thread measuring;

    private static AnnotationConfigApplicationContext ctx;
    private static final List<UUID> TYPES = new ArrayList<>();
    /** The next unused type: every run gets fresh types, so each item has the same (first-use) cost in every run. */
    private static int nextType;

    /** Instantiated by Hibernate from the property below; it needs a public no-argument constructor. */
    public static class RecordingInspector implements StatementInspector {

        @Override
        public String inspect(String sql) {
            if (Thread.currentThread() == measuring) {
                STATEMENTS.add(sql);
            }
            return sql;
        }
    }

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, ClockConfig.class, GeneratedDocumentService.class,
            GeneratedDocumentMapperImpl.class, NumberingService.class, NumberingConfigurationMapperImpl.class,
            DocumentSelectionService.class, DocumentSelectionMapperImpl.class, DocumentTypeReadiness.class,
            ShipmentBulkItemExecutor.class, BulkTransactionRunner.class, OutboxMessagePublisher.class,
            AuditLogService.class, ShipmentCustomValuesService.class, ShipmentBulkGenerationService.class,
            DataFetcherService.class, DocumentDataResolver.class })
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
    static void start() throws SQLException {
        ctx = new AnnotationConfigApplicationContext();
        List<String> properties = new ArrayList<>(V1ChainPostgres.properties(POSTGRES));
        properties.add("spring.jpa.properties.hibernate.generate_statistics=true");
        properties.add("spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + RecordingInspector.class.getName());
        properties.add("app.outbox.confirm-timeout-ms=50");
        TestPropertyValues.of(properties.toArray(String[]::new)).applyTo(ctx);
        // user configuration first, auto-configurations after it (the order ApplicationContextRunner uses)
        ctx.register(TestConfig.class);
        ctx.register(Configurations.getClasses(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class)));
        ctx.refresh();
        V1ChainPostgres.assertAtTarget(ctx.getBean(DataSource.class));
        // the warm-up (1) and the measured sizes (1, 5, 10, 50), each on types no earlier run used
        for (int i = 0; i < 1 + 1 + 5 + 10 + 50; i++) {
            TYPES.add(seedReadyType());
        }
    }

    @AfterAll
    static void stop() {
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

    // ------------------------------------------------------------------ the measurement

    private record Measure(int items, int shipmentReads, int mentioningShipmentTables, int total, long hibernateStatements) {
    }

    @Test
    void shipmentTableReadsDoNotGrowWithTheItemCountAndTotalStatementsGrowLinearly() throws Exception {
        // a warm-up on its own shipment, so that one-time work (first use of a repository, a first prepare) is not
        // charged to the first measured run
        run(seedShipment(), 1);

        Map<Integer, Measure> byN = new LinkedHashMap<>();
        for (int n : SIZES) {
            byN.put(n, run(seedShipment(), n));
        }
        Measure m1 = byN.get(1);
        Measure m5 = byN.get(5);
        Measure m10 = byN.get(10);
        Measure m50 = byN.get(50);

        String summary = summary(byN);
        System.out.println(summary);

        // (a) the shipment-derived reads do not depend on N
        assertThat(m1.shipmentReads()).as("shipment-table reads must be present at all. " + summary).isPositive();
        assertThat(List.of(m5.shipmentReads(), m10.shipmentReads(), m50.shipmentReads()))
                .as("shipment-table reads for N=5,10,50 must equal N=1 (" + m1.shipmentReads() + "). " + summary)
                .containsOnly(m1.shipmentReads());

        // (b) a constant per-item cost: the cost per item between consecutive sizes is the same, by cross-multiplication
        // so that no rounding hides a difference. (5-1)=4 items, (10-5)=5 items, (50-10)=40 items.
        int d1 = m5.total() - m1.total();
        int d2 = m10.total() - m5.total();
        int d3 = m50.total() - m10.total();
        assertThat(d1).as("statements added by items 2..5. " + summary).isPositive();
        assertThat(d2 * 4).as("per-item cost (10-5)/5 must equal (5-1)/4: " + d2 + "/5 vs " + d1 + "/4. " + summary)
                .isEqualTo(d1 * 5);
        assertThat(d3 * 5).as("per-item cost (50-10)/40 must equal (10-5)/5: " + d3 + "/40 vs " + d2 + "/5. " + summary)
                .isEqualTo(d2 * 40);
        assertThat(d1 % 4).as("per-item cost must be a whole number of statements: " + d1 + "/4. " + summary).isZero();
    }

    private Measure run(UUID shipment, int items) {
        long before = ctx.getBean(SessionFactory.class).getStatistics().getPrepareStatementCount();
        STATEMENTS.clear();
        measuring = Thread.currentThread();
        ShipmentBulkGenerationResponse response;
        try {
            response = generate(shipment, items);
        } finally {
            measuring = null;
        }
        List<String> recorded = new ArrayList<>(STATEMENTS);
        long hibernate = ctx.getBean(SessionFactory.class).getStatistics().getPrepareStatementCount() - before;

        assertThat(response.items()).as("N=" + items + ": every item must be queued, or the count measures a rejection")
                .hasSize(items);
        assertThat(response.items()).extracting(ShipmentBulkItemResult::outcome).containsOnly(BulkItemOutcome.QUEUED);

        int reads = 0;
        int mentioning = 0;
        for (String sql : recorded) {
            if (isShipmentRead(sql)) {
                reads++;
            }
            if (mentionsShipmentTable(sql)) {
                mentioning++;
            }
        }
        return new Measure(items, reads, mentioning, recorded.size(), hibernate);
    }

    private static boolean isShipmentRead(String sql) {
        if (LOCK.matcher(sql).find()) {
            return false;
        }
        Matcher primary = PRIMARY_TABLE.matcher(sql);
        return primary.find() && SHIPMENT_TABLES.contains(primary.group(1).toLowerCase());
    }

    private static boolean mentionsShipmentTable(String sql) {
        for (String table : SHIPMENT_TABLES) {
            if (Pattern.compile("(?is)\\b(?:from|join)\\s+(?:edms\\.)?\"?" + table + "\\b").matcher(sql).find()) {
                return true;
            }
        }
        return false;
    }

    private static String summary(Map<Integer, Measure> byN) {
        StringBuilder out = new StringBuilder("S-10 query count (inspector statements; N: shipmentReads/mentioning/total/hibernateStats):");
        for (Measure m : byN.values()) {
            out.append(' ').append(m.items()).append(": ").append(m.shipmentReads()).append('/')
                    .append(m.mentioningShipmentTables()).append('/').append(m.total()).append('/')
                    .append(m.hibernateStatements()).append(';');
        }
        Measure m1 = byN.get(1);
        Measure m5 = byN.get(5);
        Measure m10 = byN.get(10);
        Measure m50 = byN.get(50);
        out.append(" increments: (5-1)=").append(m5.total() - m1.total()).append(" over 4, (10-5)=")
                .append(m10.total() - m5.total()).append(" over 5, (50-10)=").append(m50.total() - m10.total())
                .append(" over 40.");
        return out.toString();
    }

    // ------------------------------------------------------------------ fixtures

    private static ShipmentBulkGenerationResponse generate(UUID shipment, int items) {
        List<ShipmentBulkItemRequest> list = new ArrayList<>();
        for (int i = 0; i < items; i++) {
            list.add(new ShipmentBulkItemRequest(TYPES.get(nextType++), null, null, null, null, null));
        }
        return ctx.getBean(ShipmentBulkGenerationService.class).generate(shipment,
                new ShipmentBulkGenerationRequest(list));
    }

    /** A shipment with every master-data reference the resolver reads, and two containers. */
    private static UUID seedShipment() throws SQLException {
        UUID customer = UUID.randomUUID();
        UUID consignee = UUID.randomUUID();
        UUID notify = UUID.randomUUID();
        UUID loading = UUID.randomUUID();
        UUID discharge = UUID.randomUUID();
        UUID incoterm = UUID.randomUUID();
        UUID term = UUID.randomUUID();
        UUID line = UUID.randomUUID();
        UUID forwarder = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'S10')", customer,
                    "C" + customer.toString().substring(0, 8));
            update(c, "INSERT INTO edms.consignees (id, consignee_name) VALUES (?, 'S10')", consignee);
            update(c, "INSERT INTO edms.notify_parties (id, notify_party_name) VALUES (?, 'S10')", notify);
            update(c, "INSERT INTO edms.ports (id, name, unlocode, port_type) VALUES (?, 'S10 load', ?, 'SEA')", loading,
                    "L" + loading.toString().substring(0, 8));
            update(c, "INSERT INTO edms.ports (id, name, unlocode, port_type) VALUES (?, 'S10 disch', ?, 'SEA')",
                    discharge, "D" + discharge.toString().substring(0, 8));
            update(c, "INSERT INTO edms.incoterms (id, code, name) VALUES (?, ?, 'S10')", incoterm,
                    "T" + incoterm.toString().substring(0, 4).toUpperCase());
            update(c, "INSERT INTO edms.shipping_terms (id, name) VALUES (?, ?)", term, "S10 " + term);
            update(c, "INSERT INTO edms.shipping_lines (id, company_name) VALUES (?, 'S10')", line);
            update(c, "INSERT INTO edms.freight_forwarders (id, company_name) VALUES (?, 'S10')", forwarder);
            update(c, """
                    INSERT INTO edms.shipments (id, shipment_number, customer_id, consignee_id, notify_party_id,
                        port_of_loading_id, port_of_discharge_id, incoterm_id, shipping_term_id, shipping_line_id,
                        freight_forwarder_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", shipment, "S" + shipment.toString().substring(0, 8),
                    customer, consignee, notify, loading, discharge, incoterm, term, line, forwarder);
            for (int i = 0; i < 2; i++) {
                update(c, "INSERT INTO edms.containers (id, shipment_id, container_number) VALUES (?, ?, ?)",
                        UUID.randomUUID(), shipment, "CONT" + i + shipment.toString().substring(0, 8));
            }
        }
        return shipment;
    }

    /** An active, ready type: a numbering configuration, a template and a published version (as the bulk test does). */
    private static UUID seedReadyType() throws SQLException {
        UUID type = UUID.randomUUID();
        String code = "PERF" + type.toString().substring(0, 8).toUpperCase();
        try (Connection c = raw()) {
            update(c, "INSERT INTO edms.document_types (id, code, name) VALUES (?, ?, 'S10')", type, code);
            update(c, """
                    INSERT INTO edms.numbering_configurations
                        (id, document_type_id, prefix, sequence_start, current_sequence, padding, reset_policy)
                    VALUES (?, ?, ?, 1, 0, 6, 'NEVER')""", UUID.randomUUID(), type,
                    code.length() > 10 ? code.substring(0, 10) : code);
            UUID template = UUID.randomUUID();
            update(c, "INSERT INTO edms.templates (id, document_type_id, name, format) VALUES (?, ?, 'T', 'EXCEL')",
                    template, type);
            update(c, """
                    INSERT INTO edms.template_versions (id, template_id, version_number, status, source_type)
                    VALUES (?, ?, 1, 'PUBLISHED', 'UPLOADED_EXCEL')""", UUID.randomUUID(), template);
        }
        return type;
    }

    private static Connection raw() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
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
