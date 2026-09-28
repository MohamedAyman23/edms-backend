package com.almanara.edms.document.numbering;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Runs against PostgreSQL when EDMS_TEST_JDBC_URL is set; uses an isolated schema. */
class NumberingMigrationPostgresTest {

    private Connection connection;
    private String schema;

    @BeforeEach
    void createLegacySchema() throws Exception {
        String url = System.getenv("EDMS_TEST_JDBC_URL");
        assumeTrue(url != null && !url.isBlank(), "Set EDMS_TEST_JDBC_URL to run PostgreSQL migration tests");
        connection = DriverManager.getConnection(url,
                System.getenv().getOrDefault("EDMS_TEST_JDBC_USER", "postgres"),
                System.getenv().getOrDefault("EDMS_TEST_JDBC_PASSWORD", "postgres"));
        schema = "numbering_migration_" + UUID.randomUUID().toString().replace("-", "");
        execute("CREATE SCHEMA " + schema);
        // Use the real legacy schema without touching the application's edms schema.
        execute(resource("V1__initial_schema.sql")
                .replace("CREATE SCHEMA IF NOT EXISTS edms;", "")
                .replace("SET search_path TO edms;", "SET search_path TO " + schema + ";"));
    }

    @AfterEach
    void dropIsolatedSchema() throws SQLException {
        if (connection != null) {
            try {
                if (!connection.getAutoCommit()) {
                    connection.rollback();
                    connection.setAutoCommit(true);
                }
                execute("DROP SCHEMA " + schema + " CASCADE");
            } finally {
                connection.close();
            }
        }
    }

    @Test
    void preservesUnusedCustomStartAndConvertsLegacyCountersWithoutResetting() throws Exception {
        UUID unused = configuration("UNUSED", null, "YEARLY", 0, 100);
        UUID never = configuration("NEVER", null, "NEVER", 41, 1);
        UUID yearly = configuration("YEAR", null, "YEARLY", 99, 1);
        UUID monthly = configuration("MONTH", null, "MONTHLY", 9, 1);

        migrate();

        assertCounter(unused, 0, 100);
        assertCounter(never, 42, 1);
        assertCounter(yearly, 100, 1);
        assertCounter(monthly, 10, 1);
    }

    @Test
    void recoversIssuedHighWaterAndMatchesAffixesLiterallyIncludingDeletedDocuments() throws Exception {
        UUID config = configuration("I.[", "+", "NEVER", 4, 1);
        document(config, "I.[+000042", false);
        document(config, "Ixx+999999", true); // Regex-like prefixes must remain literal.
        document(config, "I.[+999999X", true);
        document(config, "I.[+99999", true); // Shorter than legacy padding.

        UUID other = configuration("OTHER", null, "NEVER", 0, 1);
        document(other, "I.[+999998", true); // Same prefix, different document type.

        migrate();

        assertCounter(config, 42, 1);
        assertCounter(other, 0, 1);
    }

    @Test
    void understandsLegacyYearlyAndMonthlyFormatsAndBlankSuffixes() throws Exception {
        UUID yearly = configuration("INV", "-", "YEARLY", 3, 1);
        document(yearly, "INV-26001234", true);
        document(yearly, "INV-25000500", false);
        UUID monthly = configuration("MON", null, "MONTHLY", 3, 1);
        document(monthly, "MON000017", true); // Legacy MONTHLY did not include a date.
        UUID blankSuffix = configuration("BLANK", " \t", "NEVER", 0, 1);
        document(blankSuffix, "BLANK000003", true);
        UUID beyondPadding = configuration("LONG", null, "NEVER", 0, 1);
        document(beyondPadding, "LONG1234567", true);

        migrate();

        assertCounter(yearly, 1234, 1);
        assertCounter(monthly, 17, 1);
        assertCounter(blankSuffix, 3, 1);
        assertCounter(beyondPadding, 1234567, 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void overflowingCountersOrIssuedNumbersAbortTheMigration(boolean overflowingDocument) throws Exception {
        long oldCounter = overflowingDocument ? 0 : Long.MAX_VALUE;
        UUID config = configuration("MAX", null, "NEVER", oldCounter, 1);
        if (overflowingDocument) {
            document(config, "MAX9223372036854775808", true);
        }
        connection.setAutoCommit(false); // Flyway runs PostgreSQL migrations transactionally.

        SQLException failure = assertThrows(SQLException.class, this::migrate);

        assertEquals("22003", failure.getSQLState());
        connection.rollback();
        connection.setAutoCommit(true);
        try (var statement = connection.prepareStatement(
                "SELECT current_sequence FROM numbering_configurations WHERE id = ?")) {
            statement.setObject(1, config);
            try (var rows = statement.executeQuery()) {
                rows.next();
                assertEquals(oldCounter, rows.getLong(1));
            }
        }
        try (var statement = connection.prepareStatement("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = ? AND table_name = 'numbering_configurations'
                  AND column_name = 'sequence_period'
                """)) {
            statement.setString(1, schema);
            try (var rows = statement.executeQuery()) {
                rows.next();
                assertEquals(0, rows.getInt(1));
            }
        }
    }

    private UUID configuration(String prefix, String suffix, String policy, long current, long start)
            throws SQLException {
        UUID type = UUID.randomUUID();
        try (var statement = connection.prepareStatement(
                "INSERT INTO document_types (id, code, name) VALUES (?, ?, ?)")) {
            statement.setObject(1, type);
            statement.setString(2, prefix);
            statement.setString(3, prefix);
            statement.executeUpdate();
        }
        UUID id = UUID.randomUUID();
        try (var statement = connection.prepareStatement("""
                INSERT INTO numbering_configurations
                  (id, document_type_id, prefix, suffix, reset_policy, current_sequence, sequence_start)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """)) {
            statement.setObject(1, id);
            statement.setObject(2, type);
            statement.setString(3, prefix);
            statement.setString(4, suffix);
            statement.setString(5, policy);
            statement.setLong(6, current);
            statement.setLong(7, start);
            statement.executeUpdate();
        }
        return id;
    }

    private void document(UUID configurationId, String number, boolean active) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO generated_documents
                  (document_number, document_type_id, status, file_name, storage_key, is_active)
                SELECT ?, document_type_id, 'DRAFT', 'fixture.pdf', 'fixture', ?
                FROM numbering_configurations WHERE id = ?
                """)) {
            statement.setString(1, number);
            statement.setBoolean(2, active);
            statement.setObject(3, configurationId);
            statement.executeUpdate();
        }
    }

    private void assertCounter(UUID config, long expected, long expectedStart) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT current_sequence, sequence_start, sequence_period
                FROM numbering_configurations WHERE id = ?
                """)) {
            statement.setObject(1, config);
            try (var rows = statement.executeQuery()) {
                rows.next();
                assertEquals(expected, rows.getLong("current_sequence"));
                assertEquals(expectedStart, rows.getLong("sequence_start"));
                assertNull(rows.getString("sequence_period"));
            }
        }
    }

    private void migrate() throws IOException, SQLException {
        execute(resource("V12__track_numbering_period.sql"));
    }

    private void execute(String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private String resource(String name) throws IOException {
        try (var stream = getClass().getResourceAsStream("/db/migration/" + name)) {
            if (stream == null) {
                throw new IOException("Missing migration: " + name);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
