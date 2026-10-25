package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.document.engine.ledger.BulkGenerationLedger;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Body;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.RunOutcome;
import com.almanara.edms.document.engine.service.BulkAcceptanceService.AcceptanceCommand;
import com.almanara.edms.document.engine.service.BulkAcceptanceService.AcceptedItem;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;

/** Spec 011 T030.4: validation and failure mapping of the acceptance, with no database. The transaction: the PostgreSQL test. */
class BulkAcceptanceServiceTest {

    private final BulkTransactionRunner runner = mock(BulkTransactionRunner.class);
    private final BulkGenerationLedger ledger = mock(BulkGenerationLedger.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final BulkAcceptanceService service = new BulkAcceptanceService(runner, ledger, documents);

    private static final UUID SHIPMENT = UUID.randomUUID();

    private static AcceptedItem create(UUID typeId) {
        return new AcceptedItem(typeId, "INV", "Invoice", "EXPLICIT", null);
    }

    private static AcceptanceCommand command(List<AcceptedItem> items) {
        return new AcceptanceCommand(SHIPMENT, "SHP-1", UUID.randomUUID(), "Tester", items);
    }

    @SuppressWarnings("unchecked")
    private void runnerReturns(RunOutcome<UUID> outcome) {
        when(runner.run(any(Body.class))).thenReturn(outcome);
    }

    /** Stands in for the runner: executes the body; a body failure is a confirmed rollback (nothing is committed). */
    @SuppressWarnings("unchecked")
    private void runnerExecutesTheBody() {
        when(runner.run(any(Body.class))).thenAnswer(invocation -> {
            try {
                UUID result = ((Body<UUID>) invocation.getArgument(0)).execute();
                return new RunOutcome<>(Classification.COMMITTED, result, null, false, false, false, null, 0);
            } catch (Exception e) {
                return outcome(Classification.CONFIRMED_ROLLBACK, e);
            }
        });
    }

    private static RunOutcome<UUID> outcome(Classification classification, Throwable bodyFailure) {
        return new RunOutcome<>(classification, null, bodyFailure, false, false, false, null, -1);
    }

    @Test
    void anEmptyListIsRejectedBeforeAnyWrite() {
        assertThatThrownBy(() -> service.accept(command(List.of()), () -> { }))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(runner, ledger, documents);
    }

    @Test
    void aDocumentTargetThatIsNotAKnownDocumentOfTheShipmentAndTypeIsA400AndWritesNothing() {
        UUID typeId = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        GeneratedDocument other = mock(GeneratedDocument.class);
        when(other.getId()).thenReturn(UUID.randomUUID());
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(SHIPMENT, typeId,
                DocumentStatus.CANCELLED)).thenReturn(List.of(other));
        runnerExecutesTheBody();

        AcceptanceCommand command = command(List.of(create(UUID.randomUUID()),
                new AcceptedItem(typeId, "PL", "Packing list", "EXPLICIT", target)));

        assertThatThrownBy(() -> service.accept(command, () -> { })).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(ledger);
    }

    private AcceptanceCommand commandWithTarget(UUID typeId) {
        return command(List.of(create(UUID.randomUUID()),
                new AcceptedItem(typeId, "PL", "Packing list", "EXPLICIT", UUID.randomUUID())));
    }

    @Test
    void aTransientTargetLookupFailureIs503NotA400AndWritesNothing() {
        UUID typeId = UUID.randomUUID();
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(SHIPMENT, typeId,
                DocumentStatus.CANCELLED)).thenThrow(new DataAccessResourceFailureException("connection refused"));
        runnerExecutesTheBody();
        AtomicInteger started = new AtomicInteger();

        assertThatThrownBy(() -> service.accept(commandWithTarget(typeId), started::incrementAndGet))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getReason()).isEqualTo(BulkAcceptanceService.MESSAGE_UNAVAILABLE);
                });
        assertThat(started).hasValue(0);
        verifyNoInteractions(ledger);
    }

    @Test
    void aNonTransientTargetLookupFailureIs500WithAGenericMessageAndWritesNothing() {
        UUID typeId = UUID.randomUUID();
        when(documents.findByShipmentIdAndDocumentTypeIdAndActiveTrueAndStatusNot(SHIPMENT, typeId,
                DocumentStatus.CANCELLED)).thenThrow(new InvalidDataAccessResourceUsageException("bad sql: secret_table"));
        runnerExecutesTheBody();

        assertThatThrownBy(() -> service.accept(commandWithTarget(typeId), null))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
                    assertThat(e.getReason()).isEqualTo(BulkAcceptanceService.MESSAGE_INTERNAL)
                            .doesNotContain("secret_table");
                });
        verifyNoInteractions(ledger);
    }

    @Test
    void duplicateTypesAndUnknownSelectionSourcesAreA400() {
        UUID typeId = UUID.randomUUID();
        assertThatThrownBy(() -> service.accept(command(List.of(create(typeId), create(typeId))), null))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.accept(command(List.of(
                new AcceptedItem(typeId, "INV", "Invoice", "GUESSED", null))), null))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(runner, ledger);
    }

    @Test
    void workersStartOnlyAfterAConfirmedCommitAndAFailureToStartThemDoesNotUndoTheAcceptance() {
        runnerReturns(outcome(Classification.COMMITTED, null));
        AtomicInteger started = new AtomicInteger();

        UUID id = service.accept(command(List.of(create(UUID.randomUUID()))), () -> {
            started.incrementAndGet();
            throw new IllegalStateException("executor rejected");
        });

        assertThat(id).isNotNull();
        assertThat(started).hasValue(1);
    }

    @Test
    void aTransientConfirmedRollbackIs503AndStartsNothing() {
        runnerReturns(outcome(Classification.CONFIRMED_ROLLBACK, new CannotAcquireLockException("lock")));
        AtomicInteger started = new AtomicInteger();

        assertThatThrownBy(() -> service.accept(command(List.of(create(UUID.randomUUID()))),
                started::incrementAndGet))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getReason()).isEqualTo(BulkAcceptanceService.MESSAGE_UNAVAILABLE);
                });
        assertThat(started).hasValue(0);
    }

    @Test
    void aNonTransientConfirmedRollbackIs500WithAGenericMessage() {
        runnerReturns(outcome(Classification.CONFIRMED_ROLLBACK,
                new DataIntegrityViolationException("value too long for column secret_name")));

        assertThatThrownBy(() -> service.accept(command(List.of(create(UUID.randomUUID()))), null))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
                    assertThat(e.getReason()).isEqualTo(BulkAcceptanceService.MESSAGE_INTERNAL)
                            .doesNotContain("secret_name");
                });
    }

    @Test
    void anUncertainOutcomeIs503ThatClaimsNeitherAcceptanceNorRejectionAndStartsNothing() {
        runnerReturns(new RunOutcome<>(Classification.UNCERTAIN, null, null, false, false, false,
                new TransactionSystemException("commit failed"), -1));
        AtomicInteger started = new AtomicInteger();

        assertThatThrownBy(() -> service.accept(command(List.of(create(UUID.randomUUID()))),
                started::incrementAndGet))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getReason()).isEqualTo(BulkAcceptanceService.MESSAGE_UNKNOWN);
                });
        assertThat(started).hasValue(0);
        verify(ledger, never()).insertRequest(any());
    }
}
