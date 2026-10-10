package com.almanara.edms.document.engine.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessageEvent;
import com.almanara.edms.document.engine.dto.RequeueGenerationRequest;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.selection.entity.DocumentSelection;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.service.SignatureService;
import com.almanara.edms.document.template.entity.TemplateVersion;

/** POST /documents/{id}/requeue: reuses the generate flow's outbox path, in one transaction, with the same auth. */
class DocumentGenerationControllerRequeueTest {

    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final OutboxMessagePublisher outbox = mock(OutboxMessagePublisher.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final SignatureService signatures = mock(SignatureService.class);
    private final DocumentSelectionRepository selections = mock(DocumentSelectionRepository.class);
    private final DocumentGenerationController controller = new DocumentGenerationController(documents,
            mock(DocumentSelectionService.class), outbox, events, mock(DocumentEngineService.class), signatures,
            new DocumentDataAccess(new DataFetcherService(), selections, org.mockito.Mockito.mock(com.almanara.edms.document.generated.GeneratedDocumentRepository.class), org.mockito.Mockito.mock(com.almanara.edms.document.engine.service.DocumentDataResolver.class)));

    private final UUID docId = UUID.randomUUID();
    private final UUID signatureId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("alice", null, List.of()));
        when(documents.requeueForGeneration(docId, "alice")).thenAnswer(inv -> document(
                TemplateVersion.SourceType.UPLOADED_EXCEL));
        when(documents.findById(docId)).thenReturn(mock(GeneratedDocumentResponse.class));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private GeneratedDocument document(TemplateVersion.SourceType sourceType) {
        TemplateVersion template = new TemplateVersion();
        template.setSourceType(sourceType);
        GeneratedDocument doc = new GeneratedDocument();
        doc.setId(docId);
        doc.setTemplateVersion(template);
        return doc;
    }

    // ------------------------------------------------------------ success: same outbox path as /generate

    @Test
    void requeueQueuesTheSameOutboxMessageAsANewGeneration() {
        var response = controller.requeue(docId, new RequeueGenerationRequest(true, null));

        assertThat(response.getStatusCode().value()).isEqualTo(202);
        InOrder order = inOrder(documents, outbox, events);
        order.verify(documents).requeueForGeneration(docId, "alice");
        ArgumentCaptor<DocumentGenerationMessage> message = ArgumentCaptor.forClass(DocumentGenerationMessage.class);
        order.verify(outbox).saveOutboxMessage(eq(docId), eq("DOCUMENT_GENERATION"), message.capture());
        order.verify(events).publishEvent(any(DocumentGenerationMessageEvent.class));
        assertThat(message.getValue().documentId()).isEqualTo(docId);
        assertThat(message.getValue().format()).isEqualTo("EXCEL");
        assertThat(message.getValue().userId()).isEqualTo("alice");
        assertThat(message.getValue().wantsPdf()).isTrue();
        assertThat(message.getValue().signatureId()).isNull();
    }

    // DE-07: a requeue queues its message for the attempt the requeue started
    @Test
    void theRequeuedMessageCarriesTheNewAttempt() {
        when(documents.requeueForGeneration(docId, "alice")).thenAnswer(inv -> {
            GeneratedDocument doc = document(TemplateVersion.SourceType.UPLOADED_EXCEL);
            doc.setGenerationAttempts(3); // the service moved the document to its next attempt
            return doc;
        });

        controller.requeue(docId, null);

        ArgumentCaptor<DocumentGenerationMessage> message = ArgumentCaptor.forClass(DocumentGenerationMessage.class);
        verify(outbox).saveOutboxMessage(eq(docId), eq("DOCUMENT_GENERATION"), message.capture());
        assertThat(message.getValue().attempt()).isEqualTo(3);
    }

