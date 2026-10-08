package com.almanara.edms.email.delivery;

import java.util.List;
import java.util.UUID;

/**
 * A provider-neutral email ready to send: sanitized body, resolved recipients and attachments as raw bytes (the
 * provider does any transfer encoding itself).
 *
 * @param emailId       the stored email this is
 * @param senderMailbox the mailbox it is sent from (configured, never client-supplied)
 */
public record OutgoingEmail(
        UUID emailId,
        String senderMailbox,
        List<Address> to,
        List<Address> cc,
        List<Address> bcc,
        String subject,
        String bodyHtml,
        String bodyText,
        List<Attachment> attachments) {

    public OutgoingEmail {
        to = to == null ? List.of() : List.copyOf(to);
        cc = cc == null ? List.of() : List.copyOf(cc);
        bcc = bcc == null ? List.of() : List.copyOf(bcc);
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
    }

    public record Address(String address, String name) {
    }

    /** @param content the file's raw bytes */
    public record Attachment(String fileName, String mimeType, byte[] content) {
    }
}
