package com.almanara.edms.file.service;

import java.util.List;

import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

/**
 * A transaction manager with no database that appends "begin", "commit" and "rollback" to a shared event list, so a
 * test can assert the order of storage calls relative to the transactions around them. Transaction synchronizations
 * work as in production (after-commit and after-completion callbacks run).
 */
public class RecordingTransactionManager extends AbstractPlatformTransactionManager {

    private final transient List<String> events;

    public RecordingTransactionManager(List<String> events) {
        this.events = events;
    }

    @Override
    protected Object doGetTransaction() {
        return new Object();
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        events.add("begin");
    }

    @Override
    protected void doCommit(DefaultTransactionStatus status) {
        events.add("commit");
    }

    @Override
    protected void doRollback(DefaultTransactionStatus status) {
        events.add("rollback");
    }
}
