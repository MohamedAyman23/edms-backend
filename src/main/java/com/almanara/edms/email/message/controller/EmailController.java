package com.almanara.edms.email.message.controller;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.common.exception.ConflictException;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.entity.BaseEntity;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.email.message.dto.CreateEmailRequest;
import com.almanara.edms.email.message.dto.EmailQueuedResponse;
import com.almanara.edms.email.message.entity.EmailMessage;
import com.almanara.edms.email.message.entity.EmailRecipient;
import com.almanara.edms.email.message.service.EmailService;
import com.almanara.edms.shipment.repository.ShipmentRepository;

import jakarta.validation.Valid;

/**
 * Queues an email for asynchronous delivery: the request is validated and authorized here, stored with its outbox
 * event by {@link EmailService}, and answered with 202 before anything is read from storage or sent.
 */
@RestController
@RequestMapping("/api/v1/emails")
public class EmailController {

    private final EmailService emailService;
    private final GeneratedDocumentService documents;
    private final DocumentDataAccess documentDataAccess;
    private final ShipmentRepository shipments;
    private final CustomerRepository customers;
    private final int maxRecipients;
    private final int maxBodyChars;
    private final int maxAttachments;
    private final long maxAttachmentBytes;

    public EmailController(EmailService emailService, GeneratedDocumentService documents,
            DocumentDataAccess documentDataAccess, ShipmentRepository shipments, CustomerRepository customers,
            @Value("${app.email.max-recipients:50}") int maxRecipients,
            @Value("${app.email.max-body-chars:500000}") int maxBodyChars,
            @Value("${app.email.max-attachments:10}") int maxAttachments,
            // Graph sendMail carries attachments inline; larger ones need upload sessions (not supported yet)
            @Value("${app.email.max-attachment-bytes:3145728}") long maxAttachmentBytes) {
        this.emailService = emailService;
        this.documents = documents;
        this.documentDataAccess = documentDataAccess;
        this.shipments = shipments;
        this.customers = customers;
        this.maxRecipients = maxRecipients;
        this.maxBodyChars = maxBodyChars;
        this.maxAttachments = maxAttachments;
        this.maxAttachmentBytes = maxAttachmentBytes;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('EMAIL_SEND')")
    public ResponseEntity<EmailQueuedResponse> queue(@Valid @RequestBody CreateEmailRequest request) {
        List<EmailService.Recipient> recipients = recipients(request);
        validateBody(request);
        List<UUID> documentIds = authorizeAttachments(request);
        // Read authority first, so a caller without it can neither link the record nor learn whether it exists
        if (request.shipmentId() != null) {
            requireAuthority("SHIPMENT_READ", "Linking a shipment requires SHIPMENT_READ");
        }
        if (request.customerId() != null) {
            requireAuthority("CUSTOMER_READ", "Linking a customer requires CUSTOMER_READ");
        }
        requireActive(request.shipmentId(), shipments::findById, "Shipment");
        requireActive(request.customerId(), customers::findById, "Customer");

        UUID id = emailService.queue(new EmailService.QueueCommand(recipients, request.subject(),
                request.bodyHtml(), request.bodyText() == null ? "" : request.bodyText(), documentIds,
                request.shipmentId(), request.customerId()));
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new EmailQueuedResponse(id, EmailMessage.Status.QUEUED.name()));
    }

    private List<EmailService.Recipient> recipients(CreateEmailRequest request) {
        List<EmailService.Recipient> recipients = new ArrayList<>();
        add(recipients, EmailRecipient.Type.TO, request.to());
        add(recipients, EmailRecipient.Type.CC, request.cc());
        add(recipients, EmailRecipient.Type.BCC, request.bcc());
        if (recipients.isEmpty()) {
            throw new BadRequestException("At least one recipient is required");
        }
        if (recipients.size() > maxRecipients) {
            throw new BadRequestException("Too many recipients: " + recipients.size() + " (maximum "
                    + maxRecipients + ")");
        }
        return recipients;
    }

    private static void add(List<EmailService.Recipient> into, EmailRecipient.Type type,
            List<CreateEmailRequest.Recipient> recipients) {
        if (recipients != null) {
            for (CreateEmailRequest.Recipient recipient : recipients) {
                into.add(new EmailService.Recipient(type, recipient.address().strip(), recipient.name()));
            }
        }
    }

    private void validateBody(CreateEmailRequest request) {
        int length = request.bodyHtml().length() + (request.bodyText() == null ? 0 : request.bodyText().length());
        if (length > maxBodyChars) {
            throw new BadRequestException("Email body is too large: " + length + " characters (maximum "
                    + maxBodyChars + ")");
        }
    }

    /**
     * Each attached document needs DOCUMENT_DOWNLOAD and read access to its selected data, and must have a generated
     * file; their stored sizes count toward the attachment limit. Nothing is read from storage here.
     */
    private List<UUID> authorizeAttachments(CreateEmailRequest request) {
        if (request.attachments() == null || request.attachments().isEmpty()) {
            return List.of();
        }
        Set<UUID> documentIds = new LinkedHashSet<>();
        for (CreateEmailRequest.Attachment attachment : request.attachments()) {
            documentIds.add(attachment.documentId());
        }
        if (documentIds.size() > maxAttachments) {
            throw new BadRequestException("Too many attachments: " + documentIds.size() + " (maximum "
                    + maxAttachments + ")");
        }
        requireAuthority("DOCUMENT_DOWNLOAD", "Attaching a document requires DOCUMENT_DOWNLOAD");
        long totalBytes = 0;
        for (UUID documentId : documentIds) {
            GeneratedDocument document = documents.getEntityOrThrow(documentId);
            documentDataAccess.requireDocumentDataReadable(documentId);
            if (document.getFileSize() == null) {
                throw new ConflictException("Document has not been generated yet: " + documentId);
            }
            totalBytes += document.getFileSize();
        }
        if (totalBytes > maxAttachmentBytes) {
            throw new BadRequestException("Attachments are too large: " + totalBytes + " bytes (maximum "
                    + maxAttachmentBytes + ")");
        }
        return new ArrayList<>(documentIds);
    }

    private static void requireAuthority(String authority, String message) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean granted = auth != null && auth.isAuthenticated() && auth.getAuthorities().stream()
                .anyMatch(a -> authority.equals(a.getAuthority()));
        if (!granted) {
            throw new AccessDeniedException(message);
        }
    }

    private static <E extends BaseEntity> void requireActive(UUID id,
            java.util.function.Function<UUID, java.util.Optional<E>> finder, String label) {
        if (id != null && finder.apply(id).filter(BaseEntity::isActive).isEmpty()) {
            throw new ResourceNotFoundException(label + " not found: " + id);
        }
    }
}
