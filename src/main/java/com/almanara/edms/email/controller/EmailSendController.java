package com.almanara.edms.email.controller;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.dto.SendEmailResponse;
import com.almanara.edms.email.service.GraphEmailService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/email/send")
@RequiredArgsConstructor
public class EmailSendController {

    private final GraphEmailService graphEmailService;
    private final RabbitTemplate rabbitTemplate;
    private final GeneratedDocumentService generatedDocumentService;
    private final DocumentDataAccess documentDataAccess;

    @PostMapping("/sync")
    @PreAuthorize("hasAuthority('EMAIL_SEND')")
    public ResponseEntity<SendEmailResponse> sendSync(@Valid @RequestBody SendEmailRequest request) {
        authorizeAttachment(request);
        graphEmailService.sendEmailFromTemplate(request);
        return ResponseEntity.ok(new SendEmailResponse("Email sent successfully", "SUCCESS", null));
    }

    @PostMapping("/async")
    @PreAuthorize("hasAuthority('EMAIL_SEND')")
    public ResponseEntity<SendEmailResponse> sendAsync(@Valid @RequestBody SendEmailRequest request) {
        // Must happen before enqueueing: the listener has no user context.
        authorizeAttachment(request);
        String jobId = UUID.randomUUID().toString();
        rabbitTemplate.convertAndSend(
                RabbitMQConfig.EMAIL_EXCHANGE,
                RabbitMQConfig.EMAIL_ROUTING_KEY,
                request
        );
        return ResponseEntity.accepted().body(
                new SendEmailResponse("Email queued for sending", "QUEUED", jobId)
        );
    }

    /**
     * Attaching a generated document needs DOCUMENT_DOWNLOAD on top of EMAIL_SEND, and the document must have a
     * generated file (the same rule as the download endpoint).
     */
    private void authorizeAttachment(SendEmailRequest request) {
        if (request.documentId() == null) {
            return;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean canDownload = auth != null && auth.isAuthenticated() && auth.getAuthorities().stream()
                .anyMatch(a -> "DOCUMENT_DOWNLOAD".equals(a.getAuthority()));
        if (!canDownload) {
            throw new AccessDeniedException("Attaching a document requires DOCUMENT_DOWNLOAD");
        }
        GeneratedDocument document = generatedDocumentService.getEntityOrThrow(request.documentId());
        // the attached file is derived from the document's selected data; the async worker has no user to check
        documentDataAccess.requireDocumentDataReadable(request.documentId());
        if (document.getFileSize() == null) {
            throw new IllegalStateException("Document has not been generated yet: " + request.documentId());
        }
    }
}
