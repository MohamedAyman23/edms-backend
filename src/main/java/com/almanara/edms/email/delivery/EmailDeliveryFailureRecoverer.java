package com.almanara.edms.email.delivery;

import java.util.Map;
import java.util.UUID;

import org.springframework.amqp.core.AmqpTemplate;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.almanara.edms.common.config.RabbitMQConfig;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;

/**
 * Called once by the retry interceptor when an email delivery message has exhausted its retries: marks the email
 * FAILED (it would otherwise stay PROCESSING) and republishes the message to the email dead-letter exchange.
 * Marking is best-effort and never throws, so the message is always dead-lettered and never loops.
 */
@Slf4j
@Component
public class EmailDeliveryFailureRecoverer implements MessageRecoverer {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MessageRecoverer deadLetterRecoverer;
    private final ObjectProvider<EmailDeliveryStore> stores;

    @Autowired
    public EmailDeliveryFailureRecoverer(RabbitTemplate rabbitTemplate, ObjectProvider<EmailDeliveryStore> stores) {
        this(new SanitizedRepublisher(rabbitTemplate, RabbitMQConfig.EMAIL_DLX,
                RabbitMQConfig.EMAIL_DELIVERY_DLQ_ROUTING_KEY), stores);
    }

    EmailDeliveryFailureRecoverer(MessageRecoverer deadLetterRecoverer, ObjectProvider<EmailDeliveryStore> stores) {
        this.deadLetterRecoverer = deadLetterRecoverer;
        this.stores = stores;
    }

    @Override
    public void recover(Message message, Throwable cause) {
        markFailed(message, cause);
        deadLetterRecoverer.recover(message, cause);
    }

    private void markFailed(Message message, Throwable cause) {
        try {
            UUID emailId = JSON.readValue(message.getBody(), EmailDeliveryMessage.class).emailId();
            EmailDeliveryStore store = stores.getIfAvailable();
            if (emailId == null || store == null) {
                log.error("Email delivery retries exhausted ({}); email {} not marked: {}", errorCode(cause),
                        emailId, store == null ? "no delivery store" : "no email id");
                return;
            }
            // Stored on the email: the code only, never the provider's or the exception's message
            store.markFailed(emailId, errorCode(cause) + ": " + STORED_MESSAGE);
            log.error("Email delivery retries exhausted for email {}: marked FAILED ({})", emailId,
                    errorCode(cause));
        } catch (RuntimeException e) {
            log.error("Could not mark the email of an exhausted delivery message FAILED: {}",
                    e.getClass().getSimpleName());
        }
    }

    static final String STORED_MESSAGE = "Email delivery failed after retries";

    private static Throwable deepestCause(Throwable cause) {
        Throwable root = cause;
        while (root != null && root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root;
    }

    /** The simple class name of the deepest cause. */
    private static String errorCode(Throwable cause) {
        Throwable root = deepestCause(cause);
        String name = root == null ? "" : root.getClass().getSimpleName();
        return name.isEmpty() ? "Error" : name;
    }

    /**
     * Republishes the message to the dead-letter exchange like {@code RepublishMessageRecoverer}, but without its
     * {@code x-exception-message} / {@code x-exception-stacktrace} headers (a provider's message can name mailboxes
     * and a stack trace names internals): the copy carries the original body and properties, plus only
     * {@code x-error-code} (the deepest cause's simple class name) and {@code x-original-routing-key}.
     */
    static final class SanitizedRepublisher implements MessageRecoverer {

        static final String ERROR_CODE_HEADER = "x-error-code";
        static final String ORIGINAL_ROUTING_KEY_HEADER = "x-original-routing-key";

        private final AmqpTemplate template;
        private final String exchange;
        private final String routingKey;

        SanitizedRepublisher(AmqpTemplate template, String exchange, String routingKey) {
            this.template = template;
            this.exchange = exchange;
            this.routingKey = routingKey;
        }

        @Override
        public void recover(Message message, Throwable cause) {
            MessageProperties source = message.getMessageProperties();
            MessageProperties properties = new MessageProperties();
            properties.setContentType(source.getContentType());
            properties.setContentEncoding(source.getContentEncoding());
            properties.setMessageId(source.getMessageId());
            properties.setCorrelationId(source.getCorrelationId());
            properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            for (Map.Entry<String, Object> header : source.getHeaders().entrySet()) {
                String name = header.getKey();
                if (!name.startsWith("x-exception") && !name.equals(ERROR_CODE_HEADER)
                        && !name.equals(ORIGINAL_ROUTING_KEY_HEADER)) {
                    properties.setHeader(name, header.getValue());
                }
            }
            properties.setHeader(ERROR_CODE_HEADER, errorCode(cause));
            if (source.getReceivedRoutingKey() != null) {
                properties.setHeader(ORIGINAL_ROUTING_KEY_HEADER, source.getReceivedRoutingKey());
            }
            template.send(exchange, routingKey, new Message(message.getBody(), properties));
        }
    }
}
