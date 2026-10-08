package com.almanara.edms.email.delivery;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.beans.factory.ObjectProvider;

/** Exhausted retries: the email is marked FAILED (best effort) and the message is always dead-lettered. */
class EmailDeliveryFailureRecovererTest {

    private final EmailDeliveryStore store = mock(EmailDeliveryStore.class);
    private final MessageRecoverer deadLetter = mock(MessageRecoverer.class);
    private final UUID emailId = UUID.randomUUID();

    @Test
    void marksTheEmailFailedThenDeadLetters() {
        Message message = message("{\"messageId\":\"" + UUID.randomUUID() + "\",\"emailId\":\"" + emailId + "\"}");
        RuntimeException cause = new RuntimeException("wrapper", new IllegalStateException("HTTP 503"));

        recoverer(store).recover(message, cause);

        InOrder order = inOrder(store, deadLetter);
        order.verify(store).markFailed(eq(emailId), contains("HTTP 503"));
        order.verify(deadLetter).recover(message, cause);
    }

    @Test
    void stillDeadLettersWhenMarkingFails() {
        Message message = message("{\"messageId\":null,\"emailId\":\"" + emailId + "\"}");
        doThrow(new RuntimeException("db down")).when(store).markFailed(any(), any());
        RuntimeException cause = new RuntimeException("x");

        recoverer(store).recover(message, cause);

        verify(deadLetter).recover(message, cause);
    }

    @Test
    void stillDeadLettersAnUnreadableMessageOrWithoutAStore() {
        Message garbage = message("not json");
        RuntimeException cause = new RuntimeException("x");
        recoverer(store).recover(garbage, cause);
        verify(deadLetter).recover(garbage, cause);
        verifyNoInteractions(store);

        Message valid = message("{\"messageId\":null,\"emailId\":\"" + emailId + "\"}");
        recoverer(null).recover(valid, cause);
        verify(deadLetter).recover(valid, cause);
    }

    private EmailDeliveryFailureRecoverer recoverer(EmailDeliveryStore store) {
        @SuppressWarnings("unchecked")
        ObjectProvider<EmailDeliveryStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        return new EmailDeliveryFailureRecoverer(deadLetter, provider);
    }

    private static Message message(String body) {
        return new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }
}
