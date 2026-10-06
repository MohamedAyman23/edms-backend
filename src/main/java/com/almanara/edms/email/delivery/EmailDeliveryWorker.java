package com.almanara.edms.email.delivery;

import java.util.Optional;
import java.util.UUID;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.almanara.edms.common.config.RabbitMQConfig;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Delivers emails queued by the email module: claim (idempotency), send, record the outcome.
 * <ul>
 * <li>Not claimable (unknown, already SENT or FAILED): acknowledged without sending, so redeliveries are safe.</li>
 * <li>Permanent failure: the email is marked FAILED and the message acknowledged, no retry and no dead letter.</li>
 * <li>Any other failure releases the email (back to QUEUED) and is rethrown: the container retries it, then
 * {@link EmailDeliveryFailureRecoverer} marks the email FAILED and dead-letters the message.</li>
 * </ul>
 * The store comes from the email module; until one exists, messages are retried and dead-lettered, never lost.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EmailDeliveryWorker {

    private final ObjectProvider<EmailDeliveryStore> stores;
    private final EmailSender sender;

    @RabbitListener(queues = RabbitMQConfig.EMAIL_DELIVERY_QUEUE, containerFactory = "emailDeliveryContainerFactory")
    public void deliver(EmailDeliveryMessage message) {
        if (message == null || message.emailId() == null) {
            log.error("Email delivery message without an email id: {}", message);
            return; // nothing to retry or mark
        }
        UUID emailId = message.emailId();
        EmailDeliveryStore store = stores.getIfAvailable();
        if (store == null) {
            throw new IllegalStateException("No email delivery store is configured for email " + emailId);
        }

        Optional<OutgoingEmail> email = store.claim(emailId);
        if (email.isEmpty()) {
            log.info("Email {} is not deliverable (unknown or already finished): message {} skipped", emailId,
                    message.messageId());
            return;
        }

        String providerMessageId;
        try {
            providerMessageId = sender.send(email.get());
        } catch (EmailDeliveryException e) {
            if (e.isRetryable()) {
                store.release(emailId); // the container's retry must be able to claim it again
                throw e;
            }
            log.error("Email {} failed permanently: {}", emailId, e.getMessage());
            store.markFailed(emailId, e.getMessage());
            return;
        } catch (RuntimeException e) {
            store.release(emailId);
            throw e;
        }
        store.markSent(emailId, sender.provider(), providerMessageId);
        log.info("Email {} sent via {}", emailId, sender.provider());
    }
}
