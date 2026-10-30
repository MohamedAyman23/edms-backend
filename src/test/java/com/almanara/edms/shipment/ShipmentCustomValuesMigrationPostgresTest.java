package com.almanara.edms.shipment;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.consignee.entity.Consignee;
import com.almanara.edms.containertype.entity.ContainerType;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.template.entity.Template;
import com.almanara.edms.document.type.entity.DocumentType;
import com.almanara.edms.freightforwarder.entity.FreightForwarder;
import com.almanara.edms.incoterm.entity.Incoterm;
import com.almanara.edms.notifyparty.entity.NotifyParty;
import com.almanara.edms.port.entity.Port;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shippingline.entity.ShippingLine;
import com.almanara.edms.shippingterm.entity.ShippingTerm;
import com.almanara.edms.support.LoopbackContainers;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/**
 * Spec 011 V31 (T015): {@code shipments.custom_values} is a nullable TEXT column; shipments that existed before the
 * migration keep their data and have no custom values; the {@link Shipment} entity maps the column as {@code
 * customValues} (a {@code Map}) and validates against the migrated schema. The entity is read by name (metamodel and
 * HQL), so this test compiles before the field exists. Skipped (not passed) when Docker is unavailable.
 *
 * <p>Entity validation scans only the entity packages {@code Shipment} reaches through its relations (parties, ports,
 * terms, container types, documents, document types, templates, signatures), not the whole application.
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentCustomValuesMigrationPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID EXISTING_A = UUID.randomUUID();
    private static final UUID EXISTING_B = UUID.randomUUID();
    private static final UUID WITH_VALUES = UUID.randomUUID();
    private static final String JSON = "{\"consigneeRef\":\"ABC-1\",\"notes\":\"line1\\nline2\"}";

    @BeforeAll
    static void migrateThroughV30WithShipmentsThenToLatest() throws SQLException {
        flyway("30").migrate();
        try (Connection c = connect()) {
            execute(c, "INSERT INTO customers (id, customer_code, company_name) VALUES ('" + CUSTOMER
                    + "', 'CV-C', 'Custom values customer')");
            execute(c, "INSERT INTO shipments (id, shipment_number, customer_id, status) VALUES ('" + EXISTING_A
                    + "', 'CV-1', '" + CUSTOMER + "', 'PLANNED')");
            execute(c, "INSERT INTO shipments (id, shipment_number, customer_id, status) VALUES ('" + EXISTING_B
                    + "', 'CV-2', '" + CUSTOMER + "', 'IN_TRANSIT')");
        }
        flyway(null).migrate();
    }

    /** Written only by the tests that need it, so a missing column fails those tests and not the whole class. */
    private static void insertShipmentWithValues() throws SQLException {
        try (Connection c = connect()) {
            execute(c, "INSERT INTO shipments (id, shipment_number, customer_id, custom_values) VALUES ('"
                    + WITH_VALUES + "', 'CV-3', '" + CUSTOMER + "', '" + JSON.replace("'", "''")
                    + "') ON CONFLICT (id) DO NOTHING");
        }
    }

    // ---- the column ----

    @Test
    void customValuesIsANullableTextColumnWithNoDefault() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT data_type || '|' || is_nullable || '|' || coalesce(column_default, '-') "
                    + "FROM information_schema.columns WHERE table_schema = 'edms' AND table_name = 'shipments' "
                    + "AND column_name = 'custom_values'")).containsExactly("text|YES|-");
        }
    }

    @Test
    void shipmentsThatExistedBeforeKeepTheirDataAndHaveNoCustomValues() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT shipment_number || '|' || status || '|' || coalesce(custom_values, 'NULL') "
                    + "FROM shipments WHERE id IN ('" + EXISTING_A + "', '" + EXISTING_B + "') "
                    + "ORDER BY shipment_number")).containsExactly("CV-1|PLANNED|NULL", "CV-2|IN_TRANSIT|NULL");
        }
    }

    @Test
    void aJsonValueRoundTripsThroughTheColumnUnchanged() throws SQLException {
        insertShipmentWithValues();
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT custom_values FROM shipments WHERE id = '" + WITH_VALUES + "'"))
                    .containsExactly(JSON);
        }
    }

    @Test
    void theMigrationLeavesTheDocumentsRuntimeValuesColumnAlone() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT data_type || '|' || is_nullable FROM information_schema.columns "
                    + "WHERE table_schema = 'edms' AND table_name = 'generated_documents' "
                    + "AND column_name = 'runtime_values'")).containsExactly("text|YES");
        }
    }

    @Test
    void theWholeChainIsAppliedAndVersion31IsRecorded() throws SQLException {
        try (Connection c = connect()) {
            assertThat(strings(c, "SELECT version FROM flyway_schema_history WHERE success = false")).isEmpty();
            assertThat(strings(c, "SELECT version FROM flyway_schema_history WHERE version = '31'"))
                    .containsExactly("31");
        }
    }

    // ---- the entity ----

    @Configuration
    @EntityScan(basePackageClasses = { Shipment.class, Customer.class, Consignee.class, NotifyParty.class,
            Port.class, Incoterm.class, ShippingTerm.class, ShippingLine.class, FreightForwarder.class,
            ContainerType.class, GeneratedDocument.class, DocumentType.class, Template.class, Signature.class })
    static class ShipmentEntitiesOnly {
    }

    /** Flyway is off: the database is already migrated, and Hibernate must validate against it as it is. */
    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, HibernateJpaAutoConfiguration.class))
                .withUserConfiguration(ShipmentEntitiesOnly.class)
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.enabled=false",
                        "spring.jpa.hibernate.ddl-auto=validate",
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    @Test
    void theShipmentEntitiesValidateAgainstTheMigratedSchema() {
        runner().run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void shipmentMapsCustomValuesAsAMapAttribute() {
        runner().run(ctx -> {
            assertThat(ctx).hasNotFailed();
            EntityManagerFactory emf = ctx.getBean(EntityManagerFactory.class);
            var attribute = emf.getMetamodel().entity(Shipment.class).getAttributes().stream()
                    .filter(a -> a.getName().equals("customValues")).findFirst();
            assertThat(attribute).as("Shipment.customValues is mapped").isPresent();
            assertThat(attribute.get().getJavaType()).isEqualTo(Map.class);
        });
    }

    @Test
    void theEntityReadsTheColumnThroughTheConverterAndNullMeansNoValues() throws SQLException {
        insertShipmentWithValues();
        runner().run(ctx -> {
            assertThat(ctx).hasNotFailed();
            EntityManagerFactory emf = ctx.getBean(EntityManagerFactory.class);
            try (EntityManager em = emf.createEntityManager()) {
                Object stored = em.createQuery("select s.customValues from Shipment s where s.id = :id", Object.class)
                        .setParameter("id", WITH_VALUES).getSingleResult();
                assertThat(stored).isEqualTo(Map.of("consigneeRef", "ABC-1", "notes", "line1\nline2"));

                Object none = em.createQuery("select s.customValues from Shipment s where s.id = :id", Object.class)
                        .setParameter("id", EXISTING_A).getSingleResult();
                assertThat((Map<?, ?>) none).isNullOrEmpty();
            }
        });
    }

    // ---- helpers ----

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
