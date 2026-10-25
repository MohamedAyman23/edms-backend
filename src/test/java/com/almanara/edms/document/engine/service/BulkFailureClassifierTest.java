package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.security.access.AccessDeniedException;

import com.almanara.edms.document.engine.exception.MissingSelectedRowsException;
import com.almanara.edms.document.engine.service.BulkFailureClassifier.Failure;
import com.almanara.edms.shipment.dto.BulkItemOutcome;

/** Spec 011 S-01: what a bulk item's transaction body threw decides its outcome, by type and never by message. */
class BulkFailureClassifierTest {

    @Test
    void aSelectionAuthorityFailureIsARejectionAndNotRetryable() {
        Failure failure = BulkFailureClassifier.classify(new AccessDeniedException("secret"));

        assertThat(failure).isEqualTo(new Failure(BulkItemOutcome.REJECTED, "SELECTION_NOT_AUTHORIZED", false));
    }

    @Test
    void aWrappedSelectionAuthorityFailureIsFoundInTheCauseChain() {
        Failure failure = BulkFailureClassifier
                .classify(new IllegalStateException("outer", new AccessDeniedException("inner")));

        assertThat(failure.reason()).isEqualTo("SELECTION_NOT_AUTHORIZED");
    }

    @Test
    void vanishedSelectedRowsAreARejection() {
        Failure failure = BulkFailureClassifier.classify(new MissingSelectedRowsException("rows"));

        assertThat(failure).isEqualTo(new Failure(BulkItemOutcome.REJECTED, "SELECTION_ROWS_MISSING", false));
    }

    @Test
    @SuppressWarnings("deprecation") // covers the deprecated Spring lock exception types on purpose
    void springLockingFailuresAreTransientAndRetryable() {
        assertThat(BulkFailureClassifier.classify(new CannotAcquireLockException("lock")))
                .isEqualTo(new Failure(BulkItemOutcome.FAILED_TO_QUEUE, "TRANSIENT_DATABASE_CONFLICT", true));
        assertThat(BulkFailureClassifier.classify(new DeadlockLoserDataAccessException("deadlock", null)).retryable())
                .isTrue();
        assertThat(BulkFailureClassifier.classify(new OptimisticLockingFailureException("stale")).retryable())
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = { "55P03", "40P01", "40001" })
    void aLockTimeoutDeadlockOrSerializationSqlStateIsTransientEvenWhenWrappedAsUncategorized(String state) {
        Throwable error = new UncategorizedSQLException("task", "sql", new SQLException("db", state));

        Failure failure = BulkFailureClassifier.classify(error);

        assertThat(failure.outcome()).isEqualTo(BulkItemOutcome.FAILED_TO_QUEUE);
        assertThat(failure.retryable()).isTrue();
        assertThat(failure.reason()).isEqualTo("TRANSIENT_DATABASE_CONFLICT");
    }

    @Test
    void anIntegrityViolationOrAnyOtherFailureIsUnexpectedAndNotRetryable() {
        assertThat(BulkFailureClassifier
                .classify(new UncategorizedSQLException("task", "sql", new SQLException("dup", "23505"))))
                .isEqualTo(new Failure(BulkItemOutcome.FAILED_TO_QUEUE, "UNEXPECTED_ERROR", false));
        assertThat(BulkFailureClassifier.classify(new IllegalStateException("boom")).retryable()).isFalse();
        assertThat(BulkFailureClassifier.classify(new NullPointerException()).reason()).isEqualTo("UNEXPECTED_ERROR");
    }

    @Test
    void aSelfReferencingCauseChainTerminates() {
        RuntimeException error = new RuntimeException("loop") {
            @Override
            public synchronized Throwable getCause() {
                return this;
            }
        };

        assertThat(BulkFailureClassifier.classify(error).reason()).isEqualTo("UNEXPECTED_ERROR");
    }

    @Test
    void theClassifiedResultNeverCarriesTheExceptionMessage() {
        Failure failure = BulkFailureClassifier.classify(new IllegalStateException("select * from secret_table"));

        assertThat(failure.toString()).doesNotContain("secret_table");
    }
}
