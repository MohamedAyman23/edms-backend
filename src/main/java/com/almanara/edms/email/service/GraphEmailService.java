package com.almanara.edms.email.service;

import com.almanara.edms.document.generated.GeneratedDocumentFileNames;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.GeneratedDocumentStorageKeys;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.entity.EmailTemplate;
import com.almanara.edms.email.repository.EmailTemplateRepository;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.microsoft.graph.models.*;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.graph.users.item.sendmail.SendMailPostRequestBody;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.util.List;
import java.util.Collections;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class GraphEmailService {

    private final GraphServiceClient graphServiceClient;
    private final EmailTemplateRepository emailTemplateRepository;
    private final GeneratedDocumentRepository generatedDocumentRepository;
    private final FileStorageService fileStorageService;

    @Value("${microsoft.graph.sender-email}")
    private String defaultSenderEmail;

    @Value("${microsoft.graph.bounce-email:bounces@almanara.com}")
    private String defaultBounceEmail;

    private static final String DEFAULT_FROM_NAME = "Almanara Export Documentation";

    /**
     * Send an email using a template, with optional document attachment. Variable values come from the caller
     * (request body or queue message), so they are HTML-escaped in the body (BR-022); the template markup itself
     * is trusted and renders as written.
     */
    public void sendEmailFromTemplate(SendEmailRequest request) {
        send(request, true);
    }

    /**
     * F6: same behavior as {@link #sendEmailFromTemplate} (kept for the password-reset caller): every variable value
     * is HTML-escaped before it is inserted into the HTML body, so it renders as text and cannot break out of a
     * quoted attribute. The subject is plain text and gets the raw values.
     */
    public void sendHtmlEscapedEmailFromTemplate(SendEmailRequest request) {
        send(request, true);
    }

    private void send(SendEmailRequest request, boolean escapeBodyVariables) {
        log.info("Sending email to {} using template {}", request.to(), request.templateName());

        try {
            // 1. Fetch template
            EmailTemplate template = emailTemplateRepository.findByName(request.templateName())
                    .orElseThrow(() -> new RuntimeException("Email template not found: " + request.templateName()));

            // 2. Replace placeholders
            String subject = replacePlaceholders(template.getSubject(), request.variables(), false);
            String bodyHtml = replacePlaceholders(template.getBody(), request.variables(), escapeBodyVariables);

            // 3. Sender: always the configured default mailbox. A client-supplied request.sender() is ignored,
            // so nobody can send as another mailbox.
            String sender = defaultSenderEmail;

            // 4. Build message
            Message message = new Message();
            message.setSubject(subject);

            // Body
            ItemBody body = new ItemBody();
            body.setContentType(BodyType.Html);
            body.setContent(bodyHtml);
            message.setBody(body);

            // To
            Recipient toRecipient = buildRecipient(request.to(), null);
            message.setToRecipients(List.of(toRecipient));

            // From
            Recipient fromRecipient = buildRecipient(sender, DEFAULT_FROM_NAME);
            message.setFrom(fromRecipient);

            // Reply-To (use bounce)
            Recipient replyTo = buildRecipient(defaultBounceEmail, null);
            message.setReplyTo(List.of(replyTo));

            // Attachments
            if (request.documentId() != null) {
                try {
                    GeneratedDocument doc = generatedDocumentRepository.findById(request.documentId())
                            .orElseThrow(() -> new RuntimeException("Document not found: " + request.documentId()));
                    // Its file may have been invalidated (selections changed) after the request was authorized.
                    if (doc.getFileSize() == null) {
                        throw new IllegalStateException("Document has no generated file: " + request.documentId());
                    }

                    FileDownloadResponse file = fileStorageService.downloadFile(GeneratedDocumentStorageKeys.require(doc.getStorageKey()));

                    // Spec 015 FR-F04/FR-F07: name and type both come from the file itself, as for the download (the
                    // request's format no longer guesses the type, so a .docx is never sent as application/pdf).
                    FileAttachment fileAttachment = new FileAttachment();
                    fileAttachment.setName(GeneratedDocumentFileNames.of(doc));
                    fileAttachment.setContentType(GeneratedDocumentFileNames
                            .contentType(doc.getStorageKey(), doc.getMimeType(), file.contentType()).toString());
                    fileAttachment.setContentBytes(file.content());
                    fileAttachment.setOdataType("#microsoft.graph.fileAttachment");

                    message.setAttachments(Collections.singletonList(fileAttachment));
                    log.debug("Attached document: {}", fileAttachment.getName());
                } catch (Exception e) {
                    log.warn("Failed to attach document {}: {}", request.documentId(), e.getMessage());
                    // Continue without attachment – don't fail the entire email
                }
            }

            // 5. Send
            SendMailPostRequestBody requestBody = new SendMailPostRequestBody();
            requestBody.setMessage(message);
            requestBody.setSaveToSentItems(true);

            graphServiceClient
                    .users()
                    .byUserId(sender)
                    .sendMail()
                    .post(requestBody);

            log.info("Email sent successfully to {} via Graph API", request.to());

        } catch (Exception e) {
            log.error("Failed to send email to {}: {}", request.to(), e.getMessage(), e);
            throw new RuntimeException("Email sending failed: " + e.getMessage(), e);
        }
    }

    // ==================== PRIVATE HELPERS ====================

    private String replacePlaceholders(String content, Map<String, Object> variables, boolean escapeHtml) {
        if (variables == null || content == null)
            return content;
        String result = content;
        for (Map.Entry<String, Object> entry : variables.entrySet()) {
            String placeholder = "{{" + entry.getKey() + "}}";
            String value = entry.getValue() != null ? entry.getValue().toString() : "";
            if (escapeHtml) {
                value = HtmlUtils.htmlEscape(value, "UTF-8"); // escapes only & < > " '
            }
            result = result.replace(placeholder, value);
        }
        return result;
    }

    private Recipient buildRecipient(String address, String name) {
        EmailAddress emailAddress = new EmailAddress();
        emailAddress.setAddress(address);
        if (name != null && !name.isBlank()) {
            emailAddress.setName(name);
        }
        Recipient recipient = new Recipient();
        recipient.setEmailAddress(emailAddress);
        return recipient;
    }
}