package com.almanara.edms.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.support.LoopbackContainers;

/**
 * V37 (government_files -> shipments becomes ON DELETE RESTRICT) and V38 (storage-cleanup claim, verification and
 * retention columns) on disposable PostgreSQL databases bound to 127.0.0.1, never the dev database or any persistent
 * environment. Each case creates its own database, migrates it to V36, adds data, then migrates on. The application
 * purge path through V38 is covered by GovernmentFileLifecycleIT. Skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
class GovernmentFileStorageMigrationPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(
            new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final String FK_DEFINITIONS = """
            SELECT c.conrelid::regclass || '.' || c.conname || ' ' || pg_get_constraintdef(c.oid)
            FROM pg_constraint c JOIN pg_namespace n ON n.oid = c.connamespace
            WHERE n.nspname = 'edms' AND c.contype = 'f' ORDER BY 1""";

    /** A fresh database migrated to {@code target}; its JDBC URL. */
    private static String database(String target) throws SQLException {
        String name = "gf_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        try (Connection admin = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword()); Statement st = admin.createStatement()) {
            st.execute("CREATE DATABASE " + name);
        }
        String url = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + name);
        flyway(url, target).migrate();
        return url;
    }

    private static Flyway flyway(String url, String target) {
        var config = Flyway.configure().dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("edms").createSchemas(true).locations("classpath:db/migration");
        if (target != null) {
            config.target(target);
        }
        return config.load();
    }

    private static Connection connect(String url) throws SQLException {
        return DriverManager.getConnection(url + (url.contains("?") ? "&" : "?") + "currentSchema=edms",
                POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static List<String> rows(Connection c, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }

    private static void execute(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    /** A shipment with two government files (one soft-deleted) and a V36 cleanup row; the shipment id. */
    private static UUID seed(Connection c, String code) throws SQLException {
        UUID customer = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        execute(c, "INSERT INTO customers(id, customer_code, company_name) VALUES ('" + customer + "', 'C-" + code
                + "', 'Customer " + code + "')");
        execute(c, "INSERT INTO shipments(id, shipment_number, customer_id) VALUES ('" + shipment + "', 'S-" + code
                + "', '" + customer + "')");
        execute(c, "INSERT INTO government_files(shipment_id, file_name, storage_key, file_type, is_active) VALUES "
                + "('" + shipment + "', 'a.pdf', 'k/" + code + "/a', 'PDF', true), "
                + "('" + shipment + "', 'b.pdf', 'k/" + code + "/b', 'PDF', false)");
        execute(c, "INSERT INTO government_file_storage_cleanups(storage_key, shipment_id, reason) VALUES ('k/" + code
                + "/old', '" + shipment + "', 'SHIPMENT_PURGE')");
        return shipment;
    }

    @Test
    void v37MakesTheForeignKeyRestrictAndKeepsEveryRowAndEveryOtherForeignKey() throws SQLException {
        String url = database("36");
        UUID shipment;
        List<String> before;
        List<String> filesBefore;
        try (Connection c = connect(url)) {
            shipment = seed(c, "keep");
            before = rows(c, FK_DEFINITIONS);
            filesBefore = rows(c, "SELECT id || ':' || storage_key || ':' || is_active FROM government_files ORDER BY id");
            assertThat(rows(c, "SELECT confdeltype FROM pg_constraint WHERE conname = 'government_files_shipment_id_fkey'"))
                    .containsExactly("c");
        }

        flyway(url, null).migrate();

        try (Connection c = connect(url)) {
            assertThat(rows(c, "SELECT max(version::int) FROM flyway_schema_history WHERE success")).containsExactly(
                    "38");
            assertThat(rows(c, "SELECT confdeltype FROM pg_constraint WHERE conname = 'government_files_shipment_id_fkey'"))
                    .containsExactly("r");
            List<String> after = rows(c, FK_DEFINITIONS);
            String changedBefore = "government_files.government_files_shipment_id_fkey FOREIGN KEY (shipment_id) "
                    + "REFERENCES shipments(id) ON DELETE CASCADE";
            String changedAfter = "government_files.government_files_shipment_id_fkey FOREIGN KEY (shipment_id) "
                    + "REFERENCES shipments(id) ON DELETE RESTRICT";
            assertThat(before).contains(changedBefore);
            assertThat(after).contains(changedAfter);
            List<String> othersBefore = new ArrayList<>(before);
            othersBefore.remove(changedBefore);
            List<String> othersAfter = new ArrayList<>(after);
            othersAfter.remove(changedAfter);
            assertThat(othersAfter).as("every other foreign key unchanged").isEqualTo(othersBefore);

            assertThat(rows(c, "SELECT id || ':' || storage_key || ':' || is_active FROM government_files ORDER BY id"))
                    .as("file rows preserved").isEqualTo(filesBefore);
            assertThat(rows(c, "SELECT status || ':' || attempts || ':' || late_objects || ':' "
                    + "|| coalesce(claim_token::text, '-') || ':' || coalesce(deleted_at::text, '-') "
                    + "FROM government_file_storage_cleanups")).as("V36 cleanup row preserved with V38 defaults")
                    .containsExactly("PENDING:0:0:-:-");
            assertThat(rows(c, "SELECT count(*) FROM shipments WHERE id = '" + shipment + "'")).containsExactly("1");
        }
    }

    /** L4: a shipment with government files can no longer be deleted directly; one without files still can. */
    @Test
    void aShipmentWithGovernmentFilesCannotBeDeletedDirectly() throws SQLException {
        String url = database(null);
        try (Connection c = connect(url)) {
            UUID withFiles = seed(c, "direct");
            assertThatThrownBy(() -> execute(c, "DELETE FROM shipments WHERE id = '" + withFiles + "'"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("government_files_shipment_id_fkey")
                    .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("23503"));
            assertThat(rows(c, "SELECT count(*) FROM government_files WHERE shipment_id = '" + withFiles + "'"))
                    .containsExactly("2");

            // the supported order: the file rows first (their cleanups recorded in the same transaction), then the
            // shipment
            c.setAutoCommit(false);
            execute(c, "INSERT INTO government_file_storage_cleanups(storage_key, shipment_id, reason) "
                    + "SELECT storage_key, shipment_id, 'SHIPMENT_PURGE' FROM government_files WHERE shipment_id = '"
                    + withFiles + "'");
            execute(c, "DELETE FROM government_files WHERE shipment_id = '" + withFiles + "'");
            execute(c, "DELETE FROM shipments WHERE id = '" + withFiles + "'");
            c.commit();
            assertThat(rows(c, "SELECT count(*) FROM government_file_storage_cleanups WHERE shipment_id = '"
                    + withFiles + "' AND reason = 'SHIPMENT_PURGE'")).containsExactly("3");
        }
    }

    /**
     * Failure behaviour: a database whose foreign key is not the V1 one (here already changed by hand) stops V37 with
     * a message naming it, and Flyway rolls the migration back completely; nothing after V36 is applied.
     */
    @Test
    void anUnexpectedForeignKeyStopsV37WithoutChangingAnything() throws SQLException {
        String url = database("36");
        try (Connection c = connect(url)) {
            execute(c, "ALTER TABLE government_files DROP CONSTRAINT government_files_shipment_id_fkey, "
                    + "ADD CONSTRAINT government_files_shipment_id_fkey FOREIGN KEY (shipment_id) "
                    + "REFERENCES shipments(id) ON DELETE SET NULL");
        }

        assertThatThrownBy(() -> flyway(url, null).migrate()).isInstanceOf(FlywayException.class)
                .hasMessageContaining("V37: unexpected foreign key government_files_shipment_id_fkey");

        try (Connection c = connect(url)) {
            assertThat(rows(c, "SELECT confdeltype FROM pg_constraint WHERE conname = 'government_files_shipment_id_fkey'"))
                    .as("left as it was").containsExactly("n");
            assertThat(rows(c, "SELECT max(version::int) FROM flyway_schema_history WHERE success")).containsExactly(
                    "36");
            assertThat(rows(c, "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'edms' "
                    + "AND table_name = 'government_file_storage_cleanups' AND column_name = 'claim_token'"))
                    .as("V38 not applied").containsExactly("0");
        }
    }

    /**
     * The lock modes V37's ALTER TABLE takes, for the rehearsal plan: its statement runs in a transaction on a V36
     * database, the transaction's relation locks are read from pg_locks, then it is rolled back.
     */
    @Test
    void v37LockModesAreKnown() throws SQLException {
        String url = database("36");
        try (Connection c = connect(url)) {
            c.setAutoCommit(false);
            execute(c, "ALTER TABLE government_files DROP CONSTRAINT government_files_shipment_id_fkey, "
                    + "ADD CONSTRAINT government_files_shipment_id_fkey FOREIGN KEY (shipment_id) "
                    + "REFERENCES shipments(id) ON DELETE RESTRICT");
            List<String> locks = rows(c, """
                    SELECT c.relname || '=' || string_agg(l.mode, ',' ORDER BY l.mode)
                    FROM pg_locks l JOIN pg_class c ON c.oid = l.relation
                    WHERE l.pid = pg_backend_pid() AND c.relname IN ('government_files', 'shipments')
                    GROUP BY c.relname ORDER BY c.relname""");
            c.rollback();
            System.out.println("V37 lock modes: " + locks);
            assertThat(locks).anySatisfy(l -> assertThat(l).startsWith("government_files=")
                    .contains("AccessExclusiveLock"));
            // dropping the old FK drops its triggers on shipments: the whole table is locked, reads included
            assertThat(locks).anySatisfy(l -> assertThat(l).startsWith("shipments=")
                    .contains("AccessExclusiveLock"));
        }
    }

    @Test
    void v38AcceptsUploadIntentsAndRefusesInconsistentClaims() throws SQLException {
        String url = database(null);
        try (Connection c = connect(url)) {
            execute(c, "INSERT INTO government_file_storage_cleanups(storage_key, reason) VALUES ('i', 'UPLOAD_INTENT')");
            assertThatThrownBy(() -> execute(c, "INSERT INTO government_file_storage_cleanups(storage_key, reason, "
                    + "status, outcome, completed_at, claim_token) VALUES ('x', 'SHIPMENT_PURGE', 'COMPLETED', "
                    + "'DELETED', now(), gen_random_uuid())")).hasMessageContaining("ck_gf_cleanups_claim");
            assertThatThrownBy(() -> execute(c, "INSERT INTO government_file_storage_cleanups(storage_key, reason, "
                    + "late_objects) VALUES ('x', 'SHIPMENT_PURGE', -1)")).hasMessageContaining(
                            "ck_gf_cleanups_late_objects");
            assertThatThrownBy(() -> execute(c, "INSERT INTO government_file_storage_cleanups(storage_key, reason) "
                    + "VALUES ('x', 'OTHER')")).hasMessageContaining("ck_gf_cleanups_reason");
            assertThat(rows(c, "SELECT indexdef FROM pg_indexes WHERE schemaname = 'edms' "
                    + "AND indexname = 'idx_gf_cleanups_completed_at'")).singleElement().asString()
                    .contains("(completed_at)").contains("WHERE ((status)::text = 'COMPLETED'::text)");
        }
    }
}
