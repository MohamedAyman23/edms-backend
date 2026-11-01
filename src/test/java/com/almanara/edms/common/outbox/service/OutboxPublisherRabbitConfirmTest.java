package com.almanara.edms.common.outbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.support.LoopbackContainers;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * DOC-G2 against a real RabbitMQ, with the application's template and confirm/return settings: a routed message is
 * SENT, one the broker cannot route (or cannot accept) is FAILED. Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class OutboxPublisherRabbitConfirmTest {

    @Container
    private static final GenericContainer<?> RABBIT = LoopbackContainers.bind(new GenericContainer<>("rabbitmq:3.13-alpine"))
            .withExposedPorts(5672)
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final String QUEUE = "outbox-confirm-test";

    private final OutboxRepository repository = mock(OutboxRepository.class);
    private CachingConnectionFactory connectionFactory;
    private RabbitAdmin admin;
    private RabbitTemplate template;

    @BeforeEach
    void connect() {
        connectionFactory = new CachingConnectionFactory(RABBIT.getHost(), RABBIT.getMappedPort(5672));
        // as spring.rabbitmq.publisher-confirm-type=correlated and spring.rabbitmq.publisher-returns=true
        connectionFactory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        connectionFactory.setPublisherReturns(true);
        admin = new RabbitAdmin(connectionFactory);
        template = new RabbitMQConfig().rabbitTemplate(connectionFactory, new JacksonJsonMessageConverter());
    }

    @AfterEach
    void cleanUp() {
        admin.deleteQueue(QUEUE);
        admin.deleteExchange(RabbitMQConfig.DOC_EXCHANGE);
        connectionFactory.destroy();
    }

    @Test
    void aRoutedMessageIsSentAndDelivered() {
        DirectExchange exchange = new DirectExchange(RabbitMQConfig.DOC_EXCHANGE);
        Queue queue = new Queue(QUEUE, false);
        admin.declareExchange(exchange);
        admin.declareQueue(queue);
        admin.declareBinding(BindingBuilder.bind(queue).to(exchange).with(RabbitMQConfig.DOC_ROUTING_KEY));
        OutboxMessage row = pending();

        publisher().publishPendingMessages();

        verify(repository).markAsSent(eq(row.getId()), any(Instant.class));
        verify(repository, never()).markAsFailed(any(), anyString());
        assertThat(template.receive(QUEUE, 5000)).isNotNull();
    }

    @Test
    void anUnroutableMessageIsNotSent() {
        admin.declareExchange(new DirectExchange(RabbitMQConfig.DOC_EXCHANGE)); // no queue bound
        OutboxMessage row = pending();

        publisher().publishPendingMessages();

        verify(repository).markAsFailed(eq(row.getId()), contains("could not route"));
        verify(repository, never()).markAsSent(any(), any());
    }

    @Test
    void aMessageToAMissingExchangeIsNotSent() {
        OutboxMessage row = pending(); // the exchange does not exist: the broker closes the channel

        publisher().publishPendingMessages();

        verify(repository).markAsFailed(eq(row.getId()), anyString());
        verify(repository, never()).markAsSent(any(), any());
    }

    private OutboxMessagePublisher publisher() {
        return new OutboxMessagePublisher(repository, template, JSON, mock(GeneratedDocumentService.class),
                mock(org.springframework.transaction.PlatformTransactionManager.class), 5000);
    }

    private OutboxMessage pending() {
        OutboxMessage row = new OutboxMessage();
        row.setId(UUID.randomUUID());
        row.setAggregateId(UUID.randomUUID());
        row.setType("DOCUMENT_GENERATION");
        row.setPayload(JSON.writeValueAsString(new DocumentGenerationMessage(UUID.randomUUID(), row.getId(),
                row.getAggregateId(), "EXCEL", "user", false, null, 0)));
        when(repository.findPendingIds(any())).thenReturn(List.of(row.getId()));
        when(repository.findAndLockPendingById(row.getId())).thenReturn(java.util.Optional.of(row));
        return row;
    }
}
