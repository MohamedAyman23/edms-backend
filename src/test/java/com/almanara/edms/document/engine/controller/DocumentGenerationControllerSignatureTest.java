package com.almanara.edms.document.engine.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.engine.dto.UnifiedDocumentGenerationRequest;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.entity.Signature;
import com.almanara.edms.document.signature.service.SignatureService;

/** H1: an explicit signatureId must belong to the requester, checked before the document is created. */
class DocumentGenerationControllerSignatureTest {

    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentSelectionService selections = mock(DocumentSelectionService.class);
    private final OutboxMessagePublisher outbox = mock(OutboxMessagePublisher.class);
    private final SignatureService signatures = mock(SignatureService.class);
    private final DocumentGenerationController controller = new DocumentGenerationController(documents, selections,
            outbox, mock(ApplicationEventPublisher.class), mock(DocumentEngineService.class), signatures,
            mock(DocumentDataAccess.class));
    private final UUID signatureId = UUID.randomUUID();

    @BeforeEach
    void login() {
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken("alice", null, List.of()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private UnifiedDocumentGenerationRequest request(UUID signature) {
        return new UnifiedDocumentGenerationRequest(UUID.randomUUID(), "EXCEL", List.of(), null, false, signature, null);
    }

    @Test
    void foreignSignatureIsRejectedBeforeAnyDocumentIsCreated() {
        when(signatures.resolveForStamping(signatureId, "alice")).thenReturn(null);

        assertThatThrownBy(() -> controller.generateUnified(request(signatureId)))
                .isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(documents, selections, outbox);
    }

    @Test
    void ownSignatureIsAccepted() {
        when(signatures.resolveForStamping(signatureId, "alice")).thenReturn(new Signature());
        when(documents.create(any(GeneratedDocumentRequest.class))).thenReturn(new GeneratedDocumentResponse(
                UUID.randomUUID(), "N1", UUID.randomUUID(), "INV", "Invoice", null, null, null, "DRAFT", "a", "k", null, null,
                "V1.0", true, null, true, null, null, null, null, null));

        assertThat(controller.generateUnified(request(signatureId)).getStatusCode().value()).isEqualTo(202);
        verify(outbox).saveOutboxMessage(any(), any(), any());
    }

    @Test
    void noSignatureNeedsNoOwnershipCheck() {
        when(documents.create(any(GeneratedDocumentRequest.class))).thenReturn(new GeneratedDocumentResponse(
                UUID.randomUUID(), "N1", UUID.randomUUID(), "INV", "Invoice", null, null, null, "DRAFT", "a", "k", null, null,
                "V1.0", true, null, true, null, null, null, null, null));

        assertThat(controller.generateUnified(request(null)).getStatusCode().value()).isEqualTo(202);
        verifyNoInteractions(signatures);
    }

    // DE-10: the generation status says queued as the document moves to PROCESSING and its message is written
    @Test
    void aNewGenerationIsMarkedQueuedWithItsMoveToProcessing() {
        UUID docId = UUID.randomUUID();
        when(documents.create(any(GeneratedDocumentRequest.class))).thenReturn(new GeneratedDocumentResponse(
                docId, "N1", UUID.randomUUID(), "INV", "Invoice", null, null, null, "DRAFT", "a", "k", null, null,
                "V1.0", true, null, true, null, null, null, null, null));

        controller.generateUnified(request(null));

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(documents, outbox);
        order.verify(documents).updateStatus(docId, com.almanara.edms.document.generated.entity.GeneratedDocument
                .DocumentStatus.PROCESSING, "alice");
        order.verify(documents).markGenerationQueued(docId);
        order.verify(outbox).saveOutboxMessage(org.mockito.ArgumentMatchers.eq(docId),
                org.mockito.ArgumentMatchers.eq("DOCUMENT_GENERATION"), any());
    }

    // DE-07: the message of a new generation carries the attempt its queueing started (the first one)
    @Test
    void aNewGenerationQueuesItsMessageForTheAttemptJustStarted() {
        UUID docId = UUID.randomUUID();
        when(documents.create(any(GeneratedDocumentRequest.class))).thenReturn(new GeneratedDocumentResponse(
                docId, "N1", UUID.randomUUID(), "INV", "Invoice", null, null, null, "DRAFT", "a", "k", null, null,
                "V1.0", true, null, true, null, null, null, null, null));
        when(documents.markGenerationQueued(docId)).thenReturn(1);

        controller.generateUnified(request(null));

        org.mockito.ArgumentCaptor<com.almanara.edms.document.engine.dto.DocumentGenerationMessage> message =
                org.mockito.ArgumentCaptor.forClass(com.almanara.edms.document.engine.dto.DocumentGenerationMessage.class);
        verify(outbox).saveOutboxMessage(org.mockito.ArgumentMatchers.eq(docId),
                org.mockito.ArgumentMatchers.eq("DOCUMENT_GENERATION"), message.capture());
        assertThat(message.getValue().attempt()).isEqualTo(1);
    }
}
