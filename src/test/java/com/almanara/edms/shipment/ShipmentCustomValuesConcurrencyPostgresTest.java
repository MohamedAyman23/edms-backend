package com.almanara.edms.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.web.GlobalExceptionHandler;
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
import com.almanara.edms.shipment.repository.ShipmentRepository;
import com.almanara.edms.shipment.service.ShipmentCustomValuesService;
import com.almanara.edms.shippingline.entity.ShippingLine;
import com.almanara.edms.shippingterm.entity.ShippingTerm;
import com.almanara.edms.support.LoopbackContainers;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.OptimisticLockException;

/**
 * Spec 011 CV (T016): RECORDS what happens when an ordinary shipment edit races a custom-values {@code PUT}; it does
 * not change it. An ordinary {@code ShipmentService.update} (without {@code documentIds}) reads the shipment without a
 * lock and relies on the entity's {@code @Version}. A custom-values {@code PUT} takes the row lock, changes the entity
 * and so bumps that version. If the {@code PUT} commits after the edit has read the shipment and before the edit
 * writes, the edit loses.
 *
 * <p>The interleaving is made deterministic without threads or sleeps: one persistence context reads the shipment (the
 * edit's read), the real {@code ShipmentCustomValuesService} then commits its {@code PUT} in its own transaction, and
 * the first context writes (the edit's write). The resulting failure is an optimistic-lock error; the API has no
 * handler for it (only the shipment-document link paths map it to 409), so it reaches the generic handler, which is
 * recorded here as HTTP 500. If the edit commits first, the {@code PUT} re-reads under the lock and succeeds.
 * Disposable container only; skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class ShipmentCustomValuesConcurrencyPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final UUID CUSTOMER = UUID.randomUUID();

    @Configuration
    @EntityScan(basePackageClasses = { Shipment.class, Customer.class, Consignee.class, NotifyParty.class,
            Port.class, Incoterm.class, ShippingTerm.class, ShippingLine.class, FreightForwarder.class,
            ContainerType.class, GeneratedDocument.class, DocumentType.class, Template.class, Signature.class })
    @EnableJpaRepositories(basePackageClasses = ShipmentRepository.class)
    static class Config {

        @Bean
        AuditLogService auditLogService() {
            return mock(AuditLogService.class);
        }

        @Bean
        ShipmentCustomValuesService shipmentCustomValuesService(ShipmentRepository shipments, AuditLogService audit) {
            return new ShipmentCustomValuesService(shipments, audit);
        }
    }

    @BeforeAll
    static void migrateToLatest() throws SQLException {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("edms").createSchemas(true).locations("classpath:db/migration").load().migrate();
        try (Connection c = connect()) {
            execute(c, "INSERT INTO customers (id, customer_code, company_name) VALUES ('" + CUSTOMER
                    + "', 'CC-C', 'Concurrency customer')");
        }
    }

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, HibernateJpaAutoConfiguration.class,
                        DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(Config.class)
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.enabled=false",
                        "spring.jpa.hibernate.ddl-auto=validate",
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    @Test
    void anEditThatReadBeforeTheCustomValuesPutCommittedLosesAndTheApiAnswers500() {
        runner().run(ctx -> {
            assertThat(ctx).hasNotFailed();
            ShipmentCustomValuesService customValues = ctx.getBean(ShipmentCustomValuesService.class);
            EntityManagerFactory emf = ctx.getBean(EntityManagerFactory.class);
            UUID id = newShipment();
            assertThat(version(id)).isZero();

            EntityManager editor = emf.createEntityManager();
            try {
                editor.getTransaction().begin();
                Shipment read = editor.find(Shipment.class, id); // the edit reads, without a lock
                customValues.replace(id, Map.of("consigneeRef", "ABC-1")); // the PUT locks, writes and commits
                assertThat(version(id)).as("a custom-values PUT bumps the shipment version").isEqualTo(1);

                read.setVessel("edited");
                OptimisticLockException lost = (OptimisticLockException) catchThrowable(editor::flush);
                assertThat(lost).as("the stale edit loses on the version").isNotNull();

                ObjectOptimisticLockingFailureException translated = (ObjectOptimisticLockingFailureException)
                        EntityManagerFactoryUtils.convertJpaAccessExceptionIfPossible(lost);
                assertThat(translated).isNotNull();
                // nothing in the API maps it, so it is the generic handler's answer
                var response = new GlobalExceptionHandler().handleGeneric(translated, new MockHttpServletRequest());
                assertThat(response.getStatusCode().value()).isEqualTo(500);
            } finally {
                if (editor.getTransaction().isActive()) {
                    editor.getTransaction().rollback();
                }
                editor.close();
            }
            assertThat(storedValues(id)).contains("consigneeRef").contains("ABC-1");
            assertThat(vessel(id)).as("the losing edit changed nothing").isNull();
        });
    }

    @Test
    void anEditThatCommitsFirstDoesNotStopTheCustomValuesPut() {
        runner().run(ctx -> {
            assertThat(ctx).hasNotFailed();
            ShipmentCustomValuesService customValues = ctx.getBean(ShipmentCustomValuesService.class);
            EntityManagerFactory emf = ctx.getBean(EntityManagerFactory.class);
            UUID id = newShipment();

            EntityManager editor = emf.createEntityManager();
            try {
                editor.getTransaction().begin();
                editor.find(Shipment.class, id).setVessel("edited");
                editor.getTransaction().commit();
            } finally {
                editor.close();
            }
            assertThat(version(id)).isEqualTo(1);

            customValues.replace(id, Map.of("a", "1")); // re-reads the row under its lock: no conflict

            assertThat(vessel(id)).isEqualTo("edited");
            assertThat(storedValues(id)).contains("\"a\"");
            assertThat(version(id)).isEqualTo(2);
        });
    }

    // ---- helpers ----

    private static Throwable catchThrowable(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
        return org.assertj.core.api.Assertions.catchThrowable(callable);
    }

    private static UUID newShipment() throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = connect()) {
            execute(c, "INSERT INTO shipments (id, shipment_number, customer_id) VALUES ('" + id + "', 'CC-"
                    + id.toString().substring(0, 8) + "', '" + CUSTOMER + "')");
        }
        return id;
    }

    private static long version(UUID id) throws SQLException {
        return Long.parseLong(single("SELECT version FROM shipments WHERE id = '" + id + "'"));
    }

    private static String vessel(UUID id) throws SQLException {
        return single("SELECT vessel FROM shipments WHERE id = '" + id + "'");
    }

    private static String storedValues(UUID id) throws SQLException {
        return single("SELECT custom_values FROM shipments WHERE id = '" + id + "'");
    }

    private static String single(String sql) throws SQLException {
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getString(1) : null;
        }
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
}
