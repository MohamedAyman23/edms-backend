package com.almanara.edms.email.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.entity.EmailTemplate;
import com.almanara.edms.email.repository.EmailTemplateRepository;
import com.almanara.edms.file.dto.FileDownloadResponse;
import com.almanara.edms.file.service.FileStorageService;
import com.microsoft.graph.serviceclient.GraphServiceClient;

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

    /** DE-02: a queued email whose document lost its file (selections changed) never attaches the stale object. */
    @Test
    void doesNotAttachADocumentWhoseFileWasInvalidated() {
        givenDocumentWithKey("generated/pdf/Invoice_INV-1.pdf");
        documents.findById(docId).orElseThrow().setFileSize(null);

        service.sendEmailFromTemplate(request());

        verifyNoInteractions(storage);
    }
}
