package com.almanara.edms.email.message.entity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.almanara.edms.common.entity.BaseEntity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One email sent through EDMS: its content, recipients, attachment snapshots and delivery state. Status changes
 * after queueing are conditional bulk updates in {@code EmailMessageRepository}, so concurrent workers never race.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "email_messages")
public class EmailMessage extends BaseEntity {

    public enum Status {
        QUEUED, PROCESSING, SENT, FAILED
    }

    @Column(name = "sender_mailbox", nullable = false, length = 320)
    private String senderMailbox;

    @Column(name = "subject", nullable = false, length = 255)
    private String subject;

    @Column(name = "body_html", nullable = false, columnDefinition = "TEXT")
    private String bodyHtml;

    @Column(name = "body_text", nullable = false, columnDefinition = "TEXT")
    private String bodyText;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.QUEUED;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "provider", length = 30)
    private String provider;

    @Column(name = "provider_message_id", length = 255)
    private String providerMessageId;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "queued_at", nullable = false)
    private Instant queuedAt;

    @Column(name = "processing_started_at")
    private Instant processingStartedAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "failed_at")
    private Instant failedAt;

    @Column(name = "shipment_id")
    private UUID shipmentId;

    @Column(name = "customer_id")
    private UUID customerId;

    @OneToMany(mappedBy = "email", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("createdAt ASC")
    private List<EmailRecipient> recipients = new ArrayList<>();

    @OneToMany(mappedBy = "email", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("createdAt ASC")
    private List<EmailAttachment> attachments = new ArrayList<>();

    public void addRecipient(EmailRecipient recipient) {
        recipient.setEmail(this);
        recipients.add(recipient);
    }

    public void addAttachment(EmailAttachment attachment) {
        attachment.setEmail(this);
        attachments.add(attachment);
    }
}
