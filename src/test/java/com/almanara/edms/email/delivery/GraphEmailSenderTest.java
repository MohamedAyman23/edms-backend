package com.almanara.edms.email.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import com.microsoft.graph.models.FileAttachment;
import com.microsoft.graph.models.Message;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.graph.users.item.sendmail.SendMailPostRequestBody;
import com.microsoft.kiota.ApiExceptionBuilder;

/** Maps the neutral email to Graph (raw attachment bytes, TO/CC/BCC) and classifies Graph failures. */
class GraphEmailSenderTest {

    private static final String MAILBOX = "noreply@almanara.com";

    private final GraphServiceClient graph = mock(GraphServiceClient.class, RETURNS_DEEP_STUBS);
    private final GraphEmailSender sender = new GraphEmailSender(graph);

    @Test
    void sendsFromTheSenderMailboxWithRecipientsBodyAndRawAttachmentBytes() {
        byte[] raw = { '%', 'P', 'D', 'F', 0x00, (byte) 0xFF, 0x0A };
        OutgoingEmail email = new OutgoingEmail(UUID.randomUUID(), MAILBOX,
                List.of(new OutgoingEmail.Address("to@example.com", "To")),
                List.of(new OutgoingEmail.Address("cc@example.com", null)),
                List.of(new OutgoingEmail.Address("bcc@example.com", null)),
                "Invoice", "<p>Hello</p>", "Hello",
                List.of(new OutgoingEmail.Attachment("inv.pdf", "application/pdf", raw)));

        assertThat(sender.send(email)).isNull(); // sendMail returns no id

        ArgumentCaptor<SendMailPostRequestBody> sent = ArgumentCaptor.forClass(SendMailPostRequestBody.class);
        verify(graph.users().byUserId(MAILBOX).sendMail()).post(sent.capture());
        Message message = sent.getValue().getMessage();
        assertThat(message.getSubject()).isEqualTo("Invoice");
        assertThat(message.getBody().getContent()).isEqualTo("<p>Hello</p>");
        assertThat(message.getToRecipients()).singleElement()
                .satisfies(r -> assertThat(r.getEmailAddress().getAddress()).isEqualTo("to@example.com"));
        assertThat(message.getCcRecipients()).singleElement()
                .satisfies(r -> assertThat(r.getEmailAddress().getAddress()).isEqualTo("cc@example.com"));
        assertThat(message.getBccRecipients()).singleElement()
                .satisfies(r -> assertThat(r.getEmailAddress().getAddress()).isEqualTo("bcc@example.com"));
        FileAttachment attachment = (FileAttachment) message.getAttachments().get(0);
        assertThat(attachment.getContentBytes()).isEqualTo(raw);
        assertThat(attachment.getContentType()).isEqualTo("application/pdf");
        assertThat(attachment.getName()).isEqualTo("inv.pdf");
    }

    @ParameterizedTest
    @ValueSource(ints = { 429, 408, 500, 503 })
    void throttlingTimeoutsAndServerErrorsAreRetryable(int status) {
        graphFails(status);

        assertThatThrownBy(() -> sender.send(email())).isInstanceOfSatisfying(EmailDeliveryException.class,
                e -> assertThat(e.isRetryable()).isTrue());
    }

    @ParameterizedTest
    @ValueSource(ints = { 400, 403, 404 })
    void otherRejectedRequestsArePermanent(int status) {
        graphFails(status);

        assertThatThrownBy(() -> sender.send(email())).isInstanceOfSatisfying(EmailDeliveryException.class,
                e -> assertThat(e.isRetryable()).isFalse());
    }

    @Test
    void aTransportFailureIsRetryable() {
        var sendMail = graph.users().byUserId(MAILBOX).sendMail();
        doThrow(new IllegalStateException("connection reset")).when(sendMail).post(org.mockito.ArgumentMatchers.any());

        assertThatThrownBy(() -> sender.send(email())).isInstanceOfSatisfying(EmailDeliveryException.class,
                e -> assertThat(e.isRetryable()).isTrue());
    }

    private void graphFails(int status) {
        var sendMail = graph.users().byUserId(MAILBOX).sendMail();
        doThrow(new ApiExceptionBuilder().withMessage("graph error").withResponseStatusCode(status).build())
                .when(sendMail).post(org.mockito.ArgumentMatchers.any());
    }

    private static OutgoingEmail email() {
        return new OutgoingEmail(UUID.randomUUID(), MAILBOX, List.of(new OutgoingEmail.Address("to@example.com", null)),
                null, null, "s", "<p>b</p>", "b", null);
    }
}
