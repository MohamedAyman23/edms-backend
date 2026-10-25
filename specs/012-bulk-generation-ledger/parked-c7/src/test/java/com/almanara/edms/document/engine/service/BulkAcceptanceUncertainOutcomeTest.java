package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

import com.almanara.edms.document.engine.ledger.BulkGenerationLedger;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner;
import com.almanara.edms.document.engine.ledger.BulkTransactionRunner.Classification;
import com.almanara.edms.document.engine.service.BulkAcceptanceService.AcceptanceCommand;
import com.almanara.edms.document.engine.service.BulkAcceptanceService.AcceptedItem;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;

/**
 * Spec 011 T030.4: failures of the transaction itself, driven through the real {@link BulkTransactionRunner} and the
 * real {@link BulkAcceptanceService} (no database; only the platform transaction manager is a fake).
 */
class BulkAcceptanceUncertainOutcomeTest {

    private final BulkGenerationLedger ledger = mock(BulkGenerationLedger.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);

    /** A transaction manager with no resource whose begin/commit fail on demand. */
    private static final class FakeTransactionManager extends AbstractPlatformTransactionManager {

        private final RuntimeException beginFailure;
        private final RuntimeException commitFailure;

        FakeTransactionManager(RuntimeException beginFailure, RuntimeException commitFailure) {
            this.beginFailure = beginFailure;
            this.commitFailure = commitFailure;
        }

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            if (beginFailure != null) {
                throw beginFailure;
            }
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            if (commitFailure != null) {
                throw commitFailure;
            }
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }

    private BulkAcceptanceService serviceWith(FakeTransactionManager transactionManager) {
        return new BulkAcceptanceService(new BulkTransactionRunner(transactionManager), ledger, documents);
    }

    private static AcceptanceCommand command() {
        return new AcceptanceCommand(UUID.randomUUID(), "SHP-1", UUID.randomUUID(), "Tester",
                List.of(new AcceptedItem(UUID.randomUUID(), "INV", "Invoice", "EXPLICIT", null)));
    }

    @Test
    void aCommitFailureWithAConnectionClassSqlStateIsUncertainNotAFailureToAccept() {
        // 08006 (connection failure) counts as transient for a confirmed rollback; at commit time the outcome is
        // unknown, so the response must claim neither acceptance nor rejection
        TransactionSystemException commitFailure = new TransactionSystemException("Could not commit JDBC transaction",
                new SQLException("connection closed during commit", "08006"));
        BulkAcceptanceService service = serviceWith(new FakeTransactionManager(null, commitFailure));
        AtomicInteger started = new AtomicInteger();

        assertThatThrownBy(() -> service.accept(command(), started::incrementAndGet))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getReason()).isEqualTo(BulkAcceptanceService.MESSAGE_UNKNOWN)
                            .isNotEqualTo(BulkAcceptanceService.MESSAGE_UNAVAILABLE);
                });
        assertThat(started).hasValue(0);
    }

    @Test
    void theRunnerClassifiesThatCommitFailureAsUncertainAndKeepsTheCause() {
        SQLException sql = new SQLException("connection closed during commit", "08006");
        BulkTransactionRunner runner = new BulkTransactionRunner(new FakeTransactionManager(null,
                new TransactionSystemException("Could not commit JDBC transaction", sql)));

        var outcome = runner.run(() -> UUID.randomUUID());

        assertThat(outcome.classification()).isEqualTo(Classification.UNCERTAIN);
        assertThat(outcome.transactionFailure()).hasCause(sql);
    }

    @Test
    void aTransactionThatCannotBeCreatedIsUncertainRunsNoBodyAndWritesNothing() {
        BulkAcceptanceService service = serviceWith(new FakeTransactionManager(
                new CannotCreateTransactionException("Could not open JDBC Connection"), null));
        AtomicInteger started = new AtomicInteger();

        assertThatThrownBy(() -> service.accept(command(), started::incrementAndGet))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getReason()).isEqualTo(BulkAcceptanceService.MESSAGE_UNKNOWN);
                });
        assertThat(started).hasValue(0);
        verifyNoInteractions(ledger, documents);
    }

    @Test
    void theRunnerClassifiesAFailedTransactionStartAsUncertainNotConfirmedRollback() {
        CannotCreateTransactionException failure = new CannotCreateTransactionException("Could not open connection");
        BulkTransactionRunner runner = new BulkTransactionRunner(new FakeTransactionManager(failure, null));
        AtomicInteger bodyRuns = new AtomicInteger();

        var outcome = runner.run(() -> bodyRuns.incrementAndGet());

        assertThat(outcome.classification()).isEqualTo(Classification.UNCERTAIN);
        assertThat(outcome.transactionFailure()).isSameAs(failure);
        assertThat(bodyRuns).hasValue(0);
    }
}
