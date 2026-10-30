package com.almanara.edms.email.message.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.email.message.entity.EmailAttachment;
import com.almanara.edms.email.message.entity.EmailMessage;
import com.almanara.edms.email.message.entity.EmailRecipient;
import com.almanara.edms.email.message.repository.EmailMessageRepository;

/**
 * Spec 015 FR-F04/FR-F07: a queued attachment snapshot carries the same name and content type as the download, also
 * for a document whose stored MIME type is missing or malformed.
 */
class EmailServiceAttachmentSnapshotTest {

    private final EmailMessageRepository repository = mock(EmailMessageRepository.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final EmailService service = new EmailService(repository, documents, mock(OutboxMessagePublisher.class),
            new EmailHtmlSanitizer(), "noreply@almanara.com");

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "generated/pdf/Invoice_INV-1_0f3c.pdf,   application/pdf, INV-1.pdf,  application/pdf",
            "generated/pdf/Invoice_INV-1_0f3c.pdf,   null,            INV-1.pdf,  application/pdf",
            "generated/word/INV-1_0f3c.docx,         not a type,      INV-1.docx, "
                    + "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "generated/excel/inv/INV-1_0f3c.bin,     null,            INV-1,      application/octet-stream" })
    void theSnapshotHasTheDownloadNameAndType(String key, String storedMime, String name, String type) {
        UUID documentId = UUID.randomUUID();
        GeneratedDocument document = new GeneratedDocument();
        document.setId(documentId);
        document.setDocumentNumber("INV-1");
        document.setStorageKey(key);
        document.setMimeType(storedMime);
        document.setFileName("Invoice_INV-1.pdf"); // a legacy stored name
        document.setFileSize(10L);
        when(documents.findById(documentId)).thenReturn(Optional.of(document));
        when(repository.save(any(EmailMessage.class))).thenAnswer(inv -> {
            EmailMessage email = inv.getArgument(0);
            email.setId(UUID.randomUUID());
            return email;
        });

        service.queue(new EmailService.QueueCommand(
                List.of(new EmailService.Recipient(EmailRecipient.Type.TO, "to@example.com", null)),
                "Subject", "<p>b</p>", null, List.of(documentId), null, null));

        ArgumentCaptor<EmailMessage> saved = ArgumentCaptor.forClass(EmailMessage.class);
        verify(repository).save(saved.capture());
        EmailAttachment attachment = saved.getValue().getAttachments().get(0);
        assertThat(attachment.getFileName()).isEqualTo(name);
        assertThat(org.springframework.http.MediaType.parseMediaType(attachment.getMimeType()))
                .isEqualTo(org.springframework.http.MediaType.parseMediaType(type));
    }
}
