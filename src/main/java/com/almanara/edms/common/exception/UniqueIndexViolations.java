package com.almanara.edms.common.exception;

import java.sql.SQLException;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.hibernate.exception.ConstraintViolationException;

/**
 * Tells which unique index a persistence failure violated, so an exception handler can answer for specific indexes
 * only and leave every other violation to its existing answer (BR-039). It never returns or logs the offending value.
 */
public final class UniqueIndexViolations {

    /** The partial unique indexes on ACTIVE customer, supplier and freight forwarder e-mails (V26 to V28). */
    public static final Set<String> PARTNER_EMAIL_INDEXES = Set.of(
            "uk_customers_email_active",
            "uk_suppliers_email_active",
            "uk_freight_forwarders_email_active");

    /**
     * Spec 015: the unique {@code generated_documents.document_number} (V1, PostgreSQL's default constraint name). A
     * violation is a lost race for one number, e.g. two requests registering the same manual number.
     */
    public static final Set<String> DOCUMENT_NUMBER_INDEXES = Set.of("generated_documents_document_number_key");

    /** Spec 015 FR-N10c: two DASHED numbering configurations never share a code (V34). */
    public static final Set<String> NUMBERING_CODE_INDEXES = Set.of("uk_numbering_dashed_code");

    /** PostgreSQL SQLSTATE for unique_violation. */
    private static final String UNIQUE_VIOLATION = "23505";

    private static final Pattern POSTGRES_MESSAGE =
            Pattern.compile("duplicate key value violates unique constraint \"([^\"]+)\"");

    /** The cause chain is short; the bound only protects against a cyclic chain. */
    private static final int MAX_DEPTH = 12;

    private UniqueIndexViolations() {
    }

    /** True when {@code error}, or a cause of it, is a unique violation of one of {@code indexNames} (exact names). */
    public static boolean violatesAnyOf(Throwable error, Set<String> indexNames) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_DEPTH; depth++, current = current.getCause()) {
            if (current instanceof ConstraintViolationException hibernate
                    && matches(hibernate.getConstraintName(), indexNames)) {
                return true;
            }
            if (current instanceof SQLException sql && UNIQUE_VIOLATION.equals(sql.getSQLState())) {
                Matcher m = POSTGRES_MESSAGE.matcher(String.valueOf(sql.getMessage()));
                if (m.find() && matches(m.group(1), indexNames)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Exact match on the index name; a schema prefix ("edms.name") is ignored. */
    private static boolean matches(String name, Set<String> indexNames) {
        if (name == null) {
            return false;
        }
        int dot = name.lastIndexOf('.');
        return indexNames.contains(dot >= 0 ? name.substring(dot + 1) : name);
    }
}
