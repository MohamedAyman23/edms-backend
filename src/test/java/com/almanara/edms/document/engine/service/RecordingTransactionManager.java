package com.almanara.edms.document.engine.service;

import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.SmartTransactionObject;

/**
 * A transaction manager without a database for unit tests of the bulk orchestrator: it counts what the
 * {@code BulkTransactionRunner} does (begin, commit, rollback) and can fail the commit or the rollback, mark the open
 * transaction rollback-only, or report an unknown commit. Real commit behavior is proven on PostgreSQL elsewhere.
 */
final class RecordingTransactionManager extends AbstractPlatformTransactionManager {

    int begun;
    int committed;
    int rolledBack;
    RuntimeException commitFailure;
    RuntimeException rollbackFailure;
    RuntimeException beginFailure;
    private TxObject current;

    /** What a body that swallowed an exception in a joined collaborator leaves behind. */
    void markCurrentRollbackOnly() {
        current.rollbackOnly = true;
    }

    private static final class TxObject implements SmartTransactionObject {
        private boolean rollbackOnly;

        @Override
        public boolean isRollbackOnly() {
            return rollbackOnly;
        }

        @Override
        public void flush() {
        }
    }

    @Override
    protected Object doGetTransaction() {
        current = new TxObject();
        return current;
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        if (beginFailure != null) {
            throw beginFailure;
        }
        begun++;
    }

    @Override
    protected void doCommit(DefaultTransactionStatus status) {
        if (commitFailure != null) {
            throw commitFailure;
        }
        committed++;
    }

    @Override
    protected void doRollback(DefaultTransactionStatus status) {
        if (rollbackFailure != null) {
            throw rollbackFailure;
        }
        rolledBack++;
    }
}
