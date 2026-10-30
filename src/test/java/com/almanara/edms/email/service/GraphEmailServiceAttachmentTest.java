package com.almanara.edms.email.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.entity.EmailTemplate;
import com.almanara.edms.email.repository.EmailTemplateRepository;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.microsoft.graph.models.Attachment;
import com.microsoft.graph.models.FileAttachment;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.graph.users.item.sendmail.SendMailPostRequestBody;

/** C2: the attachment lookup must not read objects outside server-generated document keys. */
class GraphEmailServiceAttachmentTest {

    private final EmailTemplateRepository templates = mock(EmailTemplateRepository.class);
    private final GeneratedDocumentRepository documents = mock(GeneratedDocumentRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final GraphServiceClient graph = mock(GraphServiceClient.class, RETURNS_DEEP_STUBS);
    private final GraphEmailService service = new GraphEmailService(graph, templates, documents, storage);
    private final UUID docId = UUID.randomUUID();

    private void givenDocumentWithKey(String key) {
        EmailTemplate template = mock(EmailTemplate.class);
        when(template.getSubject()).thenReturn("s");
        when(template.getBody()).thenReturn("b");
        when(templates.findByName("t")).thenReturn(Optional.of(template));
        GeneratedDocument doc = new GeneratedDocument();
        doc.setFileName("a.pdf");
        doc.setStorageKey(key);
        doc.setFileSize(1L); // a generated file
        when(documents.findById(docId)).thenReturn(Optional.of(doc));
        ReflectionTestUtils.setField(service, "defaultSenderEmail", "sender@example.com");
        ReflectionTestUtils.setField(service, "defaultBounceEmail", "bounce@example.com");
    }

    private SendEmailRequest request() {
        return new SendEmailRequest("to@example.com", "t", Map.of(), docId, "PDF", null);
    }

    @Test
    void doesNotReadStorageForNonGeneratedKey() {
        givenDocumentWithKey("templates/originals/secret.xlsx");

        service.sendEmailFromTemplate(request());

        verifyNoInteractions(storage);
    }

    @Test
    void doesNotReadStorageForTraversalKey() {
        givenDocumentWithKey("generated/pdf/../../secret.xlsx");

        service.sendEmailFromTemplate(request());

        verifyNoInteractions(storage);
    }

    @Test
    void readsStorageForGeneratedKey() {
        givenDocumentWithKey("generated/pdf/Invoice_INV-1.pdf");
        when(storage.downloadFile(any())).thenReturn(new FileDownloadResponse(new byte[] { 1 }, "a.pdf",
                "application/pdf", 1L));

        service.sendEmailFromTemplate(request());

        verify(storage).downloadFile("generated/pdf/Invoice_INV-1.pdf");
    }

    /** OPS-02: the SDK Base64-encodes contentBytes itself, so the attachment must carry the raw file bytes. */
    @Test
    void attachmentCarriesTheRawFileBytes() {
        givenDocumentWithKey("generated/pdf/Invoice_INV-1.pdf");
        byte[] raw = { '%', 'P', 'D', 'F', '-', '1', '.', '7', 0x00, (byte) 0xFF, (byte) 0x80, 0x0A, 0x7F };
        when(storage.downloadFile(any())).thenReturn(new FileDownloadResponse(raw, "a.pdf", "application/pdf",
                raw.length));

        service.sendEmailFromTemplate(request());

        ArgumentCaptor<SendMailPostRequestBody> sent = ArgumentCaptor.forClass(SendMailPostRequestBody.class);
        verify(graph.users().byUserId("sender@example.com").sendMail()).post(sent.capture());
        List<Attachment> attachments = sent.getValue().getMessage().getAttachments();
        assertThat(attachments).hasSize(1);
        assertThat(((FileAttachment) attachments.get(0)).getContentBytes()).isEqualTo(raw);
    }

    /**
     * Spec 015 FR-F04/FR-F07: name and type come from the file, never from the request's format: a Word document asked
     * for as "PDF" is still attached as a .docx with the Word type.
     */
    @Test
    void theAttachmentNameAndTypeComeFromTheFile() {
        givenDocumentWithKey("generated/word/INV-1_0f3c.docx");
        documents.findById(docId).orElseThrow().setDocumentNumber("INV-1");
        when(storage.downloadFile(any())).thenReturn(new FileDownloadResponse(new byte[] { 1 }, "x",
                "application/octet-stream", 1L));

        service.sendEmailFromTemplate(request()); // format "PDF"

        ArgumentCaptor<SendMailPostRequestBody> sent = ArgumentCaptor.forClass(SendMailPostRequestBody.class);
        verify(graph.users().byUserId("sender@example.com").sendMail()).post(sent.capture());
        FileAttachment attachment = (FileAttachment) sent.getValue().getMessage().getAttachments().get(0);
        assertThat(attachment.getName()).isEqualTo("INV-1.docx");
        assertThat(org.springframework.http.MediaType.parseMediaType(attachment.getContentType())).isEqualTo(
                org.springframework.http.MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
    }

    /** DE-02: a queued email whose document lost its file (selections changed) never attaches the stale object. */
    @Test
    void doesNotAttachADocumentWhoseFileWasInvalidated() {
        givenDocumentWithKey("generated/pdf/Invoice_INV-1.pdf");
        documents.findById(docId).orElseThrow().setFileSize(null);

        service.sendEmailFromTemplate(request());

        verifyNoInteractions(storage);
    }
}
