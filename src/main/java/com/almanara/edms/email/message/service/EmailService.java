package com.almanara.edms.email.message.service;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.generated.GeneratedDocumentFileNames;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.GeneratedDocumentStorageKeys;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.email.delivery.EmailDeliveryMessage;
import com.almanara.edms.email.message.entity.EmailAttachment;
import com.almanara.edms.email.message.entity.EmailMessage;
import com.almanara.edms.email.message.entity.EmailRecipient;
import com.almanara.edms.email.message.repository.EmailMessageRepository;

/**
 * Queues an email: in one transaction the email (QUEUED), its recipients, a metadata snapshot of each attached
 * document and its EMAIL outbox event are stored; after the commit the outbox publishes it to the delivery worker.
 * Nothing here reads file bytes or calls the mail provider.
 * <p>
 * The caller authorizes (EMAIL_SEND, and read access to each attached document). The HTML body is untrusted: it is
 * sanitized here by {@link EmailHtmlSanitizer}, and its plain-text form is derived from it unless one is supplied.
 */
@Service
public class EmailService {

    private final EmailMessageRepository repository;
    private final GeneratedDocumentRepository documents;
    private final OutboxMessagePublisher outbox;
    private final EmailHtmlSanitizer sanitizer;
    private final String senderMailbox;

    public EmailService(EmailMessageRepository repository, GeneratedDocumentRepository documents,
            OutboxMessagePublisher outbox, EmailHtmlSanitizer sanitizer,
            @Value("${microsoft.graph.sender-email}") String senderMailbox) {
        this.repository = repository;
        this.documents = documents;
        this.outbox = outbox;
        this.sanitizer = sanitizer;
        this.senderMailbox = senderMailbox;
    }

    /** What to send. {@code documentIds} are generated documents to attach (duplicates are attached once). */
    public record QueueCommand(List<Recipient> recipients, String subject, String bodyHtml, String bodyText,
            List<UUID> documentIds, UUID shipmentId, UUID customerId) {
    }

    public record Recipient(EmailRecipient.Type type, String address, String displayName) {
    }

    /** @return the queued email's id */
    @Transactional
    public UUID queue(QueueCommand command) {
        validate(command);
        EmailMessage email = new EmailMessage();
        email.setSenderMailbox(senderMailbox);
        email.setSubject(command.subject().strip());
        // What is stored is exactly what is sent: the sanitized HTML, and a text part derived from it when none is given
        String bodyHtml = sanitizer.sanitize(command.bodyHtml());
        email.setBodyHtml(bodyHtml);
        email.setBodyText(command.bodyText() == null || command.bodyText().isBlank()
                ? sanitizer.toPlainText(bodyHtml)
                : command.bodyText());
        email.setStatus(EmailMessage.Status.QUEUED);
        email.setQueuedAt(Instant.now());
        email.setShipmentId(command.shipmentId());
        email.setCustomerId(command.customerId());
        for (Recipient recipient : command.recipients()) {
            email.addRecipient(new EmailRecipient(recipient.type(), recipient.address().strip(),
                    recipient.displayName()));
        }
        if (command.documentIds() != null) {
            for (UUID documentId : new LinkedHashSet<>(command.documentIds())) {
                email.addAttachment(snapshot(documentId));
            }
        }
        EmailMessage saved = repository.save(email);
        outbox.enqueue(saved.getId(), OutboxMessagePublisher.EMAIL,
                new EmailDeliveryMessage(UUID.randomUUID(), saved.getId()));
        return saved.getId();
    }

    private EmailAttachment snapshot(UUID documentId) {
        GeneratedDocument document = documents.findById(documentId)
                .filter(GeneratedDocument::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Document not found: " + documentId));
        if (document.getFileSize() == null) {
            throw new ConflictException("Document has not been generated yet: " + documentId);
        }
        EmailAttachment attachment = new EmailAttachment();
        attachment.setSourceType(EmailAttachment.SourceType.DOCUMENT);
        attachment.setDocumentId(document.getId());
        attachment.setDocumentVersion(document.getDocumentVersion());
        attachment.setStorageKey(GeneratedDocumentStorageKeys.require(document.getStorageKey()));
        // Spec 015 FR-F07 (D15-11): newly queued attachments carry the derived name; queued ones keep their snapshot.
        attachment.setFileName(GeneratedDocumentFileNames.of(document));
        // the same type as the download: from the file's extension, else a usable stored type (never a malformed one)
        attachment.setMimeType(GeneratedDocumentFileNames
                .contentType(document.getStorageKey(), document.getMimeType(), null).toString());
        attachment.setSizeBytes(document.getFileSize());
        return attachment;
    }

    private static void validate(QueueCommand command) {
        if (command.recipients() == null || command.recipients().isEmpty()) {
            throw new BadRequestException("At least one recipient is required");
        }
        for (Recipient recipient : command.recipients()) {
            if (recipient.type() == null || recipient.address() == null || recipient.address().isBlank()) {
                throw new BadRequestException("Every recipient needs a type and an address");
            }
        }
        if (command.subject() == null || command.subject().isBlank()) {
            throw new BadRequestException("Subject is required");
        }
        if (command.subject().indexOf('\r') >= 0 || command.subject().indexOf('\n') >= 0) {
            throw new BadRequestException("Subject must be a single line");
        }
        if (command.bodyHtml() == null) {
            throw new BadRequestException("Body is required");
        }
    }
}
