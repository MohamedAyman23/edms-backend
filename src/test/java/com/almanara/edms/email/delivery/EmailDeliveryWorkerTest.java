package com.almanara.edms.email.delivery;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** The worker's boundary: only claimed emails are sent; outcomes are recorded; failures are classified. */
class EmailDeliveryWorkerTest {

    private final EmailDeliveryStore store = mock(EmailDeliveryStore.class);
    private final EmailSender sender = mock(EmailSender.class);
    private final UUID emailId = UUID.randomUUID();
    private final EmailDeliveryMessage message = new EmailDeliveryMessage(UUID.randomUUID(), emailId);
    private final OutgoingEmail email = new OutgoingEmail(emailId, "noreply@almanara.com",
            List.of(new OutgoingEmail.Address("to@example.com", null)), null, null, "s", "<p>b</p>", "b", null);
    private EmailDeliveryWorker worker;

    @BeforeEach
    void setUp() {
        worker = new EmailDeliveryWorker(provider(store), sender);
        when(sender.provider()).thenReturn("GRAPH");
    }

    @Test
    void aClaimedEmailIsSentAndMarkedSent() {
        when(store.claim(emailId)).thenReturn(Optional.of(email));
        when(sender.send(email)).thenReturn("provider-id");

        worker.deliver(message);

        verify(sender).send(email);
        verify(store).markSent(emailId, "GRAPH", "provider-id");
        verify(store, never()).markFailed(any(), anyString());
    }

    @Test
    void anEmailThatCannotBeClaimedIsNotSentAgain() {
        // already SENT (a redelivery or a duplicate publish), FAILED, or unknown
        when(store.claim(emailId)).thenReturn(Optional.empty());

        worker.deliver(message);

        verify(sender, never()).send(any());
        verify(store, never()).markSent(any(), any(), any());
        verify(store, never()).markFailed(any(), anyString());
    }

    @Test
    void aPermanentFailureMarksTheEmailFailedWithoutRetrying() {
        when(store.claim(emailId)).thenReturn(Optional.of(email));
        when(sender.send(email)).thenThrow(EmailDeliveryException.permanent("HTTP 400 bad recipient", null));

        worker.deliver(message); // returns normally: acknowledged, no retry, no dead letter

        verify(store).markFailed(emailId, "HTTP 400 bad recipient");
        verify(store, never()).markSent(any(), any(), any());
        verify(store, never()).release(any());
    }

    @Test
    void aRetryableFailureReleasesTheEmailAndIsRethrownForTheContainerRetry() {
        when(store.claim(emailId)).thenReturn(Optional.of(email));
        EmailDeliveryException throttled = EmailDeliveryException.retryable("HTTP 429", null);
        when(sender.send(email)).thenThrow(throttled);

        assertThatThrownBy(() -> worker.deliver(message)).isSameAs(throttled);

        verify(store).release(emailId); // so the retry can claim it again
        verify(store, never()).markFailed(any(), anyString());
        verify(store, never()).markSent(any(), any(), any());
    }

    @Test
    void anUnclassifiedFailureCountsAsRetryable() {
        when(store.claim(emailId)).thenReturn(Optional.of(email));
        when(sender.send(email)).thenThrow(new IllegalStateException("connection reset"));

        assertThatThrownBy(() -> worker.deliver(message)).isInstanceOf(IllegalStateException.class);

        verify(store).release(emailId);
        verify(store, never()).markFailed(any(), anyString());
    }

    @Test
    void withoutADeliveryStoreTheMessageIsRetriedAndDeadLetteredNotDropped() {
        worker = new EmailDeliveryWorker(provider(null), sender);

        assertThatThrownBy(() -> worker.deliver(message)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(emailId.toString());
        verify(sender, never()).send(any());
    }

    @Test
    void aMessageWithoutAnEmailIdIsAcknowledgedWithoutTouchingAnything() {
        worker.deliver(new EmailDeliveryMessage(UUID.randomUUID(), null));

        verify(store, never()).claim(any());
        verify(sender, never()).send(any());
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<EmailDeliveryStore> provider(EmailDeliveryStore store) {
        ObjectProvider<EmailDeliveryStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        return provider;
    }
}
