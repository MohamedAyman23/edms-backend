package com.almanara.edms.email.delivery;

import java.util.UUID;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.almanara.edms.common.config.RabbitMQConfig;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Consumes the email delivery dead-letter queue. Normally {@link EmailDeliveryFailureRecoverer} has already marked the
 * email FAILED; this covers a message dead-lettered any other way (rejected, or the recoverer's marking failed), so no
 * email is left QUEUED or PROCESSING behind a dead letter.
 * <p>
 * Idempotent: {@link EmailDeliveryStore#markFailed} only moves a QUEUED or PROCESSING email, so a SENT or already
 * FAILED email is left alone and a redelivery changes nothing. Logs the email id only.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EmailDeliveryDlqListener {

    /** Grep-able alert marker of a dead-lettered email delivery. */
    static final String MARKER = "EMAIL_DELIVERY_DEAD_LETTERED";

    static final String REASON = "Email delivery was dead-lettered";

    private final ObjectProvider<EmailDeliveryStore> stores;

    @RabbitListener(queues = RabbitMQConfig.EMAIL_DELIVERY_DLQ)
    public void handleDlq(EmailDeliveryMessage message) {
        UUID emailId = message == null ? null : message.emailId();
        if (emailId == null) {
            log.error("{} without an email id", MARKER);
            return;
        }
        log.error("{} emailId={}", MARKER, emailId);
        EmailDeliveryStore store = stores.getIfAvailable();
        if (store == null) {
            return;
        }
        try {
            store.markFailed(emailId, REASON);
        } catch (RuntimeException e) {
            // never rethrown: this queue has no further dead letter, and a stale PROCESSING email is recovered anyway
            log.error("{} emailId={}: could not mark it FAILED ({})", MARKER, emailId, e.getClass().getSimpleName());
        }
    }
}
