package com.almanara.edms.common.outbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.email.delivery.EmailDeliveryMessage;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The after-commit fast path publishes a committed outbox row immediately and marks it SENT only on a confirmed
 * publish; a failed fast publish leaves the row PENDING for the poller. Each type is published to its own route.
 */
class OutboxFastPathTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private final OutboxRepository repository = mock(OutboxRepository.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final OutboxMessagePublisher publisher = new OutboxMessagePublisher(repository, rabbit, JSON,
            mock(GeneratedDocumentService.class), mock(PlatformTransactionManager.class), 50);
    private final Map<UUID, OutboxMessage> rows = new HashMap<>();

    @BeforeEach
    void setUp() {
        // the repository as a tiny table: save assigns ids, the lock query finds the row while it is PENDING
        when(repository.save(any(OutboxMessage.class))).thenAnswer(inv -> {
            OutboxMessage row = inv.getArgument(0);
            if (row.getId() == null) {
                row.setId(UUID.randomUUID());
            }
            rows.put(row.getId(), row);
            return row;
        });
        when(repository.findAndLockPendingById(any())).thenAnswer(inv -> Optional.ofNullable(rows.get(inv
                .getArgument(0))).filter(row -> row.getStatus() == OutboxMessage.Status.PENDING));
        TransactionSynchronizationManager.initSynchronization(); // the caller's transaction
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aDocumentMessageIsPublishedRightAfterCommitToTheDocumentRouteAndMarkedSent() {
        brokerConfirms(true);
        UUID documentId = UUID.randomUUID();

        publisher.saveOutboxMessage(documentId, "DOCUMENT_GENERATION",
                new DocumentGenerationMessage(UUID.randomUUID(), null, documentId, "EXCEL", "alice", false, null, 2));
        verify(rabbit, never()).convertAndSend(anyString(), anyString(), any(Object.class),
                any(MessagePostProcessor.class), any(CorrelationData.class)); // nothing before the commit

        commit();

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(rabbit).convertAndSend(eq(RabbitMQConfig.DOC_EXCHANGE), eq(RabbitMQConfig.DOC_ROUTING_KEY),
                payload.capture(), any(MessagePostProcessor.class), any(CorrelationData.class));
        DocumentGenerationMessage sent = (DocumentGenerationMessage) payload.getValue();
        assertThat(sent.documentId()).isEqualTo(documentId);
        assertThat(sent.attempt()).isEqualTo(2);
        UUID outboxId = rows.keySet().iterator().next();
        assertThat(sent.outboxId()).isEqualTo(outboxId);
        verify(repository).markAsSent(eq(outboxId), any(Instant.class));
        verify(repository, never()).markAsFailed(any(), anyString());
    }

    @Test
    void anEmailMessageIsPublishedToTheEmailRoute() {
        brokerConfirms(true);
        UUID emailId = UUID.randomUUID();

        publisher.enqueue(emailId, OutboxMessagePublisher.EMAIL, delivery(emailId));
        commit();

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(rabbit).convertAndSend(eq(RabbitMQConfig.EMAIL_EXCHANGE), eq(RabbitMQConfig.EMAIL_DELIVERY_ROUTING_KEY),
                payload.capture(), any(MessagePostProcessor.class), any(CorrelationData.class));
        assertThat(payload.getValue()).isEqualTo(delivery(emailId));
        verify(repository).markAsSent(any(UUID.class), any(Instant.class));
    }

    @Test
    void aFailedFastPublishLeavesTheMessagePendingAndThePollerDeliversIt() {
        doThrow(new AmqpConnectException(new java.net.ConnectException("refused"))).when(rabbit).convertAndSend(
                anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                any(CorrelationData.class));
        UUID emailId = UUID.randomUUID();

        publisher.enqueue(emailId, OutboxMessagePublisher.EMAIL, delivery(emailId));
        commit(); // must not throw: the caller already committed

        OutboxMessage row = rows.values().iterator().next();
        assertThat(row.getStatus()).isEqualTo(OutboxMessage.Status.PENDING);
        verify(repository, never()).markAsSent(any(), any());
        verify(repository, never()).markAsFailed(any(), anyString()); // no attempt counted, no FAILED delay

        // the broker is back: the scheduled poller picks the still-PENDING row up
        org.mockito.Mockito.reset(rabbit);
        brokerConfirms(true);
        when(repository.findAndLockPendingMessages(any())).thenReturn(List.of(row));
        publisher.publishPendingMessages();

        verify(rabbit).convertAndSend(eq(RabbitMQConfig.EMAIL_EXCHANGE), eq(RabbitMQConfig.EMAIL_DELIVERY_ROUTING_KEY),
                any(Object.class), any(MessagePostProcessor.class), any(CorrelationData.class));
        verify(repository).markAsSent(eq(row.getId()), any(Instant.class));
    }

    @Test
    void anUnconfirmedFastPublishIsNotMarkedSent() {
        brokerConfirms(false);

        publisher.enqueue(UUID.randomUUID(), OutboxMessagePublisher.EMAIL, delivery(UUID.randomUUID()));
        commit();

        verify(repository, never()).markAsSent(any(), any());
        verify(repository, never()).markAsFailed(any(), anyString());
    }

    @Test
    void aMessageAlreadyTakenByThePollerIsNotPublishedAgain() {
        brokerConfirms(true);
        publisher.enqueue(UUID.randomUUID(), OutboxMessagePublisher.EMAIL, delivery(UUID.randomUUID()));
        when(repository.findAndLockPendingById(any())).thenReturn(Optional.empty()); // locked or already SENT

        commit();

        verify(rabbit, never()).convertAndSend(anyString(), anyString(), any(Object.class),
                any(MessagePostProcessor.class), any(CorrelationData.class));
        verify(repository, never()).markAsSent(any(), any());
    }

    @Test
    void aRolledBackTransactionPublishesNothing() {
        publisher.enqueue(UUID.randomUUID(), OutboxMessagePublisher.EMAIL, delivery(UUID.randomUUID()));

        List<TransactionSynchronization> callbacks = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        callbacks.forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(rabbit, never()).convertAndSend(anyString(), anyString(), any(Object.class),
                any(MessagePostProcessor.class), any(CorrelationData.class));
    }

    @Test
    void anUnroutedTypeIsRefusedWhenQueued() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> publisher.enqueue(UUID.randomUUID(), "NOPE", "x"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(repository, never()).save(any());
    }

    private static final UUID MESSAGE_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private static EmailDeliveryMessage delivery(UUID emailId) {
        return new EmailDeliveryMessage(MESSAGE_ID, emailId);
    }

    /** Runs the after-commit callbacks registered in the caller's (simulated) transaction. */
    private static void commit() {
        List<TransactionSynchronization> callbacks = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        callbacks.forEach(TransactionSynchronization::afterCommit);
    }

    private void brokerConfirms(boolean ack) {
        doAnswer(inv -> {
            CorrelationData correlation = inv.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(ack, ack ? null : "nack"));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                any(CorrelationData.class));
        // markAsSent flips the row like the real UPDATE would
        doAnswer(inv -> {
            rows.get((UUID) inv.getArgument(0)).setStatus(OutboxMessage.Status.SENT);
            return 1;
        }).when(repository).markAsSent(any(UUID.class), any(Instant.class));
    }
}
