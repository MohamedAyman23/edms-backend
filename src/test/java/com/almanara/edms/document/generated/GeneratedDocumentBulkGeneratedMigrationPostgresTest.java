package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.support.LoopbackContainers;

/**
 * Spec 011 V32 (T021): {@code generated_documents.bulk_generated} is {@code BOOLEAN NOT NULL DEFAULT FALSE}. A
 * document that existed before the migration reads {@code false}; an insert that omits the column gets {@code false};
 * an explicit {@code NULL} is rejected; the whole chain applies on a database that already held a document. Skipped
 * (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class GeneratedDocumentBulkGeneratedMigrationPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final UUID TYPE = UUID.randomUUID();
    private static final UUID EXISTING_DOCUMENT = UUID.randomUUID();

    @BeforeAll
    static void migrateThroughV31WithDataThenToLatest() throws SQLException {
        flyway("31").migrate();
        try (Connection c = connect()) {
            execute(c, "INSERT INTO document_types (id, code, name) VALUES ('" + TYPE + "', 'BGM', 'Bulk marker')");
            insertDocument(c, EXISTING_DOCUMENT, "BGM-EXISTING", null);
        }
        flyway(null).migrate();
    }

    @Test
    void aDocumentThatExistedBeforeTheMigrationIsNotBulkGenerated() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT bulk_generated::text FROM generated_documents WHERE id = '"
                    + EXISTING_DOCUMENT + "'")).containsExactly("false");
        }
    }

    @Test
    void theColumnIsABooleanThatIsNotNullAndDefaultsToFalse() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT data_type || '|' || is_nullable || '|' || column_default "
                    + "FROM information_schema.columns WHERE table_schema = 'edms' "
                    + "AND table_name = 'generated_documents' AND column_name = 'bulk_generated'"))
                    .containsExactly("boolean|NO|false");
        }
    }

    @Test
    void anInsertThatOmitsTheColumnGetsFalse() throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = connect()) {
            insertDocument(c, id, "BGM-OMITTED", null);
            assertThat(strings(c, "SELECT bulk_generated::text FROM generated_documents WHERE id = '" + id + "'"))
                    .containsExactly("false");
        }
    }

    @Test
    void anExplicitNullIsRejected() throws SQLException {
        try (Connection c = connect()) {
            assertThatThrownBy(() -> insertDocument(c, UUID.randomUUID(), "BGM-NULL", "NULL"))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23502"));
        }
    }

    @Test
    void anExplicitTrueIsAccepted() throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = connect()) {
            insertDocument(c, id, "BGM-TRUE", "TRUE");
            assertThat(strings(c, "SELECT bulk_generated::text FROM generated_documents WHERE id = '" + id + "'"))
                    .containsExactly("true");
        }
    }

    @Test
    void theWholeChainIsAppliedThroughV32() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT version FROM flyway_schema_history WHERE success = false")).isEmpty();
            assertThat(strings(c, "SELECT version FROM flyway_schema_history WHERE version = '32'"))
                    .containsExactly("32");
            assertThat(strings(c, "SELECT document_number FROM generated_documents WHERE id = '"
                    + EXISTING_DOCUMENT + "'")).containsExactly("BGM-EXISTING");
        }
    }

    /** {@code bulkGeneratedSql} is a SQL literal for the column, or null to omit the column from the insert. */
    private static void insertDocument(Connection c, UUID id, String number, String bulkGeneratedSql)
            throws SQLException {
        String column = bulkGeneratedSql == null ? "" : ", bulk_generated";
        String value = bulkGeneratedSql == null ? "" : ", " + bulkGeneratedSql;
        execute(c, "INSERT INTO generated_documents (id, document_number, document_type_id, status, file_name, "
                + "storage_key" + column + ") VALUES ('" + id + "', '" + number + "', '" + TYPE
                + "', 'DRAFT', 'f.pdf', 'k/" + id + "'" + value + ")");
    }

    private static Flyway flyway(String target) {
        var config = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("edms")
                .createSchemas(true)
                .locations("classpath:db/migration");
        if (target != null) {
            config.target(target);
        }
        return config.load();
    }

    private static Connection connect() throws SQLException {
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms";
        return DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void execute(Connection c, String sql) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.executeUpdate();
        }
    }

    private static List<String> strings(Connection c, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }
}
