package com.almanara.edms.document.engine.controller;

import java.util.Arrays;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessageEvent;
import com.almanara.edms.document.engine.dto.DocumentGenerationResponse;
import com.almanara.edms.document.engine.dto.UnifiedDocumentGenerationRequest;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentSelectionService;
import com.almanara.edms.document.signature.service.SignatureService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/documents")
@RequiredArgsConstructor
public class DocumentGenerationController {

        private final GeneratedDocumentService documentService;
        private final DocumentSelectionService selectionService;
        private final OutboxMessagePublisher outboxPublisher;
        private final ApplicationEventPublisher eventPublisher;
        private final DocumentEngineService documentEngineService;
        private final SignatureService signatureService;

                @PostMapping("/generate")
        @PreAuthorize("hasAuthority('DOCUMENT_GENERATE')")
        @Transactional
        public ResponseEntity<DocumentGenerationResponse> generateUnified(
                        @Valid @RequestBody UnifiedDocumentGenerationRequest request) {

                String userId = SecurityContextHolder.getContext().getAuthentication().getName();

                // 0. An explicit signature must belong to the requester (404, like other owner-scoped lookups)
                if (request.signatureId() != null
                                && signatureService.resolveForStamping(request.signatureId(), userId) == null) {
                        throw ResourceNotFoundException.of("Signature", request.signatureId());
                }

                // 1. Create the document (DRAFT) – auto-numbers and pins the correct template
                GeneratedDocumentRequest createReq = new GeneratedDocumentRequest(
                                null,                    // documentNumber – auto
                                request.documentTypeId(),
                                null,                    // status – ignored
                                null,                    // fileName – auto
                                null,                    // storageKey – auto
                                null,                    // fileSize
                                null,                    // mimeType
                                request.format(),        // template format (EXCEL/WORD)
                                request.runtimeValues()
                );
                var docResponse = documentService.create(createReq);
                UUID docId = docResponse.id();

                // 2. Save selections
                selectionService.saveSelectionsFromRequests(docId, request.selections());

                // 3. Update status to PROCESSING
                documentService.updateStatus(docId, GeneratedDocument.DocumentStatus.PROCESSING, userId);

                // 4. Queue async generation
                UUID messageId = UUID.randomUUID();
                DocumentGenerationMessage message = new DocumentGenerationMessage(
                                messageId,
                                null,
                                docId,
                                request.format(),
                                userId,
                                request.wantsPdf(),
                                request.signatureId());
                outboxPublisher.saveOutboxMessage(docId, "DOCUMENT_GENERATION", message);
                eventPublisher.publishEvent(new DocumentGenerationMessageEvent(message));

                return ResponseEntity.accepted()
                                .body(new DocumentGenerationResponse(
                                                docResponse,
                                                "Document created and generation queued.",
                                                null));
        }

        // ==================== TEST ENDPOINT (TEMPORARY) ====================
        @GetMapping("/test-generate/{docId}")
        @PreAuthorize("hasAuthority('DOCUMENT_GENERATE')")
        public ResponseEntity<String> testGenerate(@PathVariable UUID docId) {
                try {
                        documentEngineService.generateDocument(docId, "EXCEL");
                        return ResponseEntity.ok("Generation succeeded.");
                } catch (Exception e) {
                        return ResponseEntity.status(500).body(
                                        "Error: " + e.getMessage() + "\n" +
                                                        "Stack Trace:\n" + Arrays.toString(e.getStackTrace()));
                }
        }
}