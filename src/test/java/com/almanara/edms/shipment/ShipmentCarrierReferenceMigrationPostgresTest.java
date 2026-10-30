package com.almanara.edms.shipment;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.support.LoopbackContainers;

/**
 * Runs V17 (shipment B/L number and booking reference) against a real PostgreSQL.
 * Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentCarrierReferenceMigrationPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> DB = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Test
    void addsBothColumnsAsNullableVarchar100() throws SQLException {
        Flyway.configure()
                .dataSource(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword())
                .schemas("edms")
                .createSchemas(true)
                .locations("classpath:db/migration")
                .load()
                .migrate();

        try (Connection c = DriverManager.getConnection(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword())) {
            assertThat(column(c, "bl_number")).containsExactly("character varying", "100", "YES");
            assertThat(column(c, "booking_reference")).containsExactly("character varying", "100", "YES");
        }
    }

    /** {data_type, character_maximum_length, is_nullable} of an edms.shipments column, or null. */
    private static String[] column(Connection c, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT data_type, character_maximum_length, is_nullable FROM information_schema.columns "
                        + "WHERE table_schema = 'edms' AND table_name = 'shipments' AND column_name = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new String[] { rs.getString(1), rs.getString(2), rs.getString(3) } : null;
            }
        }
    }
}