    @Test
    void aWordTemplateIsQueuedAsWordAndNoBodyMeansDefaults() {
        when(documents.requeueForGeneration(docId, "alice")).thenAnswer(inv -> document(
                TemplateVersion.SourceType.UPLOADED_WORD));

        controller.requeue(docId, null);

        ArgumentCaptor<DocumentGenerationMessage> message = ArgumentCaptor.forClass(DocumentGenerationMessage.class);
        verify(outbox).saveOutboxMessage(eq(docId), eq("DOCUMENT_GENERATION"), message.capture());
        assertThat(message.getValue().format()).isEqualTo("WORD");
        assertThat(message.getValue().wantsPdf()).isFalse();
        assertThat(message.getValue().signatureId()).isNull();
    }

    @Test
    void anOwnSignatureIsAcceptedAndForwarded() {
        when(signatures.resolveForStamping(signatureId, "alice")).thenReturn(new Signature());

        controller.requeue(docId, new RequeueGenerationRequest(false, signatureId));

        ArgumentCaptor<DocumentGenerationMessage> message = ArgumentCaptor.forClass(DocumentGenerationMessage.class);
        verify(outbox).saveOutboxMessage(eq(docId), eq("DOCUMENT_GENERATION"),
                message.capture());
        assertThat(message.getValue().signatureId()).isEqualTo(signatureId);
    }

    // ------------------------------------------------------------ authorization / ownership

    @Test
    void aForeignSignatureIsRejectedBeforeAnyStateChangeOrQueueing() {
        when(signatures.resolveForStamping(signatureId, "alice")).thenReturn(null);

        assertThatThrownBy(() -> controller.requeue(docId, new RequeueGenerationRequest(false, signatureId)))
                .isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(documents, outbox, events);
    }

    @Test
    void theEndpointRequiresTheGenerationPermissionAndRunsInOneTransaction() throws Exception {
        Method method = DocumentGenerationController.class.getMethod("requeue", UUID.class,
                RequeueGenerationRequest.class);

        assertThat(method.getAnnotation(PreAuthorize.class).value()).isEqualTo("hasAuthority('DOCUMENT_GENERATE')");
        // the status change and the outbox row commit or roll back together
        assertThat(method.isAnnotationPresent(Transactional.class)).isTrue();
    }

    // ------------------------------------------------------------ DE-01: generating again reads the selected data

    @Test
    void requeueingADocumentOfDataTheCallerCannotReadIs403AndChangesNothing() {
        givenEmployeeSelection();
        loginWith("DOCUMENT_GENERATE"); // no EMPLOYEE_READ

        assertThatThrownBy(() -> controller.requeue(docId, null)).isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(documents, outbox, events);
    }

    @Test
    void requeueingADocumentOfDataTheCallerCanReadIsQueued() {
        givenEmployeeSelection();
        loginWith("DOCUMENT_GENERATE", "EMPLOYEE_READ");

        controller.requeue(docId, null);

        verify(outbox).saveOutboxMessage(eq(docId), eq("DOCUMENT_GENERATION"), any());
    }

    private void givenEmployeeSelection() {
        DocumentSelection selection = new DocumentSelection();
        selection.setTableName("employees");
        selection.setFieldNames(List.of("firstName"));
        when(selections.findByGeneratedDocumentId(docId)).thenReturn(List.of(selection));
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }

    // ------------------------------------------------------------ rejected requeue / publish failure

    @Test
    void anInvalidStatusIsRejectedAndNothingIsQueued() {
        when(documents.requeueForGeneration(docId, "alice")).thenThrow(new IllegalStateException(
                "Cannot requeue document with status: PROCESSING"));

        assertThatThrownBy(() -> controller.requeue(docId, null)).isInstanceOf(IllegalStateException.class);

        verify(outbox, never()).saveOutboxMessage(any(), any(), any());
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    void aFailureToQueueSurfacesSoTheTransactionRollsTheStatusChangeBack() {
        doThrow(new RuntimeException("outbox unavailable")).when(outbox).saveOutboxMessage(any(), any(), any());

        assertThatThrownBy(() -> controller.requeue(docId, null)).isInstanceOf(RuntimeException.class)
                .hasMessageContaining("outbox unavailable");

        verify(events, never()).publishEvent(any(Object.class));
    }
}
