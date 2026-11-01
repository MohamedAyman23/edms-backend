package com.almanara.edms.email.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.amqp.core.AmqpTemplate;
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
        // the code of the deepest cause only: never its message
        order.verify(store).markFailed(eq(emailId), eq("IllegalStateException: " + EmailDeliveryFailureRecoverer.STORED_MESSAGE));
        order.verify(deadLetter).recover(message, cause);
    }

    @Test
    void theStoredErrorNeverCarriesTheExceptionMessage() {
        Message message = message("{\"messageId\":null,\"emailId\":\"" + emailId + "\"}");
        RuntimeException cause = new RuntimeException("Graph rejected mailbox secret@example.com");

        recoverer(store).recover(message, cause);

        ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(store).markFailed(eq(emailId), stored.capture());
        assertThat(stored.getValue()).startsWith("RuntimeException:").doesNotContain("secret@example.com");
    }

    @Test
    void theDeadLetterCopyHasNoExceptionHeadersOnlyTheErrorCodeAndOriginalRoutingKey() {
        AmqpTemplate amqp = mock(AmqpTemplate.class);
        MessageProperties properties = new MessageProperties();
        properties.setContentType("application/json");
        properties.setReceivedRoutingKey("edms.email.deliver");
        properties.setHeader("__TypeId__", "com.almanara.edms.email.delivery.EmailDeliveryMessage");
        properties.setHeader("x-exception-message", "secret@example.com");
        properties.setHeader("x-exception-stacktrace", "at com.almanara.Internal");
        Message original = new Message(("{\"emailId\":\"" + emailId + "\"}").getBytes(StandardCharsets.UTF_8),
                properties);
        RuntimeException cause = new RuntimeException("wrapper", new IllegalStateException("HTTP 503 secret"));

        new EmailDeliveryFailureRecoverer.SanitizedRepublisher(amqp, "edms.email.dlx", "edms.email.delivery.failed")
                .recover(original, cause);

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(amqp).send(eq("edms.email.dlx"), eq("edms.email.delivery.failed"), sent.capture());
        Map<String, Object> headers = sent.getValue().getMessageProperties().getHeaders();
        assertThat(headers.keySet()).noneMatch(name -> name.startsWith("x-exception"));
        assertThat(headers).containsEntry("x-error-code", "IllegalStateException")
                .containsEntry("x-original-routing-key", "edms.email.deliver")
                .containsEntry("__TypeId__", "com.almanara.edms.email.delivery.EmailDeliveryMessage");
        assertThat(headers.values()).noneMatch(value -> String.valueOf(value).contains("secret"));
        assertThat(sent.getValue().getBody()).isEqualTo(original.getBody());
        assertThat(sent.getValue().getMessageProperties().getContentType()).isEqualTo("application/json");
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
