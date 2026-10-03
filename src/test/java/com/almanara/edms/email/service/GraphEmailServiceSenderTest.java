package com.almanara.edms.email.service;

import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.entity.EmailTemplate;
import com.almanara.edms.email.repository.EmailTemplateRepository;
import com.almanara.edms.file.service.FileStorageService;
import com.microsoft.graph.serviceclient.GraphServiceClient;

/** H7: the Graph sender is always the configured default mailbox; request.sender() has no effect. */
class GraphEmailServiceSenderTest {

    private final EmailTemplateRepository templates = mock(EmailTemplateRepository.class);
    private final GraphServiceClient graph = mock(GraphServiceClient.class, RETURNS_DEEP_STUBS);
    private final GraphEmailService service = new GraphEmailService(graph, templates,
            mock(GeneratedDocumentRepository.class), mock(FileStorageService.class));

    private void givenTemplate() {
        EmailTemplate template = mock(EmailTemplate.class);
        when(template.getSubject()).thenReturn("s");
        when(template.getBody()).thenReturn("b");
        when(templates.findByName("t")).thenReturn(Optional.of(template));
        ReflectionTestUtils.setField(service, "defaultSenderEmail", "default@example.com");
        ReflectionTestUtils.setField(service, "defaultBounceEmail", "bounce@example.com");
    }

    @Test
    void aClientSuppliedSenderCannotChangeTheGraphMailbox() {
        givenTemplate();

        service.sendEmailFromTemplate(new SendEmailRequest("to@example.com", "t", Map.of(), null, null,
                "ceo@example.com"));

        verify(graph.users()).byUserId("default@example.com");
        verify(graph.users(), never()).byUserId("ceo@example.com");
    }

    @Test
    void theDefaultMailboxIsUsedWhenNoSenderIsGiven() {
        givenTemplate();

        service.sendEmailFromTemplate(new SendEmailRequest("to@example.com", "t", Map.of(), null, null, null));

        verify(graph.users()).byUserId("default@example.com");
    }

    @Test
    void aBlankSenderIsIgnoredToo() {
        givenTemplate();

        service.sendEmailFromTemplate(new SendEmailRequest("to@example.com", "t", Map.of(), null, null, "  "));

        verify(graph.users()).byUserId("default@example.com");
    }
}
