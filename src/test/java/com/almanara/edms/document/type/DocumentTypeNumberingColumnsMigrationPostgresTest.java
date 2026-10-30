package com.almanara.edms.document.type;

import static org.assertj.core.api.Assertions.assertThat;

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
 * Spec 010 V24: the numbering columns V22 added to document_types are dropped; numbering_configurations is the only
 * numbering store and wins over the discarded type copies. A database migrated through V23 with type values that
 * differ from its configuration ends with the configuration unchanged, the columns and checks gone, and
 * default_template_id kept. Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class DocumentTypeNumberingColumnsMigrationPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final UUID TYPE = UUID.randomUUID();
    private static final UUID CONFIG = UUID.randomUUID();
    private static final UUID TEMPLATE = UUID.randomUUID();

    @BeforeAll
    static void migrateThroughV23ThenToLatest() throws SQLException {
        flyway("23").migrate();
        try (Connection c = connect()) {
            execute(c, "INSERT INTO document_types (id, code, name, numbering_prefix, numbering_suffix, "
                    + "numbering_padding, numbering_sequence_start, reset_policy) "
                    + "VALUES ('" + TYPE + "', 'MIG', 'Migrated', 'TYP', '-T', 9, 7, 'MONTHLY')");
            execute(c, "INSERT INTO numbering_configurations (id, document_type_id, prefix, suffix, sequence_start, "
                    + "current_sequence, padding, reset_policy) "
                    + "VALUES ('" + CONFIG + "', '" + TYPE + "', 'CFG', NULL, 1, 42, 6, 'NEVER')");
            execute(c, "INSERT INTO templates (id, document_type_id, name, format) "
                    + "VALUES ('" + TEMPLATE + "', '" + TYPE + "', 'Default', 'PDF')");
            execute(c, "UPDATE document_types SET default_template_id = '" + TEMPLATE + "' WHERE id = '" + TYPE + "'");
        }
        flyway(null).migrate();
    }

    @Test
    void theDocumentTypeNumberingColumnsAndChecksAreGone() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT column_name FROM information_schema.columns "
                    + "WHERE table_schema = 'edms' AND table_name = 'document_types'"))
                    .doesNotContain("numbering_prefix", "numbering_suffix", "numbering_padding",
                            "numbering_sequence_start", "reset_policy")
                    .contains("default_template_id");
            assertThat(strings(c, "SELECT conname FROM pg_constraint WHERE conrelid = 'edms.document_types'::regclass"))
                    .doesNotContain("chk_document_types_reset_policy", "chk_document_types_numbering_padding",
                            "chk_document_types_numbering_start");
        }
    }

    @Test
    void theConfigurationWinsAndTheDefaultTemplateIsKept() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT prefix || '|' || coalesce(suffix, '') || '|' || padding || '|' "
                    + "|| sequence_start || '|' || current_sequence || '|' || reset_policy "
                    + "FROM numbering_configurations WHERE id = '" + CONFIG + "'"))
                    .containsExactly("CFG||6|1|42|NEVER");
            assertThat(strings(c, "SELECT default_template_id::text FROM document_types WHERE id = '" + TYPE + "'"))
                    .containsExactly(TEMPLATE.toString());
        }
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
