package com.almanara.edms.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.Set;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** BR-039: recognising a violated partner e-mail index from the exception chain, and nothing else. */
class UniqueIndexViolationsTest {

    private static final Set<String> INDEXES = UniqueIndexViolations.PARTNER_EMAIL_INDEXES;

    private static SQLException pg(String index, String state) {
        return new SQLException("ERROR: duplicate key value violates unique constraint \"" + index + "\"\n"
                + "  Detail: Key (email)=(a@example.com) already exists.", state);
    }

    @Test
    void theThreeIndexNamesAreTheOnesTheMigrationsCreate() {
        assertThat(INDEXES).containsExactlyInAnyOrder("uk_customers_email_active", "uk_suppliers_email_active",
                "uk_freight_forwarders_email_active");
    }

    @Test
    void aPostgresUniqueViolationOfAnEmailIndexIsRecognised() {
        for (String index : INDEXES) {
            assertThat(UniqueIndexViolations.violatesAnyOf(
                    new DataIntegrityViolationException("x", pg(index, "23505")), INDEXES)).as(index).isTrue();
        }
    }

    @Test
    void hibernatesConstraintNameIsRecognisedWithoutTheMessage() {
        ConstraintViolationException e = new ConstraintViolationException("x", new SQLException("other", "23505"),
                "uk_suppliers_email_active");
        assertThat(UniqueIndexViolations.violatesAnyOf(new DataIntegrityViolationException("x", e), INDEXES)).isTrue();
    }

    @Test
    void aSchemaQualifiedNameIsRecognised() {
        ConstraintViolationException e = new ConstraintViolationException("x", new SQLException("other", "23505"),
                "edms.uk_customers_email_active");
        assertThat(UniqueIndexViolations.violatesAnyOf(e, INDEXES)).isTrue();
    }

    @Test
    void aDeeplyNestedCauseIsFound() {
        Throwable wrapped = new RuntimeException("a", new RuntimeException("b",
                new DataIntegrityViolationException("c", pg("uk_customers_email_active", "23505"))));
        assertThat(UniqueIndexViolations.violatesAnyOf(wrapped, INDEXES)).isTrue();
    }

    @Test
    void anotherIndexOrConstraintIsNotRecognised() {
        assertThat(UniqueIndexViolations.violatesAnyOf(pg("customers_customer_code_key", "23505"), INDEXES)).isFalse();
        assertThat(UniqueIndexViolations.violatesAnyOf(pg("uk_customers_email_active_old", "23505"), INDEXES)).isFalse();
        assertThat(UniqueIndexViolations.violatesAnyOf(pg("xuk_customers_email_active", "23505"), INDEXES)).isFalse();
    }

    @Test
    void theMessageAloneIsNotEnoughWithoutTheUniqueViolationState() {
        assertThat(UniqueIndexViolations.violatesAnyOf(pg("uk_customers_email_active", "23503"), INDEXES)).isFalse();
        assertThat(UniqueIndexViolations.violatesAnyOf(pg("uk_customers_email_active", null), INDEXES)).isFalse();
    }

    @Test
    void nullAndUnrelatedErrorsAreNotRecognised() {
        assertThat(UniqueIndexViolations.violatesAnyOf(null, INDEXES)).isFalse();
        assertThat(UniqueIndexViolations.violatesAnyOf(new RuntimeException("boom"), INDEXES)).isFalse();
        assertThat(UniqueIndexViolations.violatesAnyOf(new DataIntegrityViolationException("x"), INDEXES)).isFalse();
    }

    @Test
    void aCyclicCauseChainTerminates() {
        RuntimeException a = new RuntimeException("a");
        RuntimeException b = new RuntimeException("b", a);
        a.initCause(b);
        assertThat(UniqueIndexViolations.violatesAnyOf(a, INDEXES)).isFalse();
    }
}
