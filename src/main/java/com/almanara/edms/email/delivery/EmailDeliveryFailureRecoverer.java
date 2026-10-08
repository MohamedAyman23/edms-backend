package com.almanara.edms.email.delivery;

import java.util.UUID;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.rabbit.retry.RepublishMessageRecoverer;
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
        this(new RepublishMessageRecoverer(rabbitTemplate, RabbitMQConfig.EMAIL_DLX,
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
                log.error("Email delivery retries exhausted ({}); email {} not marked: {}", rootMessage(cause),
                        emailId, store == null ? "no delivery store" : "no email id");
                return;
            }
            store.markFailed(emailId, rootMessage(cause));
            log.error("Email delivery retries exhausted for email {}: marked FAILED ({})", emailId,
                    rootMessage(cause));
        } catch (RuntimeException e) {
            log.error("Could not mark the email of an exhausted delivery message FAILED: {}", e.getMessage());
        }
    }

    private static String rootMessage(Throwable cause) {
        Throwable root = cause;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getClass().getSimpleName() + ": " + root.getMessage();
    }
}
