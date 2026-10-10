package com.almanara.edms.document.engine.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.engine.dto.UnifiedDocumentGenerationRequest;
import com.almanara.edms.document.engine.service.DataFetcherService;
import com.almanara.edms.document.engine.service.DocumentDataResolver;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.selection.DocumentDataAccess;
import com.almanara.edms.document.selection.DocumentSelectionRepository;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.service.SignatureService;

/** BR-002: {@code POST /documents/generate} links a shipment only for a caller who may read it. */
class DocumentGenerationControllerShipmentLinkTest {

    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentSelectionService selectionService = mock(DocumentSelectionService.class);
    private final OutboxMessagePublisher outbox = mock(OutboxMessagePublisher.class);
    private final DocumentGenerationController controller = new DocumentGenerationController(documents,
            selectionService, outbox, mock(ApplicationEventPublisher.class), mock(DocumentEngineService.class),
            mock(SignatureService.class),
            new DocumentDataAccess(new DataFetcherService(), mock(DocumentSelectionRepository.class),
                    mock(GeneratedDocumentRepository.class), mock(DocumentDataResolver.class)));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void generatingWithAShipmentNeedsShipmentReadAndCreatesNothingOtherwise() {
        loginWith("DOCUMENT_GENERATE"); // no SHIPMENT_READ

        assertThatThrownBy(() -> controller.generateUnified(request(UUID.randomUUID())))
                .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(documents, selectionService, outbox);
    }

    @Test
    void generatingWithAShipmentAndShipmentReadProceeds() {
        UUID shipmentId = UUID.randomUUID();
        GeneratedDocumentResponse created = mock(GeneratedDocumentResponse.class);
        when(created.id()).thenReturn(UUID.randomUUID());
        when(documents.create(any())).thenReturn(created);
        loginWith("DOCUMENT_GENERATE", "SHIPMENT_READ");

        controller.generateUnified(request(shipmentId));

        verify(documents).create(any());
    }

    @Test
    void generatingWithoutAShipmentNeedsNoShipmentAuthority() {
        GeneratedDocumentResponse created = mock(GeneratedDocumentResponse.class);
        when(created.id()).thenReturn(UUID.randomUUID());
        when(documents.create(any())).thenReturn(created);
        loginWith("DOCUMENT_GENERATE");

        controller.generateUnified(request(null));

        verify(documents).create(any());
    }

    private static UnifiedDocumentGenerationRequest request(UUID shipmentId) {
        return new UnifiedDocumentGenerationRequest(UUID.randomUUID(), "EXCEL", List.of(), null, false, null,
                shipmentId);
    }

    private static void loginWith(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice", null,
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }
}
