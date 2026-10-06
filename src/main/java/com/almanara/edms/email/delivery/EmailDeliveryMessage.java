package com.almanara.edms.email.delivery;

import java.util.UUID;

/**
 * The outbox payload of one email to deliver ({@code OutboxMessagePublisher.EMAIL}). It carries only the email's id:
 * the content, recipients and attachments are read by the worker through {@link EmailDeliveryStore}, never sent
 * through the broker.
 *
 * @param messageId unique per publish, for log correlation (a redelivery repeats it)
 * @param emailId   the email to deliver
 */
public record EmailDeliveryMessage(UUID messageId, UUID emailId) {
}
