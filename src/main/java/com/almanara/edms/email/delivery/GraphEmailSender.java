package com.almanara.edms.email.delivery;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.microsoft.graph.models.Attachment;
import com.microsoft.graph.models.BodyType;
import com.microsoft.graph.models.EmailAddress;
import com.microsoft.graph.models.FileAttachment;
import com.microsoft.graph.models.ItemBody;
import com.microsoft.graph.models.Message;
import com.microsoft.graph.models.Recipient;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.graph.users.item.sendmail.SendMailPostRequestBody;
import com.microsoft.kiota.ApiException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Sends through Microsoft Graph {@code sendMail} from the email's sender mailbox. Attachments are passed as raw
 * bytes: the SDK Base64-encodes {@code contentBytes} itself (OPS-02). Throttling (429), timeouts (408) and server
 * errors (5xx) are retryable; any other rejected request is permanent.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class GraphEmailSender implements EmailSender {

    static final String PROVIDER = "GRAPH";

    private final GraphServiceClient graphServiceClient;

    @Override
    public String provider() {
        return PROVIDER;
    }

    @Override
    public String send(OutgoingEmail email) {
        Message message = new Message();
        message.setSubject(email.subject());
        ItemBody body = new ItemBody();
        body.setContentType(BodyType.Html);
        body.setContent(email.bodyHtml());
        message.setBody(body);
        message.setToRecipients(recipients(email.to()));
        message.setCcRecipients(recipients(email.cc()));
        message.setBccRecipients(recipients(email.bcc()));
        if (!email.attachments().isEmpty()) {
            List<Attachment> attachments = new ArrayList<>();
            for (OutgoingEmail.Attachment file : email.attachments()) {
                FileAttachment attachment = new FileAttachment();
                attachment.setOdataType("#microsoft.graph.fileAttachment");
                attachment.setName(file.fileName());
                attachment.setContentType(file.mimeType());
                attachment.setContentBytes(file.content());
                attachments.add(attachment);
            }
            message.setAttachments(attachments);
        }
        SendMailPostRequestBody request = new SendMailPostRequestBody();
        request.setMessage(message);
        request.setSaveToSentItems(true);

        try {
            graphServiceClient.users().byUserId(email.senderMailbox()).sendMail().post(request);
        } catch (ApiException e) {
            // OD-B6: the reason is stored with the email, so it carries the status only; the provider text is logged
            int status = e.getResponseStatusCode();
            log.warn("Graph rejected email {} with HTTP {}: {}", email.emailId(), status, e.getMessage());
            String reason = "Graph rejected the email with HTTP " + status;
            throw status == 429 || status == 408 || status >= 500 || status == 0
                    ? EmailDeliveryException.retryable(reason, e)
                    : EmailDeliveryException.permanent(reason, e);
        } catch (RuntimeException e) {
            log.warn("Graph send failed for email {}: {}", email.emailId(), e.toString());
            throw EmailDeliveryException.retryable("Graph send failed: " + e.getClass().getSimpleName(), e);
        }
        return null; // sendMail returns 202 without a message id
    }

    private static List<Recipient> recipients(List<OutgoingEmail.Address> addresses) {
        List<Recipient> recipients = new ArrayList<>();
        for (OutgoingEmail.Address address : addresses) {
            EmailAddress emailAddress = new EmailAddress();
            emailAddress.setAddress(address.address());
            emailAddress.setName(address.name());
            Recipient recipient = new Recipient();
            recipient.setEmailAddress(emailAddress);
            recipients.add(recipient);
        }
        return recipients;
    }
}
