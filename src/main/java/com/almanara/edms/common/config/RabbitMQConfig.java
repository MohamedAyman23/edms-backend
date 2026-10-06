package com.almanara.edms.common.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.RepublishMessageRecoverer;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.almanara.edms.document.engine.messaging.DocumentGenerationFailureRecoverer;
import com.almanara.edms.email.delivery.EmailDeliveryFailureRecoverer;

@Configuration
public class RabbitMQConfig {

    // ==================== EMAIL ====================
    public static final String EMAIL_QUEUE = "edms.email.queue";
    public static final String EMAIL_EXCHANGE = "edms.email.exchange";
    public static final String EMAIL_ROUTING_KEY = "edms.email.routing.key";
    public static final String EMAIL_DLX = "edms.email.dlx";
    public static final String EMAIL_DLQ = "edms.email.dlq";
    public static final String EMAIL_DLQ_ROUTING_KEY = "edms.email.dlq"; // kept equal to EMAIL_DLQ on purpose; now explicit

    // ==================== EMAIL DELIVERY (new email module; same exchange and DLX, own queues) ====================
    // The legacy EMAIL_QUEUE carries SendEmailRequest; delivery messages get their own queue so neither consumer
    // ever receives the other's payload.
    public static final String EMAIL_DELIVERY_QUEUE = "edms.email.delivery.queue";
    public static final String EMAIL_DELIVERY_ROUTING_KEY = "edms.email.deliver";
    public static final String EMAIL_DELIVERY_DLQ = "edms.email.delivery.dlq";
    public static final String EMAIL_DELIVERY_DLQ_ROUTING_KEY = "edms.email.delivery.failed";

    // ==================== DOCUMENT GENERATION ====================
    public static final String DOC_EXCHANGE = "edms.document.exchange";
    public static final String DOC_QUEUE = "edms.document.queue";
    public static final String DOC_ROUTING_KEY = "edms.document.generate";
    public static final String DOC_DLX = "edms.document.dlx";
    public static final String DOC_DLQ = "edms.document.dlq";
    public static final String DOC_DLQ_ROUTING_KEY = "edms.document.failed";

