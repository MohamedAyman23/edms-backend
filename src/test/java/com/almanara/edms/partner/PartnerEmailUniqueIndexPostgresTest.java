package com.almanara.edms.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.exception.UniqueIndexViolations;
import com.almanara.edms.support.LoopbackContainers;

/**
 * BR-039 (V26 to V28): at most one ACTIVE customer, supplier or freight forwarder per e-mail, exact string match.
 * NULL, empty and blank e-mails (exactly what Java's {@code String.isBlank()} treats as blank, which is what the
 * services skip) are not constrained, and inactive rows may repeat an e-mail. Stored values are never trimmed or
 * normalised, so the comparison stays an exact string match. The violation raised by the real
 * PostgreSQL driver must be recognised by {@link UniqueIndexViolations}, which is what lets the exception handler
 * answer 409. Disposable container only; skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class PartnerEmailUniqueIndexPostgresTest {

    private static final String EMAIL = "shared@example.com";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    /** One entry per table: how to insert a row with the given email and active flag. */
    private enum Table {
        CUSTOMERS("customers", "uk_customers_email_active") {
            @Override
            void insert(Connection c, String email, boolean active) throws SQLException {
                run(c, "INSERT INTO customers (customer_code, company_name, email, is_active) VALUES (?, 'Co', ?, ?)",
                        "C-" + UUID.randomUUID(), email, active);
            }
        },
        SUPPLIERS("suppliers", "uk_suppliers_email_active") {
            @Override
            void insert(Connection c, String email, boolean active) throws SQLException {
                run(c, "INSERT INTO suppliers (supplier_code, company_name, email, is_active) VALUES (?, 'Co', ?, ?)",
                        "S-" + UUID.randomUUID(), email, active);
            }
        },
        FREIGHT_FORWARDERS("freight_forwarders", "uk_freight_forwarders_email_active") {
            @Override
            void insert(Connection c, String email, boolean active) throws SQLException {
                run(c, "INSERT INTO freight_forwarders (company_name, email, is_active) VALUES (?, ?, ?)",
                        "F-" + UUID.randomUUID(), email, active);
            }
        };

        final String table;
        final String index;

        Table(String name, String index) {
            this.table = name;
            this.index = index;
        }

        abstract void insert(Connection c, String email, boolean active) throws SQLException;

        private static void run(Connection c, String sql, String first, String email, boolean active)
                throws SQLException {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, first);
                ps.setString(2, email);
                ps.setBoolean(3, active);
                ps.executeUpdate();
            }
        }
    }

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("edms").createSchemas(true).locations("classpath:db/migration").load().migrate();
    }

    @BeforeEach
    void clean() throws SQLException {
        try (Connection c = connect()) {
            for (Table t : Table.values()) {
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + t.table)) {
                    ps.executeUpdate();
                }
            }
        }
    }

    private static Connection connect() throws SQLException {
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms";
        return DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void deactivateAll(Connection c, Table t) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE " + t.table + " SET is_active = FALSE")) {
            ps.executeUpdate();
        }
    }

    @Test
    void twoActiveRowsWithTheSameEmailAreRejectedAndTheViolationIsRecognised() throws SQLException {
        for (Table t : Table.values()) {
            try (Connection c = connect()) {
                t.insert(c, EMAIL, true);
                assertThatThrownBy(() -> t.insert(c, EMAIL, true))
                        .as(t.table)
                        .isInstanceOfSatisfying(SQLException.class, e -> {
                            assertThat(e.getSQLState()).isEqualTo("23505");
                            assertThat(UniqueIndexViolations.violatesAnyOf(e, UniqueIndexViolations.PARTNER_EMAIL_INDEXES))
                                    .as("the driver's message names " + t.index).isTrue();
                            assertThat(UniqueIndexViolations.violatesAnyOf(e, java.util.Set.of(t.index))).isTrue();
                        });
            }
        }
    }

    @Test
    void anInactiveAndAnActiveRowMayShareAnEmail() throws SQLException {
        for (Table t : Table.values()) {
            try (Connection c = connect()) {
                t.insert(c, EMAIL, false);
                assertThatCode(() -> t.insert(c, EMAIL, true)).as(t.table).doesNotThrowAnyException();
            }
        }
    }

    @Test
    void severalInactiveRowsMayShareAnEmail() throws SQLException {
        for (Table t : Table.values()) {
            try (Connection c = connect()) {
                t.insert(c, EMAIL, false);
                assertThatCode(() -> t.insert(c, EMAIL, false)).as(t.table).doesNotThrowAnyException();
            }
        }
    }

    @Test
    void nullAndEmptyEmailsAreNotConstrained() throws SQLException {
        for (Table t : Table.values()) {
            try (Connection c = connect()) {
                t.insert(c, null, true);
                t.insert(c, null, true);
                t.insert(c, "", true);
                assertThatCode(() -> t.insert(c, "", true)).as(t.table).doesNotThrowAnyException();
            }
        }
    }

    /** Builds a string from code points: no unicode escapes in source (javac decodes them before lexing). */
    private static String str(int... codePoints) {
        return new String(codePoints, 0, codePoints.length);
    }

    /** What the services skip: String.isBlank() is true. Two active rows may both hold such a value. */
    private static final List<String> BLANK = List.of(
            str(0x20), str(0x20, 0x20, 0x20), str(0x09), str(0x0A), str(0x0D, 0x0A), str(0x0B), str(0x0C), str(0x1C),
            str(0x1F), str(0x1680), str(0x2000), str(0x2003), str(0x2006), str(0x2008), str(0x200A), str(0x2028),
            str(0x2029), str(0x205F), str(0x3000), str(0x20, 0x09, 0x3000, 0x20, 0x0A));

    /** Not blank for String.isBlank() (non-breaking spaces, zero-width space) or not blank at all: services validate these. */
    private static final List<String> NOT_BLANK = List.of(
            str(0xA0), str(0x2007), str(0x202F), str(0x20, 'a', 0x20), str('a', 0x20), str(0x200B), str('.'));

    @Test
    void blankEmailsAreNotConstrained() throws SQLException {
        for (String blank : BLANK) {
            assertThat(blank.isBlank()).as("test data must be blank for Java: " + blank.codePoints().boxed().toList())
                    .isTrue();
        }
        for (Table t : Table.values()) {
            try (Connection c = connect()) {
                for (String blank : BLANK) {
                    t.insert(c, blank, true);
                    assertThatCode(() -> t.insert(c, blank, true)).as(t.table + " " + blank.codePoints().boxed().toList())
                            .doesNotThrowAnyException();
                }
            }
        }
    }

    @Test
    void emailsThatAreNotBlankForJavaStillConflictWhenIdentical() throws SQLException {
        for (String value : NOT_BLANK) {
            assertThat(value.isBlank()).as("test data must be non-blank for Java: " + value.codePoints().boxed().toList())
                    .isFalse();
        }
        for (Table t : Table.values()) {
            for (String value : NOT_BLANK) {
                try (Connection c = connect()) {
                    t.insert(c, value, true);
                    assertThatThrownBy(() -> t.insert(c, value, true))
                            .as(t.table + " " + value.codePoints().boxed().toList())
                            .isInstanceOfSatisfying(SQLException.class, e -> {
                                assertThat(e.getSQLState()).isEqualTo("23505");
                                assertThat(UniqueIndexViolations.violatesAnyOf(e, java.util.Set.of(t.index))).isTrue();
                            });
                }
                clean();
            }
        }
    }

    @Test
    void storedValuesAreNotTrimmedSoTheMatchStaysExact() throws SQLException {
        for (Table t : Table.values()) {
            try (Connection c = connect()) {
                t.insert(c, "a@example.com", true);
                // a padded value is a different string: allowed, exactly as the service's exact-match check treats it
                assertThatCode(() -> t.insert(c, " a@example.com", true)).as(t.table).doesNotThrowAnyException();
                assertThatCode(() -> t.insert(c, "a@example.com ", true)).as(t.table).doesNotThrowAnyException();
            }
        }
    }

    /** The regex literal of the index predicate, as PostgreSQL stored it. */
    private static String predicateRegex(Connection c, String index) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT indexdef FROM pg_indexes WHERE schemaname = 'edms' AND indexname = ?")) {
            ps.setString(1, index);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).as(index).isTrue();
                String definition = rs.getString(1);
                Matcher m = Pattern.compile("!~ '(.*?)'::text").matcher(definition);
                assertThat(m.find()).as(definition).isTrue();
                return m.group(1).replace("\\\\", "\\");
            }
        }
    }

    @Test
    void thePredicateExcludesExactlyTheCodePointsJavaTreatsAsBlankOverTheWholeBmp() throws SQLException {
        List<Integer> expected = IntStream.rangeClosed(1, 0xFFFF)
                .filter(cp -> cp < 0xD800 || cp > 0xDFFF) // lone surrogates cannot be stored in UTF-8 text
                .filter(cp -> new String(Character.toChars(cp)).isBlank())
                .boxed().toList();
        assertThat(expected).as("sanity: Java's whitespace set is not empty").isNotEmpty();

        try (Connection c = connect()) {
            String regex = null;
            for (Table t : Table.values()) {
                String found = predicateRegex(c, t.index);
                if (regex == null) {
                    regex = found;
                }
                assertThat(found).as("all three indexes use the same predicate").isEqualTo(regex);
            }
            List<Integer> matched = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT g FROM generate_series(1, 65535) g "
                    + "WHERE g NOT BETWEEN 55296 AND 57343 AND chr(g) ~ '" + regex + "' ORDER BY g");
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    matched.add(rs.getInt(1));
                }
            }
            assertThat(matched).isEqualTo(expected);
        }
    }

    @Test
    void theMatchIsExactSoADifferentCaseIsADifferentEmail() throws SQLException {
        for (Table t : Table.values()) {
            try (Connection c = connect()) {
                t.insert(c, "Shared@Example.com", true);
                assertThatCode(() -> t.insert(c, "shared@example.com", true)).as(t.table).doesNotThrowAnyException();
            }
        }
    }

    @Test
    void deactivatingTheActiveRowFreesTheEmailForANewActiveRow() throws SQLException {
        for (Table t : Table.values()) {
            try (Connection c = connect()) {
                t.insert(c, EMAIL, true);
                deactivateAll(c, t);
                assertThatCode(() -> t.insert(c, EMAIL, true)).as(t.table).doesNotThrowAnyException();
            }
        }
    }
}
