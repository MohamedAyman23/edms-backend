package com.almanara.edms.email.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.almanara.edms.common.web.CapturedLogs;

/** A dead-lettered delivery leaves the email FAILED (once), logs its id under a marker, and never throws. */
class EmailDeliveryDlqListenerTest {

    private final EmailDeliveryStore store = mock(EmailDeliveryStore.class);
    private final UUID emailId = UUID.randomUUID();

    @Test
    void marksTheEmailFailedAndLogsTheMarkerWithTheIdOnly() {
        try (CapturedLogs logs = new CapturedLogs(EmailDeliveryDlqListener.class)) {
            listener(store).handleDlq(new EmailDeliveryMessage(UUID.randomUUID(), emailId));

            assertThat(logs.text()).contains("EMAIL_DELIVERY_DEAD_LETTERED").contains(emailId.toString());
        }
        verify(store).markFailed(emailId, EmailDeliveryDlqListener.REASON);
    }

    // idempotency lives in the store (FAILED only from QUEUED or PROCESSING, never over SENT); a redelivery is harmless
    @Test
    void aRedeliveredMessageIsHandledAgainWithoutError() {
        EmailDeliveryDlqListener listener = listener(store);
        EmailDeliveryMessage message = new EmailDeliveryMessage(UUID.randomUUID(), emailId);

        assertThatCode(() -> {
            listener.handleDlq(message);
            listener.handleDlq(message);
        }).doesNotThrowAnyException();

        verify(store, times(2)).markFailed(emailId, EmailDeliveryDlqListener.REASON);
    }

    @Test
    void aMessageWithoutAnEmailIdMarksNothing() {
        listener(store).handleDlq(new EmailDeliveryMessage(UUID.randomUUID(), null));
        listener(store).handleDlq(null);

        verify(store, never()).markFailed(any(), any());
    }

    @Test
    void noStoreMeansNothingToMark() {
        assertThatCode(() -> listener(null).handleDlq(new EmailDeliveryMessage(UUID.randomUUID(), emailId)))
                .doesNotThrowAnyException();

        verifyNoInteractions(store);
    }

    @Test
    void aFailureWhileMarkingIsLoggedByClassAndNotRethrown() {
        doThrow(new IllegalStateException("db down at secret-host")).when(store).markFailed(any(), any());

        try (CapturedLogs logs = new CapturedLogs(EmailDeliveryDlqListener.class)) {
            assertThatCode(() -> listener(store).handleDlq(new EmailDeliveryMessage(UUID.randomUUID(), emailId)))
                    .doesNotThrowAnyException();

            assertThat(logs.text()).contains("IllegalStateException").doesNotContain("secret-host");
        }
    }

    private EmailDeliveryDlqListener listener(EmailDeliveryStore store) {
        @SuppressWarnings("unchecked")
        ObjectProvider<EmailDeliveryStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        return new EmailDeliveryDlqListener(provider);
    }
}
