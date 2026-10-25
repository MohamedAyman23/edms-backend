package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.document.engine.ledger.BulkGenerationLedger;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.EventRow;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger.ItemRow;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.service.BulkAcceptanceService.AcceptanceCommand;
import com.almanara.edms.document.engine.service.BulkAcceptanceService.AcceptedItem;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;

/**
 * Spec 011 T030.4: the acceptance transaction against the draft V33 migration on a disposable PostgreSQL 16
 * container (throwaway schema {@code edms}; no Flyway, no persistent database). A skipped class proves nothing.
 */
@Testcontainers(disabledWithoutDocker = true)
class BulkAcceptancePostgresTest {

    private static final Path V33 = Path.of("src/main/resources/db/migration/V33__create_bulk_generation_ledger.sql");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static JdbcClient jdbc;
    private static BulkTransactionRunner runner;
    private static BulkGenerationLedger ledger;
    private static BulkAcceptanceService service;
    private static final GeneratedDocumentRepository DOCUMENTS = mock(GeneratedDocumentRepository.class);

    @BeforeAll
    static void applyV33ToTheDisposableContainer() throws Exception {
        try (Connection c = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword()).getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE SCHEMA edms");
        }
        DriverManagerDataSource dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl() + "&currentSchema=edms",
                POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute(Files.readString(V33));
        }
        jdbc = JdbcClient.create(dataSource);
        ledger = new BulkGenerationLedger(jdbc);
        runner = new BulkTransactionRunner(new DataSourceTransactionManager(dataSource));
        service = new BulkAcceptanceService(runner, ledger, DOCUMENTS);
    }

    private static AcceptanceCommand command(UUID shipmentId, List<AcceptedItem> items) {
        return new AcceptanceCommand(shipmentId, "SHP-1", UUID.randomUUID(), "Tester", items);
    }

    private static long requestsFor(UUID shipmentId) {
        return jdbc.sql("SELECT count(*) FROM bulk_generation_requests WHERE shipment_id = :s")
                .param("s", shipmentId).query(Long.class).single();
    }

    private static List<Long> rowCounts() {
        return List.of(jdbc.sql("SELECT count(*) FROM bulk_generation_requests").query(Long.class).single(),
                jdbc.sql("SELECT count(*) FROM bulk_generation_items").query(Long.class).single(),
                jdbc.sql("SELECT count(*) FROM bulk_generation_events").query(Long.class).single());
    }

    @Test
    void acceptsAllItemsInRequestOrderWithOneAcceptedEventAndStartsWorkersOnlyAfterTheCommit() {
        UUID shipmentId = UUID.randomUUID();
        UUID retryType = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        GeneratedDocument failed = mock(GeneratedDocument.class);
        when(failed.getId()).thenReturn(target);
        when(DOCUMENTS.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, retryType,
                DocumentStatus.CANCELLED)).thenReturn(List.of(failed));
        List<AcceptedItem> items = new ArrayList<>(List.of(
                new AcceptedItem(UUID.randomUUID(), "INV", "Invoice", "DEFAULTS", null),
                new AcceptedItem(retryType, "PL", "Packing list", "EXPLICIT", target),
                new AcceptedItem(UUID.randomUUID(), "COO", "Certificate", "SAVED_SELECTION", null)));
        AtomicReference<Boolean> visibleToWorkers = new AtomicReference<>();
        AtomicReference<UUID> idAtStart = new AtomicReference<>();

        UUID requestId = service.accept(command(shipmentId, items), () -> {
            // an independent connection (the ledger's reads bypass any transaction) sees the committed rows
            idAtStart.set(jdbc.sql("SELECT id FROM bulk_generation_requests WHERE shipment_id = :s")
                    .param("s", shipmentId).query(UUID.class).single());
            visibleToWorkers.set(ledger.findItems(idAtStart.get()).size() == 3);
        });

        assertThat(idAtStart.get()).isEqualTo(requestId);
        assertThat(visibleToWorkers.get()).isTrue();
        var request = ledger.findRequest(requestId).orElseThrow();
        assertThat(request.status()).isEqualTo("OPEN");
        assertThat(request.shipmentId()).isEqualTo(shipmentId);

        List<ItemRow> rows = ledger.findItems(requestId);
        assertThat(rows).extracting(ItemRow::position).containsExactly(1, 2, 3);
        assertThat(rows).extracting(ItemRow::typeCode).containsExactly("INV", "PL", "COO");
        assertThat(rows).extracting(ItemRow::state).containsOnly("PENDING");
        assertThat(rows).extracting(ItemRow::targetMode).containsExactly("CREATE", "DOCUMENT", "CREATE");
        assertThat(rows).extracting(ItemRow::targetDocumentId).containsExactly(null, target, null);

        List<EventRow> events = ledger.findEvents(requestId);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).kind()).isEqualTo(BulkGenerationLedger.EVENT_REQUEST_ACCEPTED);
        assertThat(events.get(0).itemId()).isNull();
    }

    @Test
    void theTargetIsFrozenOnceAccepted() {
        UUID shipmentId = UUID.randomUUID();
        UUID requestId = service.accept(command(shipmentId, List.of(
                new AcceptedItem(UUID.randomUUID(), "INV", "Invoice", "EXPLICIT", null))), null);
        UUID itemId = ledger.findItems(requestId).get(0).id();

        var rewrite = runner.run(() -> jdbc.sql("UPDATE bulk_generation_items SET target_mode = 'DOCUMENT', "
                + "target_document_id = gen_random_uuid() WHERE id = :id").param("id", itemId).update());
        assertThat(rewrite.classification()).isEqualTo(Classification.CONFIRMED_ROLLBACK);
        assertThat(ledger.findItems(requestId).get(0).targetMode()).isEqualTo("CREATE");
        assertThat(ledger.findItems(requestId).get(0).targetDocumentId()).isNull();
    }

    @Test
    void aFailureOnALaterItemLeavesNoRequestNoItemAndNoEventAndStartsNoWorker() {
        UUID shipmentId = UUID.randomUUID();
        AtomicReference<Boolean> started = new AtomicReference<>(false);
        List<AcceptedItem> items = List.of(
                new AcceptedItem(UUID.randomUUID(), "INV", "Invoice", "EXPLICIT", null),
                // longer than the VARCHAR(20) column: the second insert fails after the first one succeeded
                new AcceptedItem(UUID.randomUUID(), "X".repeat(21), "Too long", "EXPLICIT", null));

        assertThatThrownBy(() -> service.accept(command(shipmentId, items), () -> started.set(true)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThat(started.get()).isFalse();
        assertThat(requestsFor(shipmentId)).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM bulk_generation_items i WHERE NOT EXISTS "
                + "(SELECT 1 FROM bulk_generation_requests r WHERE r.id = i.request_id)").query(Long.class).single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM bulk_generation_items WHERE type_name = 'Too long'")
                .query(Long.class).single()).isZero();
    }

    @Test
    void anInvalidDocumentTargetCreatesNothing() {
        UUID shipmentId = UUID.randomUUID();
        UUID typeId = UUID.randomUUID();
        AtomicReference<Boolean> lookupInsideTransaction = new AtomicReference<>();
        List<Long> rowCountsBefore = rowCounts();
        when(DOCUMENTS.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(shipmentId, typeId,
                DocumentStatus.CANCELLED)).thenAnswer(invocation -> {
                    lookupInsideTransaction.set(
                            org.springframework.transaction.support.TransactionSynchronizationManager
                                    .isActualTransactionActive());
                    return List.of();
                });

        assertThatThrownBy(() -> service.accept(command(shipmentId, List.of(
                new AcceptedItem(UUID.randomUUID(), "INV", "Invoice", "EXPLICIT", null),
                new AcceptedItem(typeId, "PL", "Packing list", "EXPLICIT", UUID.randomUUID()))), null))
                .isInstanceOf(com.almanara.edms.common.exception.BadRequestException.class);

        // the target was checked inside the acceptance transaction, and the rollback left nothing behind
        assertThat(lookupInsideTransaction.get()).isTrue();
        assertThat(requestsFor(shipmentId)).isZero();
        assertThat(rowCounts()).isEqualTo(rowCountsBefore);
    }
}
