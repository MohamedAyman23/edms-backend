package com.almanara.edms.email.message.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/emails}. The sender mailbox is never part of the request: mail is always sent from the
 * configured mailbox. Counts and sizes are limited by configuration (see {@code EmailController}).
 *
 * @param bodyHtml the HTML body
 * @param bodyText the plain-text alternative; empty when omitted
 */
public record CreateEmailRequest(
        @Valid List<@NotNull Recipient> to,
        @Valid List<@NotNull Recipient> cc,
        @Valid List<@NotNull Recipient> bcc,
        @NotBlank @Size(max = 255) @Pattern(regexp = SINGLE_LINE, message = "must be a single line") String subject,
        @NotNull String bodyHtml,
        String bodyText,
        @Valid List<@NotNull Attachment> attachments,
        UUID shipmentId,
        UUID customerId) {

    /** No CR or LF anywhere (header injection). */
    public static final String SINGLE_LINE = "[^\\r\\n]*";

    public record Recipient(
            @NotBlank @Email @Size(max = 320)
            @Pattern(regexp = SINGLE_LINE, message = "must be a single line") String address,
            @Size(max = 200) @Pattern(regexp = SINGLE_LINE, message = "must be a single line") String name) {
    }

    public enum AttachmentType {
        DOCUMENT
    }

    public record Attachment(@NotNull AttachmentType type, @NotNull UUID documentId) {
    }
}
