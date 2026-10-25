package com.almanara.edms.email.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.beans.factory.ObjectProvider;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** edms.email.delivery: one count per delivery outcome, tagged only with the result. */
class EmailDeliveryMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final EmailDeliveryStore store = mock(EmailDeliveryStore.class);
    private final EmailSender sender = mock(EmailSender.class);
    private final UUID emailId = UUID.randomUUID();
    private final EmailDeliveryMessage message = new EmailDeliveryMessage(UUID.randomUUID(), emailId);
    private final OutgoingEmail email = new OutgoingEmail(emailId, "noreply@almanara.com",
            List.of(new OutgoingEmail.Address("to@example.com", null)), null, null, "s", "<p>b</p>", "b", null);
    private EmailDeliveryWorker worker;

    @BeforeEach
    void setUp() {
        worker = new EmailDeliveryWorker(provider(store), sender, registry);
        when(sender.provider()).thenReturn("GRAPH");
    }

    @Test
    void theWorkerResultsExistAtZeroAndCarryOnlyTheResultTag() {
        assertThat(registry.find(EmailDeliveryWorker.DELIVERY_METRIC).counters()).hasSize(5).allSatisfy(counter -> {
            assertThat(counter.count()).isZero();
            assertThat(counter.getId().getTags()).extracting(tag -> tag.getKey()).containsExactly("result");
        });
    }

    @Test
    void aSentEmailIsCountedSent() {
        when(store.claim(emailId)).thenReturn(Optional.of(email));
        when(sender.send(email)).thenReturn("provider-id");

        worker.deliver(message);

        assertThat(count("sent")).isEqualTo(1);
    }

    @Test
    void aPermanentFailureIsCountedFailed() {
        when(store.claim(emailId)).thenReturn(Optional.of(email));
        when(sender.send(email)).thenThrow(EmailDeliveryException.permanent("rejected recipient", null));

        worker.deliver(message);

        assertThat(count("failed")).isEqualTo(1);
        assertThat(count("sent")).isZero();
    }

    @Test
    void aRetryableFailureIsCountedRetryAndStillThrows() {
        when(store.claim(emailId)).thenReturn(Optional.of(email));
        when(sender.send(email)).thenThrow(EmailDeliveryException.retryable("throttled", null));

        assertThatThrownBy(() -> worker.deliver(message)).isInstanceOf(EmailDeliveryException.class);

        assertThat(count("retry")).isEqualTo(1);
    }

    @Test
    void anUnexpectedFailureIsCountedRetryAndStillThrows() {
        when(store.claim(emailId)).thenReturn(Optional.of(email));
        when(sender.send(email)).thenThrow(new IllegalStateException("bug"));

        assertThatThrownBy(() -> worker.deliver(message)).isInstanceOf(IllegalStateException.class);

        assertThat(count("retry")).isEqualTo(1);
    }

    @Test
    void anEmailThatCannotBeClaimedIsCountedSkipped() {
        when(store.claim(emailId)).thenReturn(Optional.empty());

        worker.deliver(message);

        assertThat(count("skipped")).isEqualTo(1);
    }

    @Test
    void aMessageWithoutAnEmailIdIsCountedInvalid() {
        worker.deliver(new EmailDeliveryMessage(UUID.randomUUID(), null));

        assertThat(count("invalid")).isEqualTo(1);
    }

    @Test
    void exhaustedRetriesAreCountedDeadLetteredByTheRecoverer() {
        EmailDeliveryFailureRecoverer recoverer = new EmailDeliveryFailureRecoverer(mock(MessageRecoverer.class),
                provider(store), registry);
        Message delivery = new Message(("{\"messageId\":\"" + UUID.randomUUID() + "\",\"emailId\":\"" + emailId
                + "\"}").getBytes(StandardCharsets.UTF_8), new MessageProperties());

        recoverer.recover(delivery, new IllegalStateException("broker down"));

        assertThat(count("dead_lettered")).isEqualTo(1);
    }

    private double count(String result) {
        return registry.get(EmailDeliveryWorker.DELIVERY_METRIC).tag("result", result).counter().count();
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<EmailDeliveryStore> provider(EmailDeliveryStore store) {
        ObjectProvider<EmailDeliveryStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        return provider;
    }
}
