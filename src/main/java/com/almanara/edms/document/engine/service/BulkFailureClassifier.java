package com.almanara.edms.document.engine.service;

import java.util.Set;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;

import com.almanara.edms.common.exception.LockNotAvailableClassifier;
import com.almanara.edms.document.engine.exception.MissingSelectedRowsException;
import com.almanara.edms.shipment.dto.BulkItemOutcome;

/**
 * Maps what a bulk item's transaction body threw to the item's outcome (spec 011 OUT-R). Only failures the contract
 * names are classified; anything else is {@code UNEXPECTED_ERROR} and not retryable. It never reads or returns an
 * exception message (BR-008).
 * <ul>
 * <li>a selection the requester may not read, or whose rows vanished after the pre-check: {@code REJECTED} with the
 * selection reason codes;</li>
 * <li>a transient database conflict (a lock timeout {@code 55P03}, a deadlock {@code 40P01}, a serialization failure
 * {@code 40001}, an optimistic or pessimistic locking failure): {@code FAILED_TO_QUEUE}, {@code retryable=true},
 * because the item's transaction rolled back and a resubmission is guarded by the duplicate rule;</li>
 * <li>everything else: {@code FAILED_TO_QUEUE}, {@code UNEXPECTED_ERROR}, not retryable.</li>
 * </ul>
 * A commit whose result is unknown is not a failure of the body and is handled by the caller, never here.
 */
final class BulkFailureClassifier {

    private static final int MAX_CAUSE_DEPTH = 16;

    /** Deadlock, serialization failure and lock timeout: SQLSTATEs of a rolled-back, resubmittable transaction. */
    private static final Set<String> TRANSIENT_STATES = Set.of(LockNotAvailableClassifier.LOCK_NOT_AVAILABLE, "40P01",
            "40001");

    record Failure(BulkItemOutcome outcome, String reason, boolean retryable) {
    }

    private BulkFailureClassifier() {
    }

    static Failure classify(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof AccessDeniedException) {
                return new Failure(BulkItemOutcome.REJECTED, ShipmentBulkGenerationService.REASON_SELECTION_NOT_AUTHORIZED,
                        false);
            }
            if (current instanceof MissingSelectedRowsException) {
                return new Failure(BulkItemOutcome.REJECTED, ShipmentBulkGenerationService.REASON_SELECTION_ROWS_MISSING,
                        false);
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        if (isTransient(error)) {
            return new Failure(BulkItemOutcome.FAILED_TO_QUEUE, ShipmentBulkGenerationService.REASON_TRANSIENT_CONFLICT,
                    true);
        }
        return new Failure(BulkItemOutcome.FAILED_TO_QUEUE, ShipmentBulkGenerationService.REASON_UNEXPECTED_ERROR, false);
    }

    static boolean isTransient(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof PessimisticLockingFailureException
                    || current instanceof OptimisticLockingFailureException
                    || current instanceof jakarta.persistence.PessimisticLockException
                    || current instanceof jakarta.persistence.LockTimeoutException
                    || current instanceof jakarta.persistence.OptimisticLockException) {
                return true;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return LockNotAvailableClassifier.rootSqlStates(error).stream().anyMatch(TRANSIENT_STATES::contains);
    }
}
