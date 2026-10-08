package com.almanara.edms.email.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.aopalliance.aop.Advice;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerEndpoint;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.common.config.RabbitMQConfig;

/** The email delivery worker's concurrency, prefetch and retry come from configuration (app.email.worker.*). */
class EmailDeliveryContainerFactoryTest {

    @Test
    void theConfiguredWorkerSettingsAreApplied() {
        SimpleRabbitListenerContainerFactory factory = new RabbitMQConfig().emailDeliveryContainerFactory(
                mock(ConnectionFactory.class), new JacksonJsonMessageConverter(),
                mock(EmailDeliveryFailureRecoverer.class), 3, 7, 11, 4, 250, 3.0, 9000);

        SimpleRabbitListenerEndpoint endpoint = new SimpleRabbitListenerEndpoint();
        endpoint.setId("settings");
        endpoint.setQueueNames(RabbitMQConfig.EMAIL_DELIVERY_QUEUE);
        endpoint.setMessageListener(message -> {
        });
        SimpleMessageListenerContainer container = factory.createListenerContainer(endpoint);

        assertThat(ReflectionTestUtils.getField(container, "concurrentConsumers")).isEqualTo(3);
        assertThat(ReflectionTestUtils.getField(container, "maxConcurrentConsumers")).isEqualTo(7);
        assertThat(ReflectionTestUtils.getField(container, "prefetchCount")).isEqualTo(11);
        assertThat(ReflectionTestUtils.getField(container, "defaultRequeueRejected")).isEqualTo(false);
        assertThat((Advice[]) ReflectionTestUtils.getField(container, "adviceChain")).hasSize(1);
    }
}
