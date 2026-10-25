package com.almanara.edms.common.outbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.generated.GeneratedDocumentService;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** edms.outbox.publish: one count per broker publish, by path, bounded message type and result. */
class OutboxPublishMetricsTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OutboxRepository repository = mock(OutboxRepository.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final OutboxMessagePublisher publisher = new OutboxMessagePublisher(repository, rabbit, JSON,
            mock(GeneratedDocumentService.class), mock(PlatformTransactionManager.class), 50, registry);

    @Test
    void everySeriesExistsAtZeroBeforeAnyPublish() {
        Collection<Meter> meters = registry.find(OutboxMessagePublisher.PUBLISH_METRIC).meters();

        assertThat(meters).hasSize(12); // 2 paths x 3 types x 2 results
        assertThat(meters).allSatisfy(meter -> {
            assertThat(((Counter) meter).count()).isZero();
            assertThat(meter.getId().getTags()).extracting(tag -> tag.getKey())
                    .containsExactlyInAnyOrder("path", "type", "result");
        });
    }

    @Test
    void thePollerCountsAConfirmedPublishAsSent() {
        pollerFinds(row("DOCUMENT_GENERATION"));
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(true, null)));

        publisher.publishPendingMessages();

        assertThat(count("poller", "DOCUMENT_GENERATION", "sent")).isEqualTo(1);
        assertThat(count("poller", "DOCUMENT_GENERATION", "failed")).isZero();
    }

    @Test
    void thePollerCountsARejectedPublishAsFailed() {
        pollerFinds(row("EMAIL"));
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(false, "nack")));

        publisher.publishPendingMessages();

        assertThat(count("poller", "EMAIL", "failed")).isEqualTo(1);
        assertThat(count("poller", "EMAIL", "sent")).isZero();
    }

    @Test
    void theFastPathCountsAConfirmedPublishAsSent() {
        OutboxMessage row = row("EMAIL");
        when(repository.findAndLockPendingById(row.getId())).thenReturn(Optional.of(row));
        brokerAnswers(correlation -> correlation.getFuture().complete(new CorrelationData.Confirm(true, null)));

        publisher.publishNow(row.getId());

        assertThat(count("fast", "EMAIL", "sent")).isEqualTo(1);
    }

    @Test
    void theFastPathCountsABrokerFailureAsFailed() {
        OutboxMessage row = row("DOCUMENT_GENERATION");
        when(repository.findAndLockPendingById(row.getId())).thenReturn(Optional.of(row));
        doThrow(new AmqpConnectException(new RuntimeException("down"))).when(rabbit).convertAndSend(anyString(),
                anyString(), any(Object.class), any(MessagePostProcessor.class), any(CorrelationData.class));

        publisher.publishNow(row.getId());

        assertThat(count("fast", "DOCUMENT_GENERATION", "failed")).isEqualTo(1);
        assertThat(count("fast", "DOCUMENT_GENERATION", "sent")).isZero();
    }

    @Test
    void aRowTheFastPathDoesNotGetIsNotCounted() {
        UUID id = UUID.randomUUID();
        when(repository.findAndLockPendingById(id)).thenReturn(Optional.empty()); // already published or locked

        publisher.publishNow(id);

        assertThat(registry.find(OutboxMessagePublisher.PUBLISH_METRIC).counters())
                .allSatisfy(counter -> assertThat(counter.count()).isZero());
    }

    @Test
    void anUnroutedTypeIsTaggedOtherSoTheTagSetStaysBounded() {
        pollerFinds(row("SOMETHING_NEW"));

        publisher.publishPendingMessages();

        assertThat(count("poller", "OTHER", "failed")).isEqualTo(1);
        assertThat(registry.find(OutboxMessagePublisher.PUBLISH_METRIC).tag("type", "SOMETHING_NEW").meters())
                .isEmpty();
    }

    private double count(String path, String type, String result) {
        return registry.get(OutboxMessagePublisher.PUBLISH_METRIC).tag("path", path).tag("type", type)
                .tag("result", result).counter().count();
    }

    private void pollerFinds(OutboxMessage row) {
        when(repository.findAndLockPendingMessages(any())).thenReturn(List.of(row));
    }

    private void brokerAnswers(Consumer<CorrelationData> broker) {
        doAnswer(invocation -> {
            broker.accept(invocation.getArgument(4));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class),
                any(CorrelationData.class));
    }

    private static OutboxMessage row(String type) {
        OutboxMessage row = new OutboxMessage();
        row.setId(UUID.randomUUID());
        row.setAggregateId(UUID.randomUUID());
        row.setType(type);
        row.setStatus(OutboxMessage.Status.PENDING);
        row.setAttempts(0);
        row.setPayload(type.equals("EMAIL")
                ? "{\"messageId\":\"" + UUID.randomUUID() + "\",\"emailId\":\"" + UUID.randomUUID() + "\"}"
                : JSON.writeValueAsString(new DocumentGenerationMessage(UUID.randomUUID(), row.getId(),
                        row.getAggregateId(), "EXCEL", "user", false, null, 0)));
        return row;
    }
}
