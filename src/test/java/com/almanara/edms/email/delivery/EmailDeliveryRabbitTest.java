package com.almanara.edms.email.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.MethodRabbitListenerEndpoint;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.amqp.rabbit.retry.RepublishMessageRecoverer;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.handler.annotation.support.DefaultMessageHandlerMethodFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.support.LoopbackContainers;

import tools.jackson.databind.json.JsonMapper;

/**
 * Against a real RabbitMQ with the application's email topology: an EMAIL outbox message reaches the new delivery
 * worker (never the legacy queue), legacy SendEmailRequests still reach only the legacy queue, and exhausted retries
 * mark the email FAILED and dead-letter the message. Skipped (not passed) when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class EmailDeliveryRabbitTest {

    @Container
    private static final GenericContainer<?> RABBIT = LoopbackContainers.bind(new GenericContainer<>("rabbitmq:3.13-alpine"))
            .withExposedPorts(5672)
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

    private final RabbitMQConfig config = new RabbitMQConfig();
    private final JacksonJsonMessageConverter converter = new JacksonJsonMessageConverter();
    private final EmailDeliveryStore store = mock(EmailDeliveryStore.class);
    private final EmailSender sender = mock(EmailSender.class);
    private final UUID emailId = UUID.randomUUID();
    private CachingConnectionFactory connectionFactory;
    private RabbitAdmin admin;
    private RabbitTemplate template;
    private SimpleMessageListenerContainer container;

    @BeforeEach
    void connect() {
        connectionFactory = new CachingConnectionFactory(RABBIT.getHost(), RABBIT.getMappedPort(5672));
        connectionFactory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        connectionFactory.setPublisherReturns(true);
        admin = new RabbitAdmin(connectionFactory);
        template = config.rabbitTemplate(connectionFactory, converter);
        for (DirectExchange exchange : List.of(config.emailExchange(), config.emailDlx())) {
            admin.declareExchange(exchange);
        }
        for (Queue queue : List.of(config.emailQueue(), config.emailDlq(), config.emailDeliveryQueue(),
                config.emailDeliveryDlq())) {
            admin.declareQueue(queue);
            admin.purgeQueue(queue.getName());
        }
        for (Binding binding : List.of(config.emailBinding(), config.emailDlqBinding(), config.emailDeliveryBinding(),
                config.emailDeliveryDlqBinding())) {
            admin.declareBinding(binding);
        }
        when(sender.provider()).thenReturn("GRAPH");
    }

    @AfterEach
    void cleanUp() {
        if (container != null) {
            container.stop();
        }
        connectionFactory.destroy();
    }

    @Test
    void anEmailOutboxMessageReachesTheNewWorkerAndNeverTheLegacyQueue() throws Exception {
        OutgoingEmail email = new OutgoingEmail(emailId, "noreply@almanara.com",
                List.of(new OutgoingEmail.Address("to@example.com", null)), null, null, "s", "<p>b</p>", "b", null);
        when(store.claim(emailId)).thenReturn(Optional.of(email));
        when(sender.send(email)).thenReturn(null);
        startWorker(2);

        outbox().enqueue(emailId, OutboxMessagePublisher.EMAIL, new EmailDeliveryMessage(UUID.randomUUID(), emailId));

        verify(store, timeout(10_000)).markSent(emailId, "GRAPH", null);
        verify(sender).send(email);
        assertThat(template.receive(RabbitMQConfig.EMAIL_QUEUE, 200)).isNull();
    }

    @Test
    void legacyEmailRequestsStillReachOnlyTheLegacyQueue() {
        SendEmailRequest legacy = new SendEmailRequest("to@example.com", "t", Map.of(), null, null, null);

        template.convertAndSend(RabbitMQConfig.EMAIL_EXCHANGE, RabbitMQConfig.EMAIL_ROUTING_KEY, legacy);

        assertThat(template.receive(RabbitMQConfig.EMAIL_QUEUE, 5_000)).isNotNull();
        assertThat(template.receive(RabbitMQConfig.EMAIL_DELIVERY_QUEUE, 200)).isNull();
    }

    @Test
    void exhaustedRetriesMarkTheEmailFailedAndDeadLetterTheMessage() throws Exception {
        OutgoingEmail email = new OutgoingEmail(emailId, "noreply@almanara.com",
                List.of(new OutgoingEmail.Address("to@example.com", null)), null, null, "s", "<p>b</p>", "b", null);
        when(store.claim(emailId)).thenReturn(Optional.of(email));
        when(sender.send(email)).thenThrow(EmailDeliveryException.retryable("HTTP 503", null));
        startWorker(2);

        template.convertAndSend(RabbitMQConfig.EMAIL_EXCHANGE, RabbitMQConfig.EMAIL_DELIVERY_ROUTING_KEY,
                new EmailDeliveryMessage(UUID.randomUUID(), emailId));

        verify(store, timeout(10_000)).markFailed(eq(emailId), contains("HTTP 503"));
        verify(sender, timeout(10_000).atLeast(2)).send(email); // retried before giving up
        assertThat(template.receive(RabbitMQConfig.EMAIL_DELIVERY_DLQ, 5_000)).isNotNull();
        verify(store, never()).markSent(any(), anyString(), any());
    }

    /** The real worker method on a container built by the application's factory, with fast test back-off. */
    private void startWorker(int maxRetries) throws Exception {
        ObjectProvider<EmailDeliveryStore> stores = provider();
        EmailDeliveryFailureRecoverer recoverer = new EmailDeliveryFailureRecoverer(new RepublishMessageRecoverer(
                template, RabbitMQConfig.EMAIL_DLX, RabbitMQConfig.EMAIL_DELIVERY_DLQ_ROUTING_KEY), stores);
        SimpleRabbitListenerContainerFactory factory = config.emailDeliveryContainerFactory(connectionFactory,
                converter, recoverer, 1, 1, 1, maxRetries, 10, 1.0, 10);
        DefaultMessageHandlerMethodFactory handlers = new DefaultMessageHandlerMethodFactory();
        handlers.afterPropertiesSet();
        MethodRabbitListenerEndpoint endpoint = new MethodRabbitListenerEndpoint();
        endpoint.setId("email-delivery-test-" + UUID.randomUUID());
        endpoint.setQueueNames(RabbitMQConfig.EMAIL_DELIVERY_QUEUE);
        endpoint.setBean(new EmailDeliveryWorker(stores, sender));
        endpoint.setMethod(EmailDeliveryWorker.class.getMethod("deliver", EmailDeliveryMessage.class));
        endpoint.setMessageHandlerMethodFactory(handlers);
        container = factory.createListenerContainer(endpoint);
        container.afterPropertiesSet();
        container.start();
    }

    /** The outbox publisher with an in-memory table, publishing at once (no surrounding transaction). */
    private OutboxMessagePublisher outbox() {
        OutboxRepository repository = mock(OutboxRepository.class);
        Map<UUID, OutboxMessage> rows = new HashMap<>();
        when(repository.save(any(OutboxMessage.class))).thenAnswer(inv -> {
            OutboxMessage row = inv.getArgument(0);
            row.setId(UUID.randomUUID());
            rows.put(row.getId(), row);
            return row;
        });
        when(repository.findAndLockPendingById(any())).thenAnswer(inv -> Optional.ofNullable(rows.get(inv
                .getArgument(0))));
        return new OutboxMessagePublisher(repository, template, JsonMapper.builder().build(),
                mock(GeneratedDocumentService.class), mock(PlatformTransactionManager.class), 5_000);
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<EmailDeliveryStore> provider() {
        ObjectProvider<EmailDeliveryStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        return provider;
    }
}
