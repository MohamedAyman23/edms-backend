package com.almanara.edms.common.outbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.email.delivery.EmailDeliveryMessage;
import com.almanara.edms.support.LoopbackContainers;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * DE-08 and DE-09 against a real PostgreSQL: a failure reason longer than {@code last_error VARCHAR(255)} is stored
 * cut to fit and never rolls back the publish batch, and a FAILED message's {@code updated_at} is its failure time,
 * so the one-hour retry delay counts from the failure. Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class OutboxFailurePersistencePostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final String LONG_REASON = "channel error; " + "x".repeat(1000);

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import(JpaAuditingConfig.class)
    static class TestConfig {
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?")
                                + "currentSchema=edms", // the outbox poll is native SQL with an unqualified table name
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.schemas=edms",
                        "spring.flyway.create-schemas=true",
                        "spring.flyway.locations=classpath:db/migration",
                        "spring.jpa.hibernate.ddl-auto=none",
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    @BeforeEach
    void resetData() throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS edms");
        }
        runner().run(context -> sql("DELETE FROM edms.outbox_messages"));
    }

    // ------------------------------------------------------------ DE-08: the reason fits the column

    @Test
    void anOversizedFailureReasonIsStoredCutToTheColumn() {
        runner().run(context -> {
            UUID id = pendingRow(context.getBean(OutboxRepository.class));

            context.getBean(OutboxRepository.class).markAsFailed(id, LONG_REASON);

            String stored = column(id, "last_error");
            assertThat(stored).hasSize(255).startsWith("channel error; xxx").endsWith("...");
            assertThat(column(id, "status")).isEqualTo("FAILED");
            assertThat(column(id, "attempts")).isEqualTo("1");
        });
    }

    @Test
    void aShortReasonIsStoredUnchangedAndASurrogatePairIsNeverSplit() {
        String emojiAtTheCut = "a".repeat(251) + "😀" + "b".repeat(50); // pair at chars 251-252

        assertThat(OutboxRepository.failureReason("Broker rejected the message: nack")).isEqualTo(
                "Broker rejected the message: nack");
        assertThat(OutboxRepository.failureReason(null)).isNull();
        assertThat(OutboxRepository.failureReason(emojiAtTheCut)).isEqualTo("a".repeat(251) + "...");
        assertThat(OutboxRepository.failureReason("y".repeat(255))).isEqualTo("y".repeat(255));
        assertThat(OutboxRepository.failureReason("y".repeat(256))).hasSize(255);
    }

    /** One confirmed and one rejected-with-a-long-reason message in the same publish run: both outcomes commit. */
    @Test
    void anOversizedReasonNeverRollsBackThePublishBatch() {
        runner().run(context -> {
            OutboxRepository repository = context.getBean(OutboxRepository.class);
            UUID confirmed = pendingRow(repository);
            UUID rejected = pendingRow(repository);
            sql("UPDATE edms.outbox_messages SET created_at = now() - interval '1 minute'"); // past the poll cutoff
            RabbitTemplate rabbit = mock(RabbitTemplate.class);
            doAnswer(invocation -> {
                CorrelationData correlation = invocation.getArgument(4);
                boolean ack = correlation.getId().equals(confirmed.toString());
                correlation.getFuture().complete(new CorrelationData.Confirm(ack, ack ? null : LONG_REASON));
                return null;
            }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class),
                    any(MessagePostProcessor.class), any(CorrelationData.class));
            OutboxMessagePublisher publisher = new OutboxMessagePublisher(repository, rabbit, JSON,
                    mock(GeneratedDocumentService.class), context.getBean(PlatformTransactionManager.class), 5000);

            // as the scheduled @Transactional publishPendingMessages runs: one transaction for the batch
            new TransactionTemplate(context.getBean(PlatformTransactionManager.class))
                    .executeWithoutResult(status -> publisher.publishPendingMessages());

            assertThat(column(confirmed, "status")).isEqualTo("SENT");
            assertThat(column(rejected, "status")).isEqualTo("FAILED");
            assertThat(column(rejected, "last_error")).hasSize(255).startsWith("Broker rejected the message: ");
        });
    }

    // ------------------------------------------------------------ after-commit fast path

    /** A real commit publishes at once: confirmed is SENT; a rejected one stays PENDING, unfailed, for the poller. */
    @Test
    void theFastPathMarksOnlyConfirmedMessagesSentAndLeavesTheRestPending() {
        runner().run(context -> {
            OutboxRepository repository = context.getBean(OutboxRepository.class);
            PlatformTransactionManager transactions = context.getBean(PlatformTransactionManager.class);
            UUID accepted = UUID.randomUUID();
            UUID rejected = UUID.randomUUID();
            RabbitTemplate rabbit = mock(RabbitTemplate.class);
            doAnswer(invocation -> {
                CorrelationData correlation = invocation.getArgument(4);
                boolean ack = !((EmailDeliveryMessage) invocation.getArgument(2)).emailId().equals(rejected);
                correlation.getFuture().complete(new CorrelationData.Confirm(ack, ack ? null : "rejected"));
                return null;
            }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class),
                    any(MessagePostProcessor.class), any(CorrelationData.class));
            OutboxMessagePublisher publisher = new OutboxMessagePublisher(repository, rabbit, JSON,
                    mock(GeneratedDocumentService.class), transactions, 5000);

            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                publisher.enqueue(accepted, OutboxMessagePublisher.EMAIL,
                        new EmailDeliveryMessage(UUID.randomUUID(), accepted));
                publisher.enqueue(rejected, OutboxMessagePublisher.EMAIL,
                        new EmailDeliveryMessage(UUID.randomUUID(), rejected));
            });

            assertThat(scalar("SELECT status FROM edms.outbox_messages WHERE aggregate_id = '" + accepted + "'"))
                    .isEqualTo("SENT");
            assertThat(scalar("SELECT status || '/' || attempts FROM edms.outbox_messages WHERE aggregate_id = '"
                    + rejected + "'")).isEqualTo("PENDING/0");
        });
    }

    // ------------------------------------------------------------ DE-09: the retry delay counts from the failure

    @Test
    void aMessageThatJustFailedWaitsTheRetryDelayEvenWhenItWasCreatedLongAgo() {
        runner().run(context -> {
            OutboxRepository repository = context.getBean(OutboxRepository.class);
            UUID id = pendingRow(repository);
            sql("UPDATE edms.outbox_messages SET created_at = now() - interval '3 hours',"
                    + " updated_at = now() - interval '3 hours'");
            Instant before = Instant.now().minusSeconds(5);

            repository.markAsFailed(id, "No broker confirmation within 5000 ms");

            assertThat(Instant.parse(instant(id))).isAfter(before); // updated_at is the failure time
            assertThat(repository.resetFailedToPending(5, Instant.now().minus(1, ChronoUnit.HOURS))).isZero();
            assertThat(column(id, "status")).isEqualTo("FAILED");
        });
    }

    @Test
    void aMessageThatFailedOverTheRetryDelayAgoIsResetAndTheCeilingStillHolds() {
        runner().run(context -> {
            OutboxRepository repository = context.getBean(OutboxRepository.class);
            UUID retryable = pendingRow(repository);
            UUID exhausted = pendingRow(repository);
            repository.markAsFailed(retryable, "nack");
            for (int i = 0; i < 5; i++) {
                repository.markAsFailed(exhausted, "nack");
            }
            sql("UPDATE edms.outbox_messages SET updated_at = now() - interval '2 hours'"); // failed long ago

            assertThat(repository.resetFailedToPending(5, Instant.now().minus(1, ChronoUnit.HOURS))).isEqualTo(1);

            assertThat(column(retryable, "status")).isEqualTo("PENDING");
            assertThat(column(exhausted, "status")).isEqualTo("FAILED");
            assertThat(column(exhausted, "attempts")).isEqualTo("5");
        });
    }

    // ---------------------------------------------------------------- helpers (plain JDBC for checks)

    private static UUID pendingRow(OutboxRepository repository) {
        OutboxMessage row = new OutboxMessage();
        row.setAggregateId(UUID.randomUUID());
        row.setType("DOCUMENT_GENERATION");
        row.setPayload("{}");
        OutboxMessage saved = repository.save(row);
        saved.setPayload(JSON.writeValueAsString(new DocumentGenerationMessage(UUID.randomUUID(), saved.getId(),
                saved.getAggregateId(), "EXCEL", "user", false, null, 0)));
        return repository.save(saved).getId();
    }

    private static void sql(String statement) throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute(statement);
        }
    }

    private static String column(UUID id, String column) throws SQLException {
        return scalar("SELECT " + column + " FROM edms.outbox_messages WHERE id = '" + id + "'");
    }

    private static String instant(UUID id) throws SQLException {
        return scalar("SELECT to_char(updated_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US\"Z\"')"
                + " FROM edms.outbox_messages WHERE id = '" + id + "'");
    }

    private static String scalar(String sql) throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
