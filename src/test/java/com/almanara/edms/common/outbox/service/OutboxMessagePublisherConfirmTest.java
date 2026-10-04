package com.almanara.edms.common.outbox.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.generated.GeneratedDocumentService;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * DOC-G2: an outbox message is SENT only when the broker acknowledged it and routed it; a nack, a return or a missing
 * confirmation leaves it FAILED for the existing retry. A generation message that used up its publish attempts fails
 * its document once, and only when it is that document's latest generation message.
 */
class OutboxMessagePublisherConfirmTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private final OutboxRepository repository = mock(OutboxRepository.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final OutboxMessagePublisher publisher = new OutboxMessagePublisher(repository, rabbit, JSON, documents, 50);

    private final UUID documentId = UUID.randomUUID();

    // ------------------------------------------------------------ publishing

    @Test
    void anAcknowledgedRoutedMessageIsSent() {
        OutboxMessage row = pending();
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(true, null)));

        publisher.publishPendingMessages();

        verify(repository).markAsSent(eq(row.getId()), any(Instant.class));
        verify(repository, never()).markAsFailed(any(), anyString());
    }

    @Test
    void aMessageTheBrokerRejectsIsNotSent() {
        OutboxMessage row = pending();
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(false, "disk full")));

        publisher.publishPendingMessages();

        verify(repository).markAsFailed(eq(row.getId()), contains("rejected the message: disk full"));
        verify(repository, never()).markAsSent(any(), any());
    }

    @Test
    void aMessageReturnedAsUnroutableIsNotSentEvenThoughAcknowledged() {
        OutboxMessage row = pending();
        brokerAnswers(correlation -> {
            correlation.setReturned(new ReturnedMessage(new Message(new byte[0], new MessageProperties()), 312,
                    "NO_ROUTE", RabbitMQConfig.DOC_EXCHANGE, RabbitMQConfig.DOC_ROUTING_KEY));
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null)); // a return is still acked
        });

        publisher.publishPendingMessages();

        verify(repository).markAsFailed(eq(row.getId()), contains("could not route the message: 312 NO_ROUTE"));
        verify(repository, never()).markAsSent(any(), any());
    }

    @Test
    void aMessageWithoutConfirmationInTimeIsNotSent() {
        OutboxMessage row = pending();
        brokerAnswers(correlation -> {
        }); // never confirmed

        publisher.publishPendingMessages();

        verify(repository).markAsFailed(eq(row.getId()), contains("No broker confirmation within 50 ms"));
        verify(repository, never()).markAsSent(any(), any());
    }

    @Test
    void aSendThatThrowsIsStillMarkedFailedAsBefore() {
        OutboxMessage row = pending();
        doThrow(new AmqpConnectException(new java.net.ConnectException("refused"))).when(rabbit).convertAndSend(
                anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                any(CorrelationData.class));

        publisher.publishPendingMessages();

        verify(repository).markAsFailed(eq(row.getId()), anyString());
        verify(repository, never()).markAsSent(any(), any());
    }

    @Test
    void eachMessageIsJudgedByItsOwnConfirmation() {
        OutboxMessage first = row(OutboxMessage.Status.PENDING, 0);
        OutboxMessage second = row(OutboxMessage.Status.PENDING, 0);
        when(repository.findAndLockPendingMessages(any())).thenReturn(List.of(first, second));
        brokerAnswers(correlation -> correlation.getFuture().complete(
                new CorrelationData.Confirm(correlation.getId().equals(first.getId().toString()), "nack")));

        publisher.publishPendingMessages();

        verify(repository).markAsSent(eq(first.getId()), any(Instant.class));
        verify(repository).markAsFailed(eq(second.getId()), anyString());
    }

    // ------------------------------------------------------------ exhausted generation messages

    @Test
    void anExhaustedLatestGenerationMessageFailsItsDocumentAndIsHandledOnce() {
        OutboxMessage row = exhausted();
        when(repository.findByAggregateIdAndType(documentId, "DOCUMENT_GENERATION")).thenReturn(List.of(row));
        when(documents.markGenerationFailed(eq(documentId), anyString())).thenReturn(true);

        publisher.retryFailedMessages();

        verify(documents).markGenerationFailed(documentId,
                "Generation message could not be delivered: No broker confirmation within 5000 ms");
        InOrder order = inOrder(documents, repository);
        order.verify(documents).markGenerationFailed(eq(documentId), anyString());
        order.verify(repository).markAsFailed(row.getId(), row.getLastError()); // past the ceiling: never again
        order.verify(repository).resetFailedToPending(eq(OutboxMessagePublisher.MAX_OUTBOX_ATTEMPTS), any());
    }

    @Test
    void anExhaustedOlderMessageNeverFailsANewerRequeue() {
        OutboxMessage old = exhausted();
        OutboxMessage requeued = row(OutboxMessage.Status.SENT, 0);
        when(repository.findByAggregateIdAndType(documentId, "DOCUMENT_GENERATION"))
                .thenReturn(List.of(requeued, old)); // newest first

        publisher.retryFailedMessages();

        verify(documents, never()).markGenerationFailed(any(), anyString());
        verify(repository).markAsFailed(old.getId(), old.getLastError());
    }

    @Test
    void aDocumentThatCannotBeMarkedNowIsTriedAgainNextRunWithoutBlockingTheReset() {
        OutboxMessage row = exhausted();
        when(repository.findByAggregateIdAndType(documentId, "DOCUMENT_GENERATION")).thenReturn(List.of(row));
        when(documents.markGenerationFailed(eq(documentId), anyString())).thenThrow(new IllegalStateException("db"));

        publisher.retryFailedMessages();

        verify(repository, never()).markAsFailed(eq(row.getId()), anyString()); // stays at the ceiling
        verify(repository).resetFailedToPending(eq(OutboxMessagePublisher.MAX_OUTBOX_ATTEMPTS), any());
    }

    @Test
    void anExhaustedMessageOfADeletedDocumentIsHandledOnce() {
        OutboxMessage row = exhausted();
        when(repository.findByAggregateIdAndType(documentId, "DOCUMENT_GENERATION")).thenReturn(List.of(row));
        when(documents.markGenerationFailed(eq(documentId), anyString()))
                .thenThrow(ResourceNotFoundException.of("GeneratedDocument", documentId));

        publisher.retryFailedMessages();

        verify(repository).markAsFailed(row.getId(), row.getLastError());
    }

    @Test
    void onlyGenerationMessagesAtTheCeilingAreConsidered() {
        when(repository.findByStatusAndTypeAndAttempts(any(), anyString(), anyInt())).thenReturn(List.of());

        publisher.retryFailedMessages();

        verify(repository).findByStatusAndTypeAndAttempts(OutboxMessage.Status.FAILED, "DOCUMENT_GENERATION",
                OutboxMessagePublisher.MAX_OUTBOX_ATTEMPTS);
        verify(documents, never()).markGenerationFailed(any(), anyString());
    }

    // ------------------------------------------------------------ fixtures

    private OutboxMessage pending() {
        OutboxMessage row = row(OutboxMessage.Status.PENDING, 0);
        when(repository.findAndLockPendingMessages(any())).thenReturn(List.of(row));
        return row;
    }

    private OutboxMessage exhausted() {
        OutboxMessage row = row(OutboxMessage.Status.FAILED, OutboxMessagePublisher.MAX_OUTBOX_ATTEMPTS);
        row.setLastError("No broker confirmation within 5000 ms");
        when(repository.findByStatusAndTypeAndAttempts(OutboxMessage.Status.FAILED, "DOCUMENT_GENERATION",
                OutboxMessagePublisher.MAX_OUTBOX_ATTEMPTS)).thenReturn(List.of(row));
        return row;
    }

    private OutboxMessage row(OutboxMessage.Status status, int attempts) {
        OutboxMessage row = new OutboxMessage();
        row.setId(UUID.randomUUID());
        row.setAggregateId(documentId);
        row.setType("DOCUMENT_GENERATION");
        row.setStatus(status);
        row.setAttempts(attempts);
        row.setPayload(JSON.writeValueAsString(new DocumentGenerationMessage(UUID.randomUUID(), row.getId(),
                documentId, "EXCEL", "user", false, null)));
        return row;
    }

    /** What the broker does with each publish's CorrelationData. */
    private void brokerAnswers(Consumer<CorrelationData> broker) {
        doAnswer(invocation -> {
            broker.accept(invocation.getArgument(4));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                any(CorrelationData.class));
    }
}
