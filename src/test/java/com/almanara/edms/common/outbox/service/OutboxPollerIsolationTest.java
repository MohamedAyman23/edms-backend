package com.almanara.edms.common.outbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.generated.GeneratedDocumentService;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The poller reads its candidates without locks and publishes each in a transaction of its own, so it never holds
 * more than one row lock and one connection across a broker confirmation wait; the SENT retention is configurable.
 */
class OutboxPollerIsolationTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private final OutboxRepository repository = mock(OutboxRepository.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final OutboxMessagePublisher publisher = new OutboxMessagePublisher(repository, rabbit, JSON,
            mock(GeneratedDocumentService.class), transactions, 50);
    private final List<String> events = new ArrayList<>();

    @Test
    void thePollerItselfIsNotTransactional() throws NoSuchMethodException {
        assertThat(OutboxMessagePublisher.class.getMethod("publishPendingMessages")
                .isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(OutboxMessagePublisher.class.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    void eachRowIsPublishedInItsOwnTransactionAndTheCandidatesAreReadBeforeAnyTransaction() {
        OutboxMessage first = row();
        OutboxMessage second = row();
        when(repository.findPendingIds(any())).thenAnswer(inv -> {
            events.add("read-ids");
            return List.of(first.getId(), second.getId());
        });
        when(repository.findAndLockPendingById(first.getId())).thenAnswer(inv -> {
            events.add("lock");
            return Optional.of(first);
        });
        when(repository.findAndLockPendingById(second.getId())).thenAnswer(inv -> {
            events.add("lock");
            return Optional.of(second);
        });
        when(transactions.getTransaction(any())).thenAnswer(inv -> {
            TransactionDefinition definition = inv.getArgument(0);
            assertThat(definition.getPropagationBehavior()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            events.add("begin");
            return mock(TransactionStatus.class);
        });
        doAnswer(inv -> {
            events.add("commit");
            return null;
        }).when(transactions).commit(any());
        doAnswer(inv -> {
            events.add("publish");
            CorrelationData correlation = inv.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                any(CorrelationData.class));

        publisher.publishPendingMessages();

        // the first transaction opens only after the ids are read; the second row never waits inside the first
        assertThat(events).containsExactly("read-ids", "begin", "lock", "publish", "commit", "begin", "lock",
                "publish", "commit");
        verify(repository).markAsSent(eq(first.getId()), any(Instant.class));
        verify(repository).markAsSent(eq(second.getId()), any(Instant.class));
    }

    @Test
    void aRowAnotherPublisherHoldsIsSkippedAndTheRestAreStillDelivered() {
        OutboxMessage locked = row();
        OutboxMessage free = row();
        when(repository.findPendingIds(any())).thenReturn(List.of(locked.getId(), free.getId()));
        when(repository.findAndLockPendingById(locked.getId())).thenReturn(Optional.empty()); // SKIP LOCKED
        when(repository.findAndLockPendingById(free.getId())).thenReturn(Optional.of(free));
        doAnswer(inv -> {
            CorrelationData correlation = inv.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                any(CorrelationData.class));

        publisher.publishPendingMessages();

        verify(repository, never()).markAsSent(eq(locked.getId()), any());
        verify(repository, never()).markAsFailed(eq(locked.getId()), anyString());
        verify(repository).markAsSent(eq(free.getId()), any(Instant.class));
    }

    @Test
    void aRowWhoseTransactionFailsDoesNotStopTheOthers() {
        OutboxMessage broken = row();
        OutboxMessage fine = row();
        when(repository.findPendingIds(any())).thenReturn(List.of(broken.getId(), fine.getId()));
        when(repository.findAndLockPendingById(broken.getId())).thenThrow(new IllegalStateException("db"));
        when(repository.findAndLockPendingById(fine.getId())).thenReturn(Optional.of(fine));
        doAnswer(inv -> {
            CorrelationData correlation = inv.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                any(CorrelationData.class));

        publisher.publishPendingMessages();

        verify(repository).markAsSent(eq(fine.getId()), any(Instant.class));
    }

    @Test
    void nothingPendingTouchesNoTransactionAndNoBroker() {
        when(repository.findPendingIds(any())).thenReturn(List.of());

        publisher.publishPendingMessages();

        verify(transactions, never()).getTransaction(any());
        verify(rabbit, never()).convertAndSend(anyString(), anyString(), any(Object.class),
                any(MessagePostProcessor.class), any(CorrelationData.class));
    }

    // ------------------------------------------------------------ retention

    @Test
    void sentRowsAreKeptThirtyDaysByDefault() {
        when(repository.deleteByStatusAndSentAtBefore(any(), any())).thenReturn(0);

        publisher.purgeSentMessages();

        assertThat(purgeCutoff()).isBetween(Instant.now().minus(30, ChronoUnit.DAYS).minusSeconds(5),
                Instant.now().minus(30, ChronoUnit.DAYS).plusSeconds(5));
    }

    @Test
    void theConfiguredRetentionIsRespected() {
        publisher.sentRetentionDays = 7; // what @Value("${app.outbox.sent-retention-days}") injects

        publisher.purgeSentMessages();

        assertThat(purgeCutoff()).isBetween(Instant.now().minus(7, ChronoUnit.DAYS).minusSeconds(5),
                Instant.now().minus(7, ChronoUnit.DAYS).plusSeconds(5));
    }

    private Instant purgeCutoff() {
        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
        verify(repository).deleteByStatusAndSentAtBefore(eq(OutboxMessage.Status.SENT), cutoff.capture());
        return cutoff.getValue();
    }

    private static OutboxMessage row() {
        OutboxMessage row = new OutboxMessage();
        row.setId(UUID.randomUUID());
        row.setAggregateId(UUID.randomUUID());
        row.setType("DOCUMENT_GENERATION");
        row.setStatus(OutboxMessage.Status.PENDING);
        row.setAttempts(0);
        row.setPayload(JSON.writeValueAsString(new DocumentGenerationMessage(UUID.randomUUID(), row.getId(),
                row.getAggregateId(), "EXCEL", "user", false, null, 0)));
        return row;
    }
}
