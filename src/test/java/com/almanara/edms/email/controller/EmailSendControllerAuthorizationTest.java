package com.almanara.edms.email.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.service.GraphEmailService;

/** H7: attaching a document needs DOCUMENT_DOWNLOAD and a generated file, checked before sending or enqueueing. */
class EmailSendControllerAuthorizationTest {

    private final GraphEmailService email = mock(GraphEmailService.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentSelectionRepository selections = mock(DocumentSelectionRepository.class);
    private final EmailSendController controller = new EmailSendController(email, rabbit, documents,
            new DocumentDataAccess(new DataFetcherService(), selections, org.mockito.Mockito.mock(com.almanara.edms.document.generated.GeneratedDocumentRepository.class), org.mockito.Mockito.mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class)));
    private final UUID docId = UUID.randomUUID();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }

    private SendEmailRequest request(UUID documentId) {
        return new SendEmailRequest("to@example.com", "t", Map.of(), documentId, "PDF", "ceo@example.com");
    }

    private void givenDocument(Long fileSize) {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setFileSize(fileSize);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);
    }

    // ------------------------------------------------------------ without DOCUMENT_DOWNLOAD

    @Test
    void syncWithDocumentButWithoutDownloadPermissionIs403AndSendsNothing() {
        loginWith("EMAIL_SEND");
        givenDocument(10L);

        assertThatThrownBy(() -> controller.sendSync(request(docId))).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(email);
    }

    @Test
    void asyncWithDocumentButWithoutDownloadPermissionIs403AndPublishesNothing() {
        loginWith("EMAIL_SEND");
        givenDocument(10L);

        assertThatThrownBy(() -> controller.sendAsync(request(docId))).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(rabbit, email);
    }

    @Test
    void unauthenticatedCallerIsRejected() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> controller.sendSync(request(docId))).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(email, rabbit);
    }

    // ------------------------------------------------------------ accepted

    @Test
    void withBothPermissionsADocumentRequestIsAccepted() {
        loginWith("EMAIL_SEND", "DOCUMENT_DOWNLOAD");
        givenDocument(10L);
        SendEmailRequest request = request(docId);

        assertThat(controller.sendSync(request).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(controller.sendAsync(request).getStatusCode().value()).isEqualTo(202);

        verify(email).sendEmailFromTemplate(request);
        verify(rabbit).convertAndSend(anyString(), anyString(), any(SendEmailRequest.class));
    }

    @Test
    void withoutADocumentEmailSendAloneStillWorks() {
        loginWith("EMAIL_SEND");
        SendEmailRequest request = request(null);

        assertThat(controller.sendSync(request).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(controller.sendAsync(request).getStatusCode().value()).isEqualTo(202);

        verify(email).sendEmailFromTemplate(request);
        verifyNoInteractions(documents);
    }

    // ------------------------------------------------------------ no generated file

    @Test
    void aDocumentWithoutAGeneratedFileIsRejectedBeforeSendingOrPublishing() {
        loginWith("EMAIL_SEND", "DOCUMENT_DOWNLOAD");
        givenDocument(null);

        assertThatThrownBy(() -> controller.sendSync(request(docId))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not been generated");
        assertThatThrownBy(() -> controller.sendAsync(request(docId))).isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(email, rabbit);
    }

    @Test
    void permissionIsCheckedBeforeTheDocumentIsLoaded() {
        loginWith("EMAIL_SEND");

        assertThatThrownBy(() -> controller.sendSync(request(docId))).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(documents);
    }

    // ------------------------------------------------------------ DE-01: the attachment's selected data

    @Test
    void attachingADocumentOfDataTheCallerCannotReadIs403AndSendsOrQueuesNothing() {
        givenDocument(10L);
        givenEmployeeSelection();
        loginWith("EMAIL_SEND", "DOCUMENT_DOWNLOAD"); // no EMPLOYEE_READ

        assertThatThrownBy(() -> controller.sendSync(request(docId))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.sendAsync(request(docId))).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(email, rabbit);
    }

    @Test
    void attachingADocumentOfDataTheCallerCanReadIsSentAndQueued() {
        givenDocument(10L);
        givenEmployeeSelection();
        loginWith("EMAIL_SEND", "DOCUMENT_DOWNLOAD", "EMPLOYEE_READ");
        SendEmailRequest request = request(docId);

        controller.sendSync(request);
        controller.sendAsync(request);

        verify(email).sendEmailFromTemplate(request);
        verify(rabbit).convertAndSend(anyString(), anyString(), any(SendEmailRequest.class));
    }

    private void givenEmployeeSelection() {
        DocumentSelection selection = new DocumentSelection();
        selection.setTableName("employees");
        selection.setFieldNames(java.util.List.of("firstName"));
        when(selections.findByGeneratedDocumentId(docId)).thenReturn(java.util.List.of(selection));
    }
}