    // ---------- Email beans ----------
    @Bean
    public Queue emailQueue() {
        return QueueBuilder.durable(EMAIL_QUEUE)
                .deadLetterExchange(EMAIL_DLX)
                .deadLetterRoutingKey(EMAIL_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue emailDlq() {
        return QueueBuilder.durable(EMAIL_DLQ).build();
    }

    @Bean
    public DirectExchange emailExchange() {
        return ExchangeBuilder.directExchange(EMAIL_EXCHANGE).durable(true).build();
    }

    @Bean
    public DirectExchange emailDlx() {
        return ExchangeBuilder.directExchange(EMAIL_DLX).durable(true).build();
    }

    @Bean
    public Binding emailBinding() {
        return BindingBuilder.bind(emailQueue())
                .to(emailExchange())
                .with(EMAIL_ROUTING_KEY);
    }

    @Bean
    public Binding emailDlqBinding() {
        return BindingBuilder.bind(emailDlq())
                .to(emailDlx())
                .with(EMAIL_DLQ_ROUTING_KEY);
    }

    // ---------- Email delivery beans ----------
    @Bean
    public Queue emailDeliveryQueue() {
        return QueueBuilder.durable(EMAIL_DELIVERY_QUEUE)
                .deadLetterExchange(EMAIL_DLX)
                .deadLetterRoutingKey(EMAIL_DELIVERY_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue emailDeliveryDlq() {
        return QueueBuilder.durable(EMAIL_DELIVERY_DLQ).build();
    }

    @Bean
    public Binding emailDeliveryBinding() {
        return BindingBuilder.bind(emailDeliveryQueue())
                .to(emailExchange())
                .with(EMAIL_DELIVERY_ROUTING_KEY);
    }

    @Bean
    public Binding emailDeliveryDlqBinding() {
        return BindingBuilder.bind(emailDeliveryDlq())
                .to(emailDlx())
                .with(EMAIL_DELIVERY_DLQ_ROUTING_KEY);
    }

    // ---------- Document Generation beans ----------
    @Bean
    public Queue documentQueue() {
        return QueueBuilder.durable(DOC_QUEUE)
                .deadLetterExchange(DOC_DLX)
                .deadLetterRoutingKey(DOC_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue documentDlq() {
        return QueueBuilder.durable(DOC_DLQ).build();
    }

    @Bean
    public DirectExchange documentExchange() {
        return ExchangeBuilder.directExchange(DOC_EXCHANGE).durable(true).build();
    }

    @Bean
    public DirectExchange documentDlx() {
        return ExchangeBuilder.directExchange(DOC_DLX).durable(true).build();
    }

    @Bean
    public Binding documentBinding() {
        return BindingBuilder.bind(documentQueue())
                .to(documentExchange())
                .with(DOC_ROUTING_KEY);
    }

    @Bean
    public Binding documentDlqBinding() {
        return BindingBuilder.bind(documentDlq())
                .to(documentDlx())
                .with(DOC_DLQ_ROUTING_KEY);
    }

    // ---------- Shared message converter ----------
    @Bean
    public MessageConverter messageConverter() {
        return new JacksonJsonMessageConverter();
    }

    // ---------- Shared RabbitTemplate ----------
    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, MessageConverter messageConverter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(messageConverter);
        // An unroutable message comes back as a return instead of being dropped; the outbox attaches it to the
        // publish's CorrelationData and never counts it as sent.
        template.setMandatory(true);
        return template;
    }

    // ---------- Generic container factory (no retry — used unless a listener opts into one below) ----------
    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory,
            MessageConverter messageConverter) {

        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(messageConverter);
        factory.setDefaultRequeueRejected(false);
        return factory;
    }

    // ---------- Email container factory: in-JVM retry, then republish to DLX ----------
    // NOTE: any @RabbitListener consuming EMAIL_QUEUE must set
    // @RabbitListener(..., containerFactory = "emailRetryContainerFactory")
    // or it will silently fall back to the no-retry factory above.
    @Bean
    public SimpleRabbitListenerContainerFactory emailRetryContainerFactory(
            ConnectionFactory connectionFactory,
            MessageConverter messageConverter,
            RabbitTemplate rabbitTemplate) {

        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(messageConverter);
        factory.setDefaultRequeueRejected(false);
        factory.setPrefetchCount(5);
        factory.setConcurrentConsumers(2);
        factory.setMaxConcurrentConsumers(4);

        factory.setAdviceChain(
                RetryInterceptorBuilder.stateless()
                        .maxRetries(2)
                        .backOffOptions(1000, 2.0, 5000)
                        .recoverer(new RepublishMessageRecoverer(
                                rabbitTemplate,
                                EMAIL_DLX,
                                EMAIL_DLQ_ROUTING_KEY))
                        .build());
        return factory;
    }

    // ---------- Email delivery container factory: tunable per deployment, retry then FAILED + DLQ ----------
    // NOTE: any @RabbitListener consuming EMAIL_DELIVERY_QUEUE must set
    // @RabbitListener(..., containerFactory = "emailDeliveryContainerFactory")
    @Bean
    public SimpleRabbitListenerContainerFactory emailDeliveryContainerFactory(
            ConnectionFactory connectionFactory,
            MessageConverter messageConverter,
            EmailDeliveryFailureRecoverer emailDeliveryRecoverer,
            @Value("${app.email.worker.concurrency:2}") int concurrency,
            @Value("${app.email.worker.max-concurrency:4}") int maxConcurrency,
            @Value("${app.email.worker.prefetch:5}") int prefetch,
            @Value("${app.email.worker.max-retries:2}") int maxRetries,
            @Value("${app.email.worker.retry-initial-interval-ms:1000}") long initialInterval,
            @Value("${app.email.worker.retry-multiplier:2.0}") double multiplier,
            @Value("${app.email.worker.retry-max-interval-ms:5000}") long maxInterval) {

        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(messageConverter);
        factory.setDefaultRequeueRejected(false);
        factory.setPrefetchCount(prefetch);
        factory.setConcurrentConsumers(concurrency);
        factory.setMaxConcurrentConsumers(maxConcurrency);
        factory.setAdviceChain(
                RetryInterceptorBuilder.stateless()
                        .maxRetries(maxRetries)
                        .backOffOptions(initialInterval, multiplier, maxInterval)
                        // marks the email FAILED once retries are exhausted, then republishes to the DLX
                        .recoverer(emailDeliveryRecoverer)
                        .build());
        return factory;
    }

    // ---------- Document container factory: same retry pattern, tuned for heavier work ----------
    // NOTE: any @RabbitListener consuming DOC_QUEUE must set
    // @RabbitListener(..., containerFactory = "documentGenerationContainerFactory")
    @Bean
    public SimpleRabbitListenerContainerFactory documentGenerationContainerFactory(
            ConnectionFactory connectionFactory,
            MessageConverter messageConverter,
            DocumentGenerationFailureRecoverer documentGenerationRecoverer) {

        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(messageConverter);

        // Don't requeue forever; after retries are exhausted the recoverer republishes to the DLX.
        factory.setDefaultRequeueRejected(false);

        // Throughput / heavy file generation tuning
        factory.setPrefetchCount(1);
        factory.setConcurrentConsumers(2);
        factory.setMaxConcurrentConsumers(8);
        factory.setMissingQueuesFatal(false);

        // Actual retry (previously missing — messages were dead-lettered on the first failure)
        factory.setAdviceChain(
                RetryInterceptorBuilder.stateless()
                        .maxRetries(3)
                        .backOffOptions(2000, 2.0, 15000)
                        // marks the document FAILED once retries are exhausted, then republishes to the DLX
                        .recoverer(documentGenerationRecoverer)
                        .build());

        return factory;
    }
}