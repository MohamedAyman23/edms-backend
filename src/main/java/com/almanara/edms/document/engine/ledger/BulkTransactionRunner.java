package com.almanara.edms.document.engine.ledger;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Runs one bulk-generation transaction programmatically (spec 011, plan B.0.4, B.0.5, B.3 "Confirmed") so the code
 * itself observes whether {@code commit()} and {@code rollback()} were called and what they reported. It is neither a
 * {@code TransactionTemplate} nor an annotation: a declarative call cannot tell a body failure from a commit-time one.
 * <p>
 * Classification, exactly the three cases of plan B.0.5:
 * <ul>
 * <li>{@link Classification#COMMITTED}: {@code commit()} returned normally <b>and</b> {@code afterCompletion} reported
 * {@code STATUS_COMMITTED}.</li>
 * <li>{@link Classification#CONFIRMED_ROLLBACK}: the runner itself called {@code rollback()} before any
 * {@code commit()}, the call returned normally, {@code afterCompletion} reported {@code STATUS_ROLLED_BACK}, and no
 * transaction, synchronization or thread-bound resource of the transaction remains.</li>
 * <li>{@link Classification#UNCERTAIN}: anything else — an exception from {@code commit()} or {@code rollback()}
 * (including a rollback occurring inside {@code commit()}, F-03), a completion status other than the one expected, a
 * transaction that could not be started or observed. Nothing may be recorded for it.</li>
 * </ul>
 * Before committing, the rollback-only flags (local and global) are read; a transaction that is rollback-only, whose
 * body failed, or whose caller asked for a rollback is rolled back by the runner and never committed. A caught
 * exception inside the body does not make the transaction healthy: the flags decide.
 * <p>
 * Must not be called inside an active transaction or synchronization (the caller is the non-transactional
 * orchestrator). Reads no exception message and logs only exception class names.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BulkTransactionRunner {

    public enum Classification {
        COMMITTED, CONFIRMED_ROLLBACK, UNCERTAIN
    }

    /** {@code afterCompletion} was not called. */
    public static final int NO_COMPLETION = -1;

    @FunctionalInterface
    public interface Body<T> {
        T execute() throws Exception;
    }

    /**
     * @param result               the body's result when it returned, else null; not trusted when {@code UNCERTAIN}
     * @param bodyFailure          what the body threw, if anything
     * @param rollbackOnlyObserved the transaction was rollback-only (local or global) when the runner looked, before commit
     * @param transactionFailure   what {@code getTransaction}, {@code commit()} or {@code rollback()} threw, if anything
     * @param completionStatus     the {@code TransactionSynchronization.STATUS_*} reported to {@code afterCompletion},
     *                             or {@link #NO_COMPLETION}
     */
    public record RunOutcome<T>(Classification classification, T result, Throwable bodyFailure,
            boolean rollbackOnlyObserved, boolean localRollbackOnly, boolean globalRollbackOnly,
            Throwable transactionFailure, int completionStatus) {
    }

    private final PlatformTransactionManager transactionManager;

    public <T> RunOutcome<T> run(Body<T> body) {
        return run(body, result -> false);
    }

    /**
     * @param rollbackRequested decides, from the body's result, that the transaction must be rolled back although the
     *                          body succeeded (for example a duplicate found after the number was taken)
     */
    public <T> RunOutcome<T> run(Body<T> body, Predicate<? super T> rollbackRequested) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("The bulk transaction runner must not run inside a transaction.");
        }
        Set<Object> resourcesBefore = new HashSet<>(TransactionSynchronizationManager.getResourceMap().keySet());

        TransactionStatus status;
        try {
            status = transactionManager.getTransaction(new DefaultTransactionDefinition(
                    TransactionDefinition.PROPAGATION_REQUIRES_NEW));
        } catch (RuntimeException e) {
            log.warn("Bulk transaction could not be started ({})", e.getClass().getSimpleName());
            return new RunOutcome<>(Classification.UNCERTAIN, null, null, false, false, false, e, NO_COMPLETION);
        }

        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            // The completion cannot be observed, so nothing can be confirmed: end the transaction without running the body
            Throwable failure = new IllegalStateException("Transaction synchronization is not active.");
            try {
                transactionManager.rollback(status);
            } catch (RuntimeException e) {
                failure = e;
            }
            return new RunOutcome<>(Classification.UNCERTAIN, null, null, false, false, false, failure,
                    NO_COMPLETION);
        }
        Completion completion = new Completion();
        TransactionSynchronizationManager.registerSynchronization(completion);

        T result = null;
        Throwable bodyFailure = null;
        boolean rollbackAsked = false;
        try {
            result = body.execute();
            rollbackAsked = rollbackRequested.test(result);
        } catch (Throwable t) {
            bodyFailure = t;
        }

        boolean local = false;
        boolean global = false;
        if (status instanceof DefaultTransactionStatus detailed) {
            local = detailed.isLocalRollbackOnly();
            global = detailed.isGlobalRollbackOnly();
        }
        boolean rollbackOnly = status.isRollbackOnly() || local || global;

        if (bodyFailure == null && !rollbackAsked && !rollbackOnly) {
            try {
                transactionManager.commit(status);
            } catch (RuntimeException e) {
                log.warn("Bulk transaction commit failed ({})", e.getClass().getSimpleName());
                return new RunOutcome<>(Classification.UNCERTAIN, result, null, false, local, global, e,
                        completion.status);
            }
            // commit() can return normally although the transaction was rolled back (rollback-only): only the
            // completion status says what happened
            Classification classification = completion.status == TransactionSynchronization.STATUS_COMMITTED
                    ? Classification.COMMITTED : Classification.UNCERTAIN;
            return new RunOutcome<>(classification, result, null, false, local, global, null, completion.status);
        }

        Throwable rollbackFailure = null;
        try {
            transactionManager.rollback(status);
        } catch (RuntimeException e) {
            log.warn("Bulk transaction rollback failed ({})", e.getClass().getSimpleName());
            rollbackFailure = e;
        }
        if (bodyFailure instanceof Error error) {
            throw error;
        }
        boolean confirmed = rollbackFailure == null && completion.status == TransactionSynchronization.STATUS_ROLLED_BACK
                && released(resourcesBefore);
        return new RunOutcome<>(confirmed ? Classification.CONFIRMED_ROLLBACK : Classification.UNCERTAIN, result,
                bodyFailure, rollbackOnly, local, global, rollbackFailure, completion.status);
    }

    /** No transaction, synchronization or additional thread-bound resource remains. */
    private static boolean released(Set<Object> resourcesBefore) {
        return !TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isSynchronizationActive()
                && new HashSet<>(TransactionSynchronizationManager.getResourceMap().keySet()).equals(resourcesBefore);
    }

    private static final class Completion implements TransactionSynchronization {

        private volatile int status = NO_COMPLETION;

        @Override
        public void afterCompletion(int completionStatus) {
            status = completionStatus;
        }
    }
}
