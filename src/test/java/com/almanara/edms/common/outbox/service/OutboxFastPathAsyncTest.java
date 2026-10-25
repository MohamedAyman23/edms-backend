package com.almanara.edms.common.outbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.email.delivery.EmailDeliveryMessage;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.json.JsonMapper;

/**
 * AUD-27: the application's publisher hands the after-commit publish to its own bounded pool. The commit callback
 * returns at once and never throws; the publish runs on a fast-path thread; a hand-off that does not fit is dropped
 * and the row stays PENDING for the poller; shutting down interrupts a waiting publish without marking it sent.
 */
class OutboxFastPathAsyncTest {

    private final OutboxRepository repository = mock(OutboxRepository.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final Map<UUID, OutboxMessage> rows = new ConcurrentHashMap<>();
    private OutboxMessagePublisher publisher;

    @BeforeEach
    void setUp() {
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
        doAnswer(inv -> {
            rows.get((UUID) inv.getArgument(0)).setStatus(OutboxMessage.Status.SENT);
            return 1;
        }).when(repository).markAsSent(any(UUID.class), any(Instant.class));
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        if (publisher != null) {
            publisher.shutdownFastPath();
        }
    }

    private OutboxMessagePublisher publisher(long confirmTimeoutMs, int threads, int capacity) {
        publisher = new OutboxMessagePublisher(repository, rabbit, JsonMapper.builder().build(),
                mock(GeneratedDocumentService.class), mock(PlatformTransactionManager.class), confirmTimeoutMs,
                threads, capacity);
        return publisher;
    }

    @Test
    void theCommitCallbackReturnsBeforeThePublishAndThePublishRunsOnAFastPathThread() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> publishingThread = new AtomicReference<>();
        doAnswer(inv -> {
            publishingThread.set(Thread.currentThread().getName());
            release.await(10, TimeUnit.SECONDS);
            CorrelationData correlation = inv.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                any(CorrelationData.class));
        OutboxMessagePublisher fast = publisher(5_000, 2, 10);

        enqueueAndCommit(fast); // returns although the broker has not answered yet
        UUID id = rows.keySet().iterator().next();
        assertThat(rows.get(id).getStatus()).isEqualTo(OutboxMessage.Status.PENDING);

        release.countDown();
        verify(repository, timeout(5_000)).markAsSent(eq(id), any(Instant.class));
        assertThat(publishingThread.get()).startsWith("outbox-fast-path-");
        assertThat(publishingThread.get()).isNotEqualTo(Thread.currentThread().getName());
    }

    @Test
    void aSilentBrokerDoesNotDelayTheCommittingThread() {
        // the broker never confirms: the fast-path thread waits the full confirm timeout, the committer does not
        OutboxMessagePublisher fast = publisher(3_000, 1, 10);
        long started = System.nanoTime();
        enqueueAndCommit(fast);
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        assertThat(elapsedMs).isLessThan(1_000);
    }

    @Test
    void aHandOffThatDoesNotFitIsDroppedWithoutThrowingAndTheRowStaysPendingForThePoller() throws Exception {
        CountDownLatch busy = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(inv -> {
            busy.countDown();
            release.await(10, TimeUnit.SECONDS);
            CorrelationData correlation = inv.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                any(CorrelationData.class));
        OutboxMessagePublisher fast = publisher(5_000, 1, 1);

        UUID first = enqueueAndCommit(fast); // runs and blocks the only thread
        assertThat(busy.await(5, TimeUnit.SECONDS)).isTrue();
        UUID second = enqueueAndCommit(fast); // fills the queue of one
        UUID third = enqueueAndCommit(fast); // does not fit: dropped, no exception
        assertThat(fast.droppedFastPublishes()).isEqualTo(1);

        release.countDown();
        verify(repository, timeout(5_000)).markAsSent(eq(first), any(Instant.class));
        verify(repository, timeout(5_000)).markAsSent(eq(second), any(Instant.class));
        fast.shutdownFastPath();
        verify(repository, never()).markAsSent(eq(third), any(Instant.class));
        assertThat(rows.get(third).getStatus()).isEqualTo(OutboxMessage.Status.PENDING);
        verify(repository, never()).markAsFailed(any(), anyString()); // no attempt counted
    }

    @Test
    void shuttingDownInterruptsAWaitingPublishWithoutMarkingItSentAndLaterCommitsDoNotThrow() throws Exception {
        CountDownLatch published = new CountDownLatch(1);
        AtomicReference<Thread> worker = new AtomicReference<>();
        doAnswer(inv -> {
            worker.set(Thread.currentThread());
            published.countDown();
            return null; // never confirmed
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                any(CorrelationData.class));
        Logger log = (Logger) LoggerFactory.getLogger(OutboxMessagePublisher.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        log.addAppender(appender);
        OutboxMessagePublisher fast = publisher(60_000, 1, 10);
        UUID id;
        long elapsedMs;
        Thread waiting;
        try {
            id = enqueueAndCommit(fast);
            assertThat(published.await(5, TimeUnit.SECONDS)).isTrue();
            waiting = worker.get();
            assertThat(waiting).as("thread that reached the broker call").isNotNull();

            long started = System.nanoTime();
            fast.shutdownFastPath(); // tearDown repeats it, so a failed assertion above cannot leave the wait running
            elapsedMs = (System.nanoTime() - started) / 1_000_000;

            // only an interrupt ends a 60 s wait on a confirmation that never comes, so the worker must be gone
            waiting.join(5_000);
        } finally {
            log.detachAppender(appender);
        }

        assertThat(waiting.getName()).startsWith("outbox-fast-path-");
        assertThat(waiting.isAlive()).as("the interrupt ended the confirmation wait").isFalse();
        assertThat(appender.list).filteredOn(e -> e.getLevel() == Level.WARN).map(ILoggingEvent::getFormattedMessage)
                .anySatisfy(message -> assertThat(message).contains(id.toString())
                        .contains("Interrupted while waiting for the broker confirmation"));
        assertThat(elapsedMs).as("two seconds of grace, then interrupted").isLessThan(5_000);
        verify(repository, never()).markAsSent(eq(id), any(Instant.class));
        assertThat(rows.get(id).getStatus()).isEqualTo(OutboxMessage.Status.PENDING);

        UUID afterShutdown = enqueueAndCommit(fast); // rejected by the stopped pool: dropped, not thrown
        assertThat(rows.get(afterShutdown).getStatus()).isEqualTo(OutboxMessage.Status.PENDING);
        assertThat(fast.droppedFastPublishes()).isEqualTo(1);
    }

    @Test
    void theFastPathPoolRefusesNonPositiveSizes() {
        assertThatThrownBy(() -> publisher(50, 0, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> publisher(50, 1, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    /** Stores one email message in a simulated transaction and runs its commit callbacks; returns the row id. */
    private UUID enqueueAndCommit(OutboxMessagePublisher target) {
        TransactionSynchronizationManager.initSynchronization();
        UUID emailId = UUID.randomUUID();
        target.enqueue(emailId, OutboxMessagePublisher.EMAIL, new EmailDeliveryMessage(UUID.randomUUID(), emailId));
        UUID rowId = rows.values().stream().filter(r -> r.getAggregateId().equals(emailId)).findFirst().orElseThrow()
                .getId();
        List<TransactionSynchronization> callbacks = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        callbacks.forEach(TransactionSynchronization::afterCommit);
        return rowId;
    }
}
