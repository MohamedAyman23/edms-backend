package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import javax.sql.DataSource;

import org.hibernate.Hibernate;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.numbering.NumberingService;
import com.almanara.edms.support.V1ChainPostgres;

/**
 * Spec 011 FX-06: {@code GeneratedDocumentRepository.findRetryFailedCandidates} against PostgreSQL. A candidate is a
 * FAILED, active, bulk-generated, unsynced document of the shipment; one blocked by a live sibling of its type on the
 * same shipment (active, neither FAILED nor CANCELLED) is left out so it never takes a place in the page. Rows are
 * ordered by type code and then id (PostgreSQL's uuid order, which is the order of the canonical text). Disposable
 * container at the V1-V32 chain ({@link V1ChainPostgres}), bound to the loopback interface only; skipped (not passed)
 * without Docker. Every test uses its own
 * shipment and its own types, so the tests are independent in the shared container.
 */
@Testcontainers(disabledWithoutDocker = true)
class GeneratedDocumentRetryFailedCandidatesPostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    private static final DocumentStatus FAILED = DocumentStatus.FAILED;
    private static final DocumentStatus CANCELLED = DocumentStatus.CANCELLED;
    private static final int PAGE = 50;

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import(JpaAuditingConfig.class)
    static class TestConfig {

        @Bean
        AuditLogService auditLogService() {
            return mock(AuditLogService.class);
        }

        @Bean
        NumberingService numberingService() {
            return mock(NumberingService.class);
        }
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues(V1ChainPostgres.properties(POSTGRES).toArray(String[]::new));
    }

    /** What a test runs against: its jdbc, repository and the shipment it owns. */
    private record Fx(JdbcTemplate jdbc, GeneratedDocumentRepository repository, UUID shipment) {

        List<GeneratedDocument> candidates() {
            return repository.findRetryFailedCandidates(shipment, FAILED, CANCELLED, PageRequest.of(0, PAGE));
        }

        List<UUID> candidateIds() {
            return candidates().stream().map(GeneratedDocument::getId).toList();
        }
    }

    private void inContext(Consumer<Fx> test) {
        runner().run(ctx -> {
            V1ChainPostgres.assertAtTarget(ctx.getBean(DataSource.class));
            JdbcTemplate jdbc = new JdbcTemplate(ctx.getBean(DataSource.class));
            test.accept(new Fx(jdbc, ctx.getBean(GeneratedDocumentRepository.class), shipment(jdbc)));
        });
    }

    // ---- eligibility and the live sibling rule ----

    @Test
    void aFailedBulkUnsyncedActiveCandidateAloneIsReturned() {
        inContext(fx -> {
            UUID type = type(fx.jdbc, "A");
            UUID candidate = document(fx, type, "FAILED", true, true);

            assertThat(fx.candidateIds()).containsExactly(candidate);
        });
    }

    @Test
    void aFailedCandidateWithAProcessingSiblingOfTheSameTypeIsExcluded() {
        inContext(fx -> {
            UUID type = type(fx.jdbc, "A");
            document(fx, type, "FAILED", true, true);
            document(fx, type, "PROCESSING", true, true);

            assertThat(fx.candidateIds()).isEmpty();
        });
    }

    @Test
    void aFailedCandidateWithACompletedSiblingOfTheSameTypeIsExcluded() {
        inContext(fx -> {
            UUID type = type(fx.jdbc, "A");
            document(fx, type, "FAILED", true, true);
            document(fx, type, "COMPLETED", true, true);

            assertThat(fx.candidateIds()).isEmpty();
        });
    }

    @Test
    void aFailedCandidateWithADraftSiblingOfTheSameTypeIsExcluded() {
        inContext(fx -> {
            UUID type = type(fx.jdbc, "A");
            document(fx, type, "FAILED", true, true);
            document(fx, type, "DRAFT", true, true);

            assertThat(fx.candidateIds()).isEmpty();
        });
    }

    @Test
    void aSiblingThatBlocksDoesNotHaveToBeBulkGeneratedOrUnsynced() {
        inContext(fx -> {
            UUID type = type(fx.jdbc, "A");
            document(fx, type, "FAILED", true, true);
            document(fx, type, "COMPLETED", false, false); // a manual, synced document still blocks

            assertThat(fx.candidateIds()).isEmpty();
        });
    }

    @Test
    void anInactiveProcessingSiblingDoesNotBlock() {
        inContext(fx -> {
            UUID type = type(fx.jdbc, "A");
            UUID candidate = document(fx, type, "FAILED", true, true);
            UUID sibling = document(fx, type, "PROCESSING", true, true);
            fx.jdbc.update("update edms.generated_documents set is_active = false where id = ?", sibling);

            assertThat(fx.candidateIds()).containsExactly(candidate);
        });
    }

    @Test
    void aCancelledSiblingDoesNotBlock() {
        inContext(fx -> {
            UUID type = type(fx.jdbc, "A");
            UUID candidate = document(fx, type, "FAILED", true, true);
            document(fx, type, "CANCELLED", true, true);

            assertThat(fx.candidateIds()).containsExactly(candidate);
        });
    }

    @Test
    void twoFailedCandidatesOfOneTypeAreBothReturnedOrderedById() {
        inContext(fx -> {
            UUID type = type(fx.jdbc, "A");
            UUID first = document(fx, type, "FAILED", true, true);
            UUID second = document(fx, type, "FAILED", true, true);

            assertThat(fx.candidateIds()).containsExactlyElementsOf(sortedByStoredOrder(first, second));
        });
    }

    @Test
    void aProcessingDocumentOfAnotherTypeDoesNotBlock() {
        inContext(fx -> {
            UUID type = type(fx.jdbc, "A");
            UUID other = type(fx.jdbc, "B");
            UUID candidate = document(fx, type, "FAILED", true, true);
            document(fx, other, "PROCESSING", true, true);

            assertThat(fx.candidateIds()).containsExactly(candidate);
        });
    }

    @Test
    void aProcessingSiblingOfTheSameTypeOnAnotherShipmentDoesNotBlock() {
        inContext(fx -> {
            UUID type = type(fx.jdbc, "A");
            UUID candidate = document(fx, type, "FAILED", true, true);
            Fx elsewhere = new Fx(fx.jdbc, fx.repository, shipment(fx.jdbc));
            document(elsewhere, type, "PROCESSING", true, true);

            assertThat(fx.candidateIds()).containsExactly(candidate);
        });
    }

    @Test
    void documentsThatAreNotEligibleAreNotReturned() {
        inContext(fx -> {
            UUID type = type(fx.jdbc, "A");
            UUID candidate = document(fx, type, "FAILED", true, true);
            document(fx, type, "FAILED", false, true); // manual
            document(fx, type, "FAILED", true, false); // synced
            UUID inactive = document(fx, type, "FAILED", true, true);
            fx.jdbc.update("update edms.generated_documents set is_active = false where id = ?", inactive);
            document(new Fx(fx.jdbc, fx.repository, shipment(fx.jdbc)), type, "FAILED", true, true); // another shipment

            assertThat(fx.candidateIds()).containsExactly(candidate);
        });
    }

    @Test
    void theTypeIsFetchedWithTheDocument() {
        inContext(fx -> {
            UUID type = type(fx.jdbc, "A");
            document(fx, type, "FAILED", true, true);

            List<GeneratedDocument> result = fx.candidates();

            assertThat(result).hasSize(1);
            assertThat(Hibernate.isInitialized(result.get(0).getDocumentType())).isTrue();
            assertThat(result.get(0).getDocumentType().getId()).isEqualTo(type);
        });
    }

    // ---- order and bound ----

    @Test
    void thePageHoldsTheFirstFiftyByTypeCodeThenId() {
        inContext(fx -> {
            String tag = tag();
            List<UUID> expected = new ArrayList<>();
            for (int i = 0; i < PAGE + 1; i++) {
                expected.add(document(fx, typeWithCode(fx.jdbc, tag + String.format("%02d", i)), "FAILED", true, true));
            }

            assertThat(fx.candidateIds()).containsExactlyElementsOf(expected.subList(0, PAGE));
        });
    }

    @Test
    void aBlockedCandidateWhoseTypeSortsFirstTakesNoPlaceInThePage() {
        inContext(fx -> {
            String tag = tag();
            UUID blockedType = typeWithCode(fx.jdbc, tag + "00");
            document(fx, blockedType, "FAILED", true, true);
            document(fx, blockedType, "PROCESSING", true, true);
            List<UUID> expected = new ArrayList<>();
            for (int i = 1; i <= PAGE + 1; i++) {
                expected.add(document(fx, typeWithCode(fx.jdbc, tag + String.format("%02d", i)), "FAILED", true, true));
            }

            assertThat(fx.candidateIds()).containsExactlyElementsOf(expected.subList(0, PAGE));
        });
    }

    // ---- fixtures ----

    private static String tag() {
        return UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    /** PostgreSQL orders uuids byte by byte, which is the order of their canonical lower-case text. */
    private static List<UUID> sortedByStoredOrder(UUID... ids) {
        return List.of(ids).stream().sorted(Comparator.comparing(UUID::toString)).toList();
    }

    /** A fresh customer and shipment (the only NOT NULL parents the shipment needs). */
    private static UUID shipment(JdbcTemplate jdbc) {
        UUID customer = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();
        jdbc.update("insert into edms.customers (id, customer_code, company_name) values (?, ?, 'FX06')", customer,
                "C" + customer.toString().substring(0, 8));
        jdbc.update("insert into edms.shipments (id, shipment_number, customer_id) values (?, ?, ?)", shipment,
                "S" + shipment.toString().substring(0, 8), customer);
        return shipment;
    }

    private static UUID type(JdbcTemplate jdbc, String suffix) {
        return typeWithCode(jdbc, tag() + suffix);
    }

    private static UUID typeWithCode(JdbcTemplate jdbc, String code) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into edms.document_types (id, code, name) values (?, ?, ?)", id, code, code + " name");
        return id;
    }

    /** An active document of the shipment; the status is the only column a test varies besides the two flags. */
    private static UUID document(Fx fx, UUID type, String status, boolean bulkGenerated, boolean unsynced) {
        UUID id = UUID.randomUUID();
        fx.jdbc.update("""
                insert into edms.generated_documents
                    (id, document_number, document_type_id, shipment_id, status, file_name, storage_key,
                     bulk_generated, synced)
                values (?, ?, ?, ?, ?, 'f.pdf', ?, ?, ?)""", id, id.toString(), type, fx.shipment, status,
                "k/" + id, bulkGenerated, !unsynced);
        return id;
    }
}
