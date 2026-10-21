package com.almanara.edms.common.exception;

import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.hibernate.JDBCException;

/**
 * Tells whether a failure is PostgreSQL's {@code lock_not_available} (SQLSTATE {@code 55P03}: a lock wait expired
 * under {@code lock_timeout}, or {@code NOWAIT} could not take the lock), from the SQLSTATE found in the cause chain
 * and never from the exception class. The same lock timeout surfaces as {@code CannotAcquireLockException} on the
 * Spring Data path, {@code jakarta.persistence.PessimisticLockException} on the native {@code EntityManager} paths and
 * {@code UncategorizedSQLException} on the {@code JdbcTemplate} path, so a class check answers differently per path.
 * <p>
 * This is classification only. It starts no retry, decides no retry policy and maps to no item outcome or HTTP
 * status. Other SQLSTATEs (deadlock {@code 40P01}, serialization failure {@code 40001}, statement timeout
 * {@code 57014}) are deliberately not recognised here. It never reads or logs an exception message.
 *
 * <h2>Contract</h2>
 * Two questions, answered differently on purpose:
 * <ul>
 * <li>{@link #sqlState} is <b>diagnostic</b>: the SQLSTATE of the exception the caller actually holds, the first
 * non-blank one found outermost first. It says what the outermost layer reports and can be a wrapper's state. It is
 * never used to decide.</li>
 * <li>{@link #isLockNotAvailable} is the <b>decision</b>. It is true only when the <i>root</i> database error is
 * {@code 55P03} and nothing else: the root is the deepest throwable on the {@link Throwable#getCause()} chain that
 * carries a SQLSTATE (the driver's original error; layers above it only wrap or consequence it). The root's
 * {@code getNextException()} chain belongs to it, so the root states are the root's own state plus those of its next
 * exceptions. The decision is true iff that set is exactly {@code {55P03}}.</li>
 * </ul>
 * Why not outermost: a wrapper can expose a different state than the error it wraps, and then the outermost state
 * would hide a real lock timeout. Why not "any {@code 55P03} anywhere": an outer {@code 55P03} that wraps a different
 * root error (or a root whose next exceptions disagree) is an ambiguous chain, and an ambiguous chain is
 * <b>not</b> classified, so a caller never sees a lock timeout where the evidence is mixed. A false "no" leaves a
 * failure with the handling it has today; a false "yes" would not.
 * <p>
 * Consequences, each pinned by a test: an outer state different from the root's does not matter; an outer
 * {@code 55P03} over a different root is not classified; a follow-on error such as {@code 25P02} (current transaction
 * aborted) is classified as a lock timeout only when the original {@code 55P03} is still in its cause chain. A
 * follow-on error whose cause was dropped cannot be traced back and is not classified.
 *
 * <h2>Bounds and determinism</h2>
 * The cause chain is walked from the outermost throwable; each throwable is visited once (a cyclic chain ends where
 * it first repeats, and the deepest state-bearing throwable before that point is the root), and at most
 * {@value #MAX_CAUSE_DEPTH} throwables are examined, and likewise at most {@value #MAX_CAUSE_DEPTH} next exceptions
 * per node. If a limit stops the walk with more chain left, the result is <b>undecidable</b>: {@link #rootSqlStates}
 * is empty and {@link #isLockNotAvailable} is false, rather than a state taken from an arbitrary depth. The walk has
 * no randomness and no dependence on message text, so equal chains give equal answers.
 */
public final class LockNotAvailableClassifier {

    /** PostgreSQL SQLSTATE for lock_not_available. */
    public static final String LOCK_NOT_AVAILABLE = "55P03";

    /** Real chains are a handful of wrappers deep; the bound only protects against a runaway or cyclic chain. */
    private static final int MAX_CAUSE_DEPTH = 32;

    private LockNotAvailableClassifier() {
    }

    /**
     * The decision: true iff the root database error of {@code error} is {@code 55P03} and no other state sits with it
     * (see the class comment). False for null, for a chain without a SQLSTATE and for an undecidable chain.
     */
    public static boolean isLockNotAvailable(Throwable error) {
        return rootSqlStates(error).equals(Set.of(LOCK_NOT_AVAILABLE));
    }

    /**
     * Diagnostic only: the first non-blank SQLSTATE of {@code error}, outermost first (the exception's own state, then
     * its cause chain, with each node's next exceptions after the node). It can be a wrapper's state; do not decide
     * from it. Empty for null, for a chain without a state, and once the {@value #MAX_CAUSE_DEPTH}-throwable limit is
     * reached.
     */
    public static Optional<String> sqlState(Throwable error) {
        if (error == null) {
            return Optional.empty();
        }
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Throwable> queue = new ArrayDeque<>();
        queue.add(error);
        int examined = 0;
        while (!queue.isEmpty() && examined < MAX_CAUSE_DEPTH) {
            Throwable current = queue.poll();
            if (!seen.add(current)) {
                continue;
            }
            examined++;
            String state = ownState(current);
            if (state != null) {
                return Optional.of(state);
            }
            if (current.getCause() != null) {
                queue.add(current.getCause());
            }
            if (current instanceof SQLException sql && sql.getNextException() != null) {
                queue.add(sql.getNextException());
            }
        }
        return Optional.empty();
    }

    /**
     * The root database error's SQLSTATEs, in discovery order and without duplicates: the states of the deepest
     * state-bearing throwable on the cause chain together with its next exceptions. Empty for null, for a chain without
     * a SQLSTATE, and when a limit stopped the walk early (undecidable).
     */
    public static Set<String> rootSqlStates(Throwable error) {
        if (error == null) {
            return Set.of();
        }
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<String> root = new LinkedHashSet<>();
        Throwable current = error;
        int examined = 0;
        while (current != null && seen.add(current)) {
            if (examined == MAX_CAUSE_DEPTH) {
                return Set.of(); // more chain than the bound allows: undecidable
            }
            examined++;
            Set<String> group = groupStates(current);
            if (group == null) {
                return Set.of(); // the next-exception chain exceeded its bound: undecidable
            }
            if (!group.isEmpty()) {
                root = group;
            }
            current = current.getCause();
        }
        return root.isEmpty() ? Set.of() : Collections.unmodifiableSet(root);
    }

    /** The node's own state plus its next exceptions' states; null when the next chain is longer than the bound. */
    private static Set<String> groupStates(Throwable node) {
        Set<String> states = new LinkedHashSet<>();
        String own = ownState(node);
        if (own != null) {
            states.add(own);
        }
        if (node instanceof SQLException sql) {
            Set<Throwable> seenNext = Collections.newSetFromMap(new IdentityHashMap<>());
            seenNext.add(sql);
            List<SQLException> next = new ArrayList<>();
            for (SQLException n = sql.getNextException(); n != null && seenNext.add(n); n = n.getNextException()) {
                if (next.size() == MAX_CAUSE_DEPTH) {
                    return null;
                }
                next.add(n);
            }
            for (SQLException n : next) {
                String state = ownState(n);
                if (state != null) {
                    states.add(state);
                }
            }
        }
        return states;
    }

    /** The throwable's own non-blank SQLSTATE, or null. Only {@link SQLException} and Hibernate's {@link JDBCException} carry one. */
    private static String ownState(Throwable error) {
        String state = null;
        if (error instanceof SQLException sql) {
            state = sql.getSQLState();
        } else if (error instanceof JDBCException jdbc) {
            state = jdbc.getSQLState();
        }
        return state == null || state.isBlank() ? null : state;
    }
}
