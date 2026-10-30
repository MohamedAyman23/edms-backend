package com.almanara.edms.document.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.support.LoopbackContainers;

/**
 * BR-002 wiring: the real {@link DocumentDataAccess} bean (constructor injection of the document repository and the
 * resolver) reads a document's shipment link, and its lazy shipment graph, in its own transaction. With
 * {@code open-in-view=false} and no surrounding transaction, that only works if the lookup is transactional. Runs
 * against a real PostgreSQL; skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class DocumentDataAccessWiringPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import({ JpaAuditingConfig.class, DocumentDataAccess.class, DocumentDataResolver.class,
            DataFetcherService.class })
    static class TestConfig {
    }

    @AfterEach
    void clearLogin() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theBeanIsWiredTransactionalAndEnforcesShipmentDerivedTablesOnARealDocument() {
        runner().run(context -> {
            assertThat(AopUtils.isAopProxy(context.getBean(DocumentDataAccess.class)))
                    .as("requireDocumentDataReadable must run in a transaction").isTrue();
            UUID documentId = seedDocumentOnShipmentWithContainer();
            DocumentDataAccess access = context.getBean(DocumentDataAccess.class);

            loginWith("DOCUMENT_READ", "SHIPMENT_READ"); // the shipment's customer needs CUSTOMER_READ
            assertThatThrownBy(() -> access.requireDocumentDataReadable(documentId))
                    .isInstanceOf(AccessDeniedException.class);

            loginWith("DOCUMENT_READ", "SHIPMENT_READ", "CUSTOMER_READ", "COMPANY_READ");
            assertThatCode(() -> access.requireDocumentDataReadable(documentId)).doesNotThrowAnyException();
        });
    }

    @Test
    void aDocumentWithoutAShipmentNeedsNothingAndLinkingNeedsShipmentRead() {
        runner().run(context -> {
            UUID documentId = seedDocumentWithoutShipment();
            DocumentDataAccess access = context.getBean(DocumentDataAccess.class);

            loginWith("DOCUMENT_READ");
            assertThatCode(() -> access.requireDocumentDataReadable(documentId)).doesNotThrowAnyException();
            assertThatThrownBy(() -> access.requireShipmentLinkAllowed(UUID.randomUUID()))
                    .isInstanceOf(AccessDeniedException.class);

            loginWith("DOCUMENT_READ", "SHIPMENT_READ");
            assertThatCode(() -> access.requireShipmentLinkAllowed(UUID.randomUUID())).doesNotThrowAnyException();
        });
    }

    // ---------------------------------------------------------------- setup and seeding (plain JDBC)

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl()
                                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=edms",
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.schemas=edms",
                        "spring.flyway.create-schemas=true",
                        "spring.flyway.locations=classpath:db/migration",
                        "spring.jpa.hibernate.ddl-auto=none",
                        "spring.jpa.open-in-view=false",
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    private static UUID seedDocumentOnShipmentWithContainer() throws SQLException {
        try (Connection c = connection()) {
            UUID customerId = UUID.randomUUID();
            UUID shipmentId = UUID.randomUUID();
            exec(c, "INSERT INTO edms.customers (id, customer_code, company_name) VALUES (?, ?, 'Acme Ltd')",
                    customerId, "CUST-" + customerId.toString().substring(0, 8));
            exec(c, "INSERT INTO edms.shipments (id, shipment_number, customer_id) VALUES (?, ?, ?)",
                    shipmentId, "SHP-" + shipmentId.toString().substring(0, 8), customerId);
            exec(c, "INSERT INTO edms.containers (shipment_id, container_number) VALUES (?, 'MSCU1234567')",
                    shipmentId);
            return seedDocument(c, shipmentId);
        }
    }

    private static UUID seedDocumentWithoutShipment() throws SQLException {
        try (Connection c = connection()) {
            return seedDocument(c, null);
        }
    }

    private static UUID seedDocument(Connection c, UUID shipmentId) throws SQLException {
        UUID documentId = UUID.randomUUID();
        exec(c, "INSERT INTO edms.document_types (code, name) VALUES ('WIRING_TEST', 'Wiring test')"
                + " ON CONFLICT (code) DO NOTHING");
        exec(c, "INSERT INTO edms.generated_documents (id, document_number, document_type_id, status, file_name,"
                + " storage_key, shipment_id) VALUES (?, ?, (SELECT id FROM edms.document_types WHERE code ="
                + " 'WIRING_TEST'), 'DRAFT', 'f.pdf', 'documents/pending/f.pdf', ?)",
                documentId, "DOC-" + documentId.toString().substring(0, 8), shipmentId);
        return documentId;
    }

    private static void exec(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i], java.sql.Types.OTHER);
            }
            ps.executeUpdate();
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }
}
