package com.almanara.edms.email.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.config.JpaAuditingConfig;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.email.delivery.EmailDeliveryException;
import com.almanara.edms.email.delivery.EmailDeliveryMessage;
import com.almanara.edms.email.delivery.EmailDeliveryStore;
import com.almanara.edms.email.delivery.EmailDeliveryWorker;
import com.almanara.edms.email.delivery.EmailSender;
import com.almanara.edms.email.delivery.OutgoingEmail;
import com.almanara.edms.email.message.entity.EmailRecipient;
import com.almanara.edms.email.message.repository.EmailMessageRepository;
import com.almanara.edms.email.message.service.EmailHtmlSanitizer;
import com.almanara.edms.email.message.service.EmailService;
import com.almanara.edms.email.message.service.JpaEmailDeliveryStore;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.almanara.edms.support.LoopbackContainers;

import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 3 against a real PostgreSQL (V18 applied): queueing is atomic and touches no
 * file storage or provider; claiming is atomic across workers; finished emails cannot be claimed; stuck PROCESSING
 * deliveries are recovered; the real worker drives QUEUED → SENT / FAILED. Skipped when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class EmailPersistencePostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = LoopbackContainers.bind(new PostgreSQLContainer<>("postgres:16-alpine"));

    private static final String STORAGE_KEY = "generated/pdf/Invoice_INV-1.pdf";
    private static final byte[] FILE = { '%', 'P', 'D', 'F', 0x00, (byte) 0xFF, 0x0A };
    private static final String MAILBOX = "noreply@almanara.com";

    @Configuration
    @EntityScan("com.almanara.edms")
    @EnableJpaRepositories(basePackages = "com.almanara.edms")
    @Import(JpaAuditingConfig.class)
    static class TestConfig {
    }

    private final FileStorageService storage = mock(FileStorageService.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final EmailSender sender = mock(EmailSender.class);
    private UUID documentId;

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        TransactionAutoConfiguration.class, FlywayAutoConfiguration.class,
                        HibernateJpaAutoConfiguration.class, DataJpaRepositoriesAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class)
                .withPropertyValues(
                        "spring.datasource.url=" + POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?")
                                + "currentSchema=edms",
                        "spring.datasource.username=" + POSTGRES.getUsername(),
                        "spring.datasource.password=" + POSTGRES.getPassword(),
                        "spring.flyway.schemas=edms",
                        "spring.flyway.create-schemas=true",
                        "spring.flyway.locations=classpath:db/migration",
                        // not "validate": an unrelated entity (password_reset_tokens) already differs from its table;
                        // the email entities are exercised column by column by the round trips below
                        "spring.jpa.hibernate.ddl-auto=none",
                        "spring.jpa.properties.hibernate.default_schema=edms");
    }

    @BeforeEach
    void resetData() throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS edms");
        }
        runner().run(context -> {
            sql("DELETE FROM edms.email_messages");
            sql("DELETE FROM edms.outbox_messages");
            sql("DELETE FROM edms.shipments WHERE shipment_number = 'EMAIL-SHP'");
            sql("DELETE FROM edms.customers WHERE customer_code = 'EMAIL-CUST'");
            sql("DELETE FROM edms.generated_documents WHERE document_number = 'INV-1'");
            sql("DELETE FROM edms.document_types WHERE code = 'EMAILT'");
            UUID typeId = UUID.randomUUID();
            documentId = UUID.randomUUID();
            sql("INSERT INTO edms.document_types (id, code, name) VALUES ('" + typeId + "', 'EMAILT', 'Email test')");
            sql("INSERT INTO edms.generated_documents (id, document_number, document_type_id, status, file_name,"
                    + " storage_key, file_size, mime_type, document_version) VALUES ('" + documentId + "', 'INV-1', '"
                    + typeId + "', 'COMPLETED', 'Invoice_INV-1.pdf', '" + STORAGE_KEY + "', " + FILE.length
                    + ", 'application/pdf', 'V1.1')");
        });
        when(storage.downloadFile(STORAGE_KEY))
                .thenReturn(new FileDownloadResponse(FILE, "Invoice_INV-1.pdf", "application/pdf", FILE.length));
        doAnswer(invocation -> { // the broker confirms every publish
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                any(CorrelationData.class));
        when(sender.provider()).thenReturn("GRAPH");
    }

    // ------------------------------------------------------------ schema

    @Test
    void v18CreatesTheTablesWithTheirConstraintsAndGrantsThePermissions() {
        runner().run(context -> {
            assertThat(scalar("SELECT count(*) FROM information_schema.tables WHERE table_schema = 'edms'"
                    + " AND table_name IN ('email_messages', 'email_recipients', 'email_attachments')")).isEqualTo("3");
            assertThatThrownBy(() -> sql("INSERT INTO edms.email_messages (sender_mailbox, subject, body_html,"
                    + " body_text, status) VALUES ('a', 's', 'h', 't', 'BOUNCED')")).isInstanceOf(SQLException.class);
            assertThat(scalar("SELECT count(*) FROM edms.role_permissions rp JOIN edms.roles r ON r.id = rp.role_id"
                    + " JOIN edms.permissions p ON p.id = rp.permission_id WHERE r.name = 'ADMINISTRATOR'"
                    + " AND p.name IN ('EMAIL_READ_OWN', 'EMAIL_READ_ALL', 'EMAIL_RETRY')")).isEqualTo("3");
        });
    }

    // ------------------------------------------------------------ queueing

    @Test
    void queueingStoresTheEmailRecipientsAttachmentSnapshotAndOutboxTogetherWithoutReadingFiles() {
        runner().run(context -> {
            UUID emailId = transaction(context).execute(status -> emailService(context).queue(command()));

            assertThat(scalar("SELECT status || '/' || sender_mailbox || '/' || attempts FROM edms.email_messages"
                    + " WHERE id = '" + emailId + "'")).isEqualTo("QUEUED/" + MAILBOX + "/0");
            assertThat(scalar("SELECT string_agg(recipient_type || ':' || address, ',' ORDER BY recipient_type)"
                    + " FROM edms.email_recipients WHERE email_id = '" + emailId + "'"))
                    .isEqualTo("BCC:bcc@example.com,CC:cc@example.com,TO:to@example.com");
            assertThat(scalar("SELECT document_id || '/' || document_version || '/' || storage_key || '/' || size_bytes"
                    + " || '/' || coalesce(sha256, '-') FROM edms.email_attachments WHERE email_id = '" + emailId + "'"))
                    .isEqualTo(documentId + "/V1.1/" + STORAGE_KEY + "/" + FILE.length + "/-");
            assertThat(scalar("SELECT type || '/' || status FROM edms.outbox_messages WHERE aggregate_id = '"
                    + emailId + "'")).isEqualTo("EMAIL/SENT"); // published by the after-commit fast path
            verifyNoInteractions(storage);
            verifyNoInteractions(sender);
        });
    }

    @Test
    void aRolledBackQueueLeavesNothingBehind() {
        runner().run(context -> {
            transaction(context).executeWithoutResult(status -> {
                emailService(context).queue(command());
                status.setRollbackOnly();
            });

            assertThat(scalar("SELECT count(*) FROM edms.email_messages")).isEqualTo("0");
            assertThat(scalar("SELECT count(*) FROM edms.email_recipients")).isEqualTo("0");
            assertThat(scalar("SELECT count(*) FROM edms.email_attachments")).isEqualTo("0");
            assertThat(scalar("SELECT count(*) FROM edms.outbox_messages")).isEqualTo("0");
            verify(rabbit, never()).convertAndSend(anyString(), anyString(), any(Object.class),
                    any(MessagePostProcessor.class), any(CorrelationData.class));
        });
    }

    // ------------------------------------------------------------ claiming

    @Test
    void concurrentWorkersClaimAnEmailExactlyOnce() {
        runner().run(context -> {
            UUID emailId = queued(context);
            JpaEmailDeliveryStore store = store(context);
            int workers = 8;
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(workers);
            try {
                List<Future<Optional<OutgoingEmail>>> claims = new ArrayList<>();
                for (int i = 0; i < workers; i++) {
                    Callable<Optional<OutgoingEmail>> claim = () -> {
                        start.await();
                        return store.claim(emailId);
                    };
                    claims.add(pool.submit(claim));
                }
                start.countDown();
                int claimed = 0;
                for (Future<Optional<OutgoingEmail>> claim : claims) {
                    claimed += claim.get().isPresent() ? 1 : 0;
                }
                assertThat(claimed).isEqualTo(1);
            } finally {
                pool.shutdownNow();
            }
            assertThat(scalar("SELECT status || '/' || attempts FROM edms.email_messages WHERE id = '" + emailId
                    + "'")).isEqualTo("PROCESSING/1");
        });
    }

    @Test
    void sentAndFailedEmailsCannotBeClaimed() {
        runner().run(context -> {
            JpaEmailDeliveryStore store = store(context);
            UUID sent = queued(context);
            UUID failed = queued(context);
            sql("UPDATE edms.email_messages SET status = 'SENT' WHERE id = '" + sent + "'");
            sql("UPDATE edms.email_messages SET status = 'FAILED' WHERE id = '" + failed + "'");

            assertThat(store.claim(sent)).isEmpty();
            assertThat(store.claim(failed)).isEmpty();
            assertThat(store.claim(UUID.randomUUID())).isEmpty();
            verifyNoInteractions(storage);
        });
    }

    @Test
    void aStuckProcessingEmailIsQueuedAgainAfterItsLeaseAndFailedAfterMaxAttempts() {
        runner().run(context -> {
            JpaEmailDeliveryStore store = store(context);
            UUID stuck = queued(context);
            UUID exhausted = queued(context);
            UUID fresh = queued(context);
            sql("UPDATE edms.email_messages SET status = 'PROCESSING', attempts = 1,"
                    + " processing_started_at = now() - interval '1 hour' WHERE id = '" + stuck + "'");
            sql("UPDATE edms.email_messages SET status = 'PROCESSING', attempts = 5,"
                    + " processing_started_at = now() - interval '1 hour' WHERE id = '" + exhausted + "'");
            sql("UPDATE edms.email_messages SET status = 'PROCESSING', attempts = 1,"
                    + " processing_started_at = now() WHERE id = '" + fresh + "'");

            transaction(context).executeWithoutResult(status -> store.recoverStaleProcessing());

            assertThat(status(stuck)).isEqualTo("QUEUED");
            assertThat(scalar("SELECT count(*) FROM edms.outbox_messages WHERE aggregate_id = '" + stuck + "'"))
                    .isEqualTo("2"); // the original event + the recovery event
            assertThat(status(exhausted)).isEqualTo("FAILED");
            assertThat(scalar("SELECT last_error FROM edms.email_messages WHERE id = '" + exhausted + "'"))
                    .contains("after 5 attempts");
            assertThat(status(fresh)).isEqualTo("PROCESSING"); // its worker may still be sending
            assertThat(store.claim(stuck)).isPresent();
        });
    }

    @Test
    void aProcessingEmailIsOnlyRecoveredOnceItsThirtyMinuteLeaseHasPassed() {
        runner().run(context -> {
            JpaEmailDeliveryStore store = store(context); // the production default lease
            UUID sending = queued(context);
            UUID abandoned = queued(context);
            sql("UPDATE edms.email_messages SET status = 'PROCESSING', attempts = 1,"
                    + " processing_started_at = now() - interval '20 minutes' WHERE id = '" + sending + "'");
            sql("UPDATE edms.email_messages SET status = 'PROCESSING', attempts = 1,"
                    + " processing_started_at = now() - interval '40 minutes' WHERE id = '" + abandoned + "'");

            transaction(context).executeWithoutResult(status -> store.recoverStaleProcessing());

            assertThat(status(sending)).isEqualTo("PROCESSING"); // a slow Graph send (~16 min worst case) is kept
            assertThat(status(abandoned)).isEqualTo("QUEUED");
        });
    }

    // ------------------------------------------------------------ purges keep the email history

    @Test
    void theEmailSurvivesPurgingItsDocumentShipmentAndCustomer() {
        runner().run(context -> {
            UUID customerId = UUID.randomUUID();
            UUID shipmentId = UUID.randomUUID();
            sql("INSERT INTO edms.customers (id, customer_code, company_name) VALUES ('" + customerId
                    + "', 'EMAIL-CUST', 'Email Customer')");
            sql("INSERT INTO edms.shipments (id, shipment_number, customer_id, status) VALUES ('" + shipmentId
                    + "', 'EMAIL-SHP', '" + customerId + "', 'PLANNED')");
            EmailService.QueueCommand linked = new EmailService.QueueCommand(command().recipients(),
                    command().subject(), command().bodyHtml(), command().bodyText(), List.of(documentId), shipmentId,
                    customerId);
            UUID emailId = transaction(context).execute(status -> emailService(context).queue(linked));

            sql("DELETE FROM edms.generated_documents WHERE id = '" + documentId + "'");
            sql("DELETE FROM edms.shipments WHERE id = '" + shipmentId + "'");
            sql("DELETE FROM edms.customers WHERE id = '" + customerId + "'");

            assertThat(scalar("SELECT coalesce(shipment_id::text, 'null') || '/' || coalesce(customer_id::text, 'null')"
                    + " || '/' || status FROM edms.email_messages WHERE id = '" + emailId + "'"))
                    .isEqualTo("null/null/QUEUED");
            assertThat(scalar("SELECT coalesce(document_id::text, 'null') || '/' || document_version || '/'"
                    + " || storage_key || '/' || file_name FROM edms.email_attachments WHERE email_id = '" + emailId
                    + "'")).isEqualTo("null/V1.1/" + STORAGE_KEY + "/INV-1.pdf"); // snapshot kept
        });
    }

    @Test
    void anEmailWhoseDocumentWasPurgedFailsWithoutSendingOrRetrying() {
        runner().run(context -> {
            UUID emailId = queued(context);
            sql("DELETE FROM edms.generated_documents WHERE id = '" + documentId + "'");

            // returns normally: acknowledged, no container retry, no dead letter
            worker(context).deliver(new EmailDeliveryMessage(UUID.randomUUID(), emailId));

            assertThat(status(emailId)).isEqualTo("FAILED");
            assertThat(scalar("SELECT last_error FROM edms.email_messages WHERE id = '" + emailId + "'"))
                    .isEqualTo("Attached document INV-1.pdf no longer exists");
            verify(sender, never()).send(any());
            verifyNoInteractions(storage);
        });
    }

    // ------------------------------------------------------------ the worker with the real store

    @Test
    void theWorkerSendsAQueuedEmailAndRecordsSentAndTheAttachmentHash() {
        runner().run(context -> {
            UUID emailId = queued(context);
            org.mockito.ArgumentCaptor<OutgoingEmail> sent = org.mockito.ArgumentCaptor.forClass(OutgoingEmail.class);
            when(sender.send(sent.capture())).thenReturn("provider-123");

            worker(context).deliver(new EmailDeliveryMessage(UUID.randomUUID(), emailId));

            assertThat(scalar("SELECT status || '/' || provider || '/' || provider_message_id FROM edms.email_messages"
                    + " WHERE id = '" + emailId + "'")).isEqualTo("SENT/GRAPH/provider-123");
            OutgoingEmail email = sent.getValue();
            assertThat(email.senderMailbox()).isEqualTo(MAILBOX);
            assertThat(email.to()).extracting(OutgoingEmail.Address::address).containsExactly("to@example.com");
            assertThat(email.attachments()).singleElement().satisfies(a -> assertThat(a.content()).isEqualTo(FILE));
            assertThat(scalar("SELECT sha256 FROM edms.email_attachments WHERE email_id = '" + emailId + "'"))
                    .isEqualTo(java.util.HexFormat.of().formatHex(
                            java.security.MessageDigest.getInstance("SHA-256").digest(FILE)));

            // a redelivery of the same message sends nothing again
            worker(context).deliver(new EmailDeliveryMessage(UUID.randomUUID(), emailId));
            verify(sender, org.mockito.Mockito.times(1)).send(any());
        });
    }

    @Test
    void failuresTransitionTheEmailCorrectly() {
        runner().run(context -> {
            // permanent: FAILED at once
            UUID rejected = queued(context);
            when(sender.send(any())).thenThrow(EmailDeliveryException.permanent("HTTP 400 bad recipient", null));
            worker(context).deliver(new EmailDeliveryMessage(UUID.randomUUID(), rejected));
            assertThat(status(rejected)).isEqualTo("FAILED");
            assertThat(scalar("SELECT last_error FROM edms.email_messages WHERE id = '" + rejected + "'"))
                    .isEqualTo("HTTP 400 bad recipient");

            // retryable: released for the retry, which can claim it again
            UUID throttled = queued(context);
            org.mockito.Mockito.reset(sender);
            when(sender.provider()).thenReturn("GRAPH");
            when(sender.send(any())).thenThrow(EmailDeliveryException.retryable("HTTP 429", null));
            assertThatThrownBy(() -> worker(context).deliver(new EmailDeliveryMessage(UUID.randomUUID(), throttled)))
                    .isInstanceOf(EmailDeliveryException.class);
            assertThat(status(throttled)).isEqualTo("QUEUED");
            store(context).markFailed(throttled, "retries exhausted"); // what the recoverer does at the end
            assertThat(status(throttled)).isEqualTo("FAILED");

            // the attached document changed after queueing: FAILED without sending it
            UUID stale = queued(context);
            sql("UPDATE edms.generated_documents SET document_version = 'V1.2' WHERE id = '" + documentId + "'");
            org.mockito.Mockito.reset(sender);
            worker(context).deliver(new EmailDeliveryMessage(UUID.randomUUID(), stale));
            assertThat(status(stale)).isEqualTo("FAILED");
            assertThat(scalar("SELECT last_error FROM edms.email_messages WHERE id = '" + stale + "'"))
                    .contains("changed since the email was queued");
            verify(sender, never()).send(any());

            // a SENT email is never turned into FAILED
            UUID done = queued(context);
            sql("UPDATE edms.email_messages SET status = 'SENT' WHERE id = '" + done + "'");
            store(context).markFailed(done, "late failure");
            assertThat(status(done)).isEqualTo("SENT");
        });
    }

    // ------------------------------------------------------------ helpers

    private EmailService.QueueCommand command() {
        return new EmailService.QueueCommand(List.of(
                new EmailService.Recipient(EmailRecipient.Type.TO, "to@example.com", "To"),
                new EmailService.Recipient(EmailRecipient.Type.CC, "cc@example.com", null),
                new EmailService.Recipient(EmailRecipient.Type.BCC, "bcc@example.com", null)),
                "Invoice INV-1", "<p>Please find the invoice attached.</p>", "Please find the invoice attached.",
                List.of(documentId, documentId), null, null);
    }

    private UUID queued(ApplicationContext context) {
        return transaction(context).execute(status -> emailService(context).queue(command()));
    }

    private OutboxMessagePublisher outbox(ApplicationContext context) {
        return new OutboxMessagePublisher(context.getBean(OutboxRepository.class), rabbit, JsonMapper.builder().build(),
                mock(GeneratedDocumentService.class), context.getBean(PlatformTransactionManager.class), 5_000);
    }

    private EmailService emailService(ApplicationContext context) {
        return new EmailService(context.getBean(EmailMessageRepository.class),
                context.getBean(GeneratedDocumentRepository.class), outbox(context), new EmailHtmlSanitizer(),
                MAILBOX);
    }

    private JpaEmailDeliveryStore store(ApplicationContext context) {
        return new JpaEmailDeliveryStore(context.getBean(EmailMessageRepository.class),
                context.getBean(GeneratedDocumentRepository.class), storage, outbox(context),
                context.getBean(PlatformTransactionManager.class), 30, 5);
    }

    private EmailDeliveryWorker worker(ApplicationContext context) {
        @SuppressWarnings("unchecked")
        ObjectProvider<EmailDeliveryStore> stores = mock(ObjectProvider.class);
        when(stores.getIfAvailable()).thenReturn(store(context));
        return new EmailDeliveryWorker(stores, sender);
    }

    private static TransactionTemplate transaction(ApplicationContext context) {
        return new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
    }

    private static String status(UUID emailId) throws SQLException {
        return scalar("SELECT status FROM edms.email_messages WHERE id = '" + emailId + "'");
    }

    private static void sql(String statement) throws SQLException {
        try (Connection c = connection(); Statement st = c.createStatement()) {
            st.execute(statement);
        }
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
