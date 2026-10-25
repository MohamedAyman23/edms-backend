package com.almanara.edms.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.BatchUpdateException;
import java.sql.SQLException;

import org.hibernate.JDBCException;
import org.hibernate.exception.GenericJDBCException;
import org.hibernate.exception.LockAcquisitionException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.orm.jpa.JpaSystemException;

/**
 * Rules of {@link LockNotAvailableClassifier} on synthetic exceptions. The SQLSTATE is what decides; the exception
 * class never does. That real PostgreSQL produces these shapes on each access path is shown separately by
 * {@code LockNotAvailablePostgresTest}.
 */
class LockNotAvailableClassifierTest {

    private static final String SQL = "SELECT 1";

    private static SQLException state(String sqlState) {
        return new SQLException("driver message", sqlState);
    }

    // ---- positives ----

    @Test
    void aDirectSqlExceptionWith55P03IsLockNotAvailable() {
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(state("55P03"))).isTrue();
        assertThat(LockNotAvailableClassifier.sqlState(state("55P03"))).contains("55P03");
    }

    @Test
    void aNestedSqlExceptionIsFoundThroughPlainWrappers() {
        Throwable wrapped = new RuntimeException("a", new IllegalStateException("b", state("55P03")));
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(wrapped)).isTrue();
    }

    @Test
    void springDataPathShape_CannotAcquireLockException() {
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new CannotAcquireLockException("x", new LockAcquisitionException("h", state("55P03"), SQL))))
                .isTrue();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new PessimisticLockingFailureException("x", state("55P03")))).isTrue();
    }

    @Test
    void jpaHibernatePathShape_PessimisticLockException() {
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new jakarta.persistence.PessimisticLockException("x", state("55P03")))).isTrue();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new org.hibernate.PessimisticLockException("h", state("55P03"), SQL))).isTrue();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new JpaSystemException(new jakarta.persistence.PessimisticLockException("x", state("55P03")))))
                .isTrue();
    }

    @Test
    void jdbcTemplatePathShape_UncategorizedSqlException() {
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new UncategorizedSQLException("task", SQL, state("55P03")))).isTrue();
    }

    @Test
    void aHibernateJdbcExceptionContributesItsOwnState() {
        JDBCException jdbc = new GenericJDBCException("h", state("55P03"), SQL);
        assertThat(LockNotAvailableClassifier.sqlState(jdbc)).contains("55P03");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(new RuntimeException(jdbc))).isTrue();
    }

    @Test
    void theNextExceptionChainOfASqlExceptionIsSearched() {
        BatchUpdateException batch = new BatchUpdateException("batch", null, new int[0]);
        batch.setNextException(state("55P03"));
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(new RuntimeException(batch))).isTrue();
    }

    // ---- negatives: the SQLSTATE decides, not the class ----

    @Test
    void aLockLookingClassWithoutAnSqlStateIsNotClassified() {
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(new CannotAcquireLockException("lock"))).isFalse();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new jakarta.persistence.PessimisticLockException("lock"))).isFalse();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new jakarta.persistence.LockTimeoutException("lock"))).isFalse();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new org.hibernate.PessimisticLockException("lock", new SQLException("no state"), SQL))).isFalse();
    }

    @Test
    @SuppressWarnings("deprecation") // covers the deprecated Spring lock exception types on purpose
    void aLockLookingClassWithAnotherSqlStateIsNotClassified() {
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new CannotAcquireLockException("x", state("40P01")))).isFalse();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new DeadlockLoserDataAccessException("x", state("40P01")))).isFalse();
    }

    @Test
    void otherSqlStatesAreNotLockNotAvailable() {
        for (String other : new String[] { "40P01", "40001", "57014", "23505", "23503", "25P02", "55P03X", "55p03",
                "55000", "00000" }) {
            assertThat(LockNotAvailableClassifier.isLockNotAvailable(state(other))).as(other).isFalse();
            assertThat(LockNotAvailableClassifier.sqlState(state(other))).as(other).contains(other);
        }
    }

    @Test
    void aMissingNullOrBlankSqlStateIsNotLockNotAvailable() {
        assertThat(LockNotAvailableClassifier.sqlState(state(null))).isEmpty();
        assertThat(LockNotAvailableClassifier.sqlState(state(""))).isEmpty();
        assertThat(LockNotAvailableClassifier.sqlState(state("  "))).isEmpty();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(state(null))).isFalse();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(new SQLException("only a message"))).isFalse();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(new RuntimeException("55P03"))).isFalse();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(new RuntimeException(new RuntimeException())))
                .isFalse();
    }

    @Test
    void aNullThrowableIsNotClassified() {
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(null)).isFalse();
        assertThat(LockNotAvailableClassifier.sqlState(null)).isEmpty();
    }

    @Test
    void theMessageIsNeverConsultedForTheState() {
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new SQLException("canceling statement due to lock timeout 55P03", "57014"))).isFalse();
    }

    // ---- which state wins, and unusual chains ----

    // ---- conflicting SQLSTATEs: the diagnostic is the outermost state, the decision is the root error's ----

    @Test
    void outerStateUnrelatedAndInnerStateIs55P03_theRootDecides() {
        SQLException outer = new SQLException("wrapper", "HY000", state("55P03"));
        assertThat(LockNotAvailableClassifier.sqlState(outer)).contains("HY000"); // diagnostic: what the caller holds
        assertThat(LockNotAvailableClassifier.rootSqlStates(outer)).containsExactly("55P03");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(outer)).isTrue(); // the wrapper does not hide it
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(new RuntimeException(outer))).isTrue();
    }

    @Test
    void outerStateIs55P03AndInnerStateIsUnrelated_theChainIsNotClassified() {
        SQLException outer = new SQLException("outer", "55P03", state("23505"));
        assertThat(LockNotAvailableClassifier.sqlState(outer)).contains("55P03"); // diagnostic only
        assertThat(LockNotAvailableClassifier.rootSqlStates(outer)).containsExactly("23505");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(outer)).isFalse();
    }

    @Test
    void aBlankOuterStateIsSkipped() {
        SQLException blankOuter = new SQLException("outer", "", state("55P03"));
        assertThat(LockNotAvailableClassifier.sqlState(blankOuter)).contains("55P03");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(blankOuter)).isTrue();
    }

    @Test
    void aHibernateJdbcExceptionStateConflictingWithANestedSqlException_theNestedRootDecides() {
        SQLException wrapped = new SQLException("converted", "40001");
        wrapped.initCause(state("55P03"));
        JDBCException jdbc = new GenericJDBCException("h", wrapped, SQL);
        assertThat(LockNotAvailableClassifier.sqlState(jdbc)).contains("40001");
        assertThat(LockNotAvailableClassifier.rootSqlStates(jdbc)).containsExactly("55P03");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(jdbc)).isTrue();

        // the other way round: Hibernate reports 55P03 over a different root error
        SQLException other = new SQLException("converted", "55P03");
        other.initCause(state("40001"));
        JDBCException over = new GenericJDBCException("h", other, SQL);
        assertThat(LockNotAvailableClassifier.sqlState(over)).contains("55P03");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(over)).isFalse();
    }

    @Test
    void multipleSqlExceptionsThroughGetNextException_belongToTheRootAndMustAgree() {
        SQLException agree = new SQLException("first", "55P03");
        agree.setNextException(state("55P03"));
        assertThat(LockNotAvailableClassifier.rootSqlStates(agree)).containsExactly("55P03");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(agree)).isTrue();

        SQLException mixed = new SQLException("first", "55P03");
        mixed.setNextException(state("40001"));
        assertThat(LockNotAvailableClassifier.rootSqlStates(mixed)).containsExactly("55P03", "40001");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(mixed)).isFalse();

        SQLException mixedOtherWay = new SQLException("first", "40001");
        mixedOtherWay.setNextException(state("55P03"));
        assertThat(LockNotAvailableClassifier.sqlState(mixedOtherWay)).contains("40001");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(mixedOtherWay)).isFalse();

        SQLException blankFirst = new SQLException("first");
        blankFirst.setNextException(state("55P03"));
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(blankFirst)).isTrue();
    }

    @Test
    void aDeeperCauseOverridesTheNextExceptionsOfAnOuterNode() {
        SQLException outer = new SQLException("outer", "40001");
        outer.setNextException(state("40001"));
        outer.initCause(state("55P03"));
        assertThat(LockNotAvailableClassifier.rootSqlStates(outer)).containsExactly("55P03");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(outer)).isTrue();
    }

    @Test
    void aSecondaryTransactionErrorIsClassifiedOnlyWhileTheOriginalLockTimeoutIsInItsCauseChain() {
        // 25P02: current transaction is aborted, caused by the original lock timeout the application kept as a cause
        SQLException aborted = new SQLException("current transaction is aborted", "25P02", state("55P03"));
        assertThat(LockNotAvailableClassifier.sqlState(new RuntimeException(aborted))).contains("25P02");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(new RuntimeException(aborted))).isTrue();

        // the original error was swallowed: only the follow-on error remains, and it is not traced back
        SQLException orphan = new SQLException("current transaction is aborted", "25P02");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(new RuntimeException(orphan))).isFalse();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(
                new RuntimeException("rollback failed", orphan))).isFalse();
    }

    @Test
    void anUnrelatedDeeperErrorWithoutStateDoesNotChangeTheRoot() {
        Throwable chain = new RuntimeException("a", new SQLException("b", "55P03", new java.io.IOException("io")));
        assertThat(LockNotAvailableClassifier.rootSqlStates(chain)).containsExactly("55P03");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(chain)).isTrue();
    }

    @Test
    void aCyclicCauseChainTerminates() {
        RuntimeException a = new RuntimeException("a");
        RuntimeException b = new RuntimeException("b");
        a.initCause(b);
        b.initCause(a);
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(a)).isFalse();
        assertThat(LockNotAvailableClassifier.sqlState(a)).isEmpty();
    }

    @Test
    void aCycleDoesNotHideAStateOnTheWay() {
        RuntimeException a = new RuntimeException("a");
        SQLException sql = state("55P03");
        a.initCause(sql);
        sql.initCause(a);
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(a)).isTrue();
    }

    @Test
    void aCyclicNextExceptionChainTerminates() {
        SQLException first = new SQLException("1");
        SQLException second = new SQLException("2");
        first.setNextException(second);
        second.setNextException(first);
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(first)).isFalse();
    }

    @Test
    void anExceptionWhoseGetCauseReturnsItselfTerminates() {
        Throwable selfCause = new RuntimeException("self") {
            @Override
            public synchronized Throwable getCause() {
                return this;
            }
        };
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(selfCause)).isFalse();
    }

    @Test
    void aCycleEndsWhereItRepeatsAndTheDeepestStateBearerBeforeItIsTheRoot() {
        SQLException sql = state("55P03");
        RuntimeException a = new RuntimeException("a", sql);
        sql.initCause(a); // a -> sql -> a
        assertThat(LockNotAvailableClassifier.rootSqlStates(a)).containsExactly("55P03");
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(a)).isTrue();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(sql)).isTrue(); // same answer from the other end
    }

    @Test
    void theCauseDepthBoundIsExactAndAnUndecidableChainIsNotClassified() {
        // 31 wrappers above the SQLException = 32 throwables: all examined
        Throwable atLimit = chain(31, state("55P03"));
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(atLimit)).isTrue();
        assertThat(LockNotAvailableClassifier.sqlState(atLimit)).contains("55P03");

        // 32 wrappers = 33 throwables: the walk stops with chain left, so the result is undecidable, not "no state"
        Throwable beyond = chain(32, state("55P03"));
        assertThat(LockNotAvailableClassifier.rootSqlStates(beyond)).isEmpty();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(beyond)).isFalse();
        assertThat(LockNotAvailableClassifier.sqlState(beyond)).isEmpty();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(chain(100, state("55P03")))).isFalse();
    }

    @Test
    void anOuterStateDoesNotMakeATruncatedChainDecidable() {
        // a shallow state above a chain that runs past the bound must not be taken as the answer
        Throwable deep = chain(40, state("55P03"));
        SQLException outer = new SQLException("outer", "55P03", deep);
        assertThat(LockNotAvailableClassifier.sqlState(outer)).contains("55P03"); // diagnostic still reports it
        assertThat(LockNotAvailableClassifier.rootSqlStates(outer)).isEmpty();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(outer)).isFalse();
    }

    @Test
    void theNextExceptionBoundIsExactAndATooLongNextChainIsUndecidable() {
        SQLException head = new SQLException("head", "55P03");
        SQLException tail = head;
        for (int i = 0; i < 32; i++) { // 32 next exceptions: at the limit
            SQLException next = state("55P03");
            tail.setNextException(next);
            tail = next;
        }
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(head)).isTrue();

        tail.setNextException(state("55P03")); // 33rd next exception
        assertThat(LockNotAvailableClassifier.rootSqlStates(head)).isEmpty();
        assertThat(LockNotAvailableClassifier.isLockNotAvailable(head)).isFalse();
    }

    @Test
    void theAnswerIsTheSameOnEveryCall() {
        Throwable chain = new RuntimeException("a", new SQLException("w", "HY000", state("55P03")));
        for (int i = 0; i < 5; i++) {
            assertThat(LockNotAvailableClassifier.isLockNotAvailable(chain)).isTrue();
            assertThat(LockNotAvailableClassifier.sqlState(chain)).contains("HY000");
        }
    }

    private static Throwable chain(int wrappers, Throwable root) {
        Throwable current = root;
        for (int i = 0; i < wrappers; i++) {
            current = new RuntimeException("w" + i, current);
        }
        return current;
    }
}
