package com.almanara.edms.document.engine.controller;

import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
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
import com.almanara.edms.document.engine.dto.RequeueGenerationRequest;
import com.almanara.edms.document.engine.dto.UnifiedDocumentGenerationRequest;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.dto.GeneratedDocumentRequest;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.selection.DocumentDataAccess;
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
        private final DocumentDataAccess documentDataAccess;

        @PostMapping("/generate")
        @PreAuthorize("hasAuthority('DOCUMENT_GENERATE')")
        @Transactional
        public ResponseEntity<DocumentGenerationResponse> generateUnified(
                        @Valid @RequestBody UnifiedDocumentGenerationRequest request) {

                String userId = SecurityContextHolder.getContext().getAuthentication().getName();

                // 0. An explicit signature must belong to the requester (404, like other
                // owner-scoped lookups)
                if (request.signatureId() != null
                                && signatureService.resolveForStamping(request.signatureId(), userId) == null) {
                        throw ResourceNotFoundException.of("Signature", request.signatureId());
                }

                // A requested shipment link needs that shipment's read authority (BR-002)
                documentDataAccess.requireShipmentLinkAllowed(request.shipmentId());

                // 1. Create the document (DRAFT) – auto-numbers and pins the correct template
                GeneratedDocumentRequest createReq = new GeneratedDocumentRequest(
                                null, // documentNumber – auto
                                request.documentTypeId(),
                                null, // status – ignored
                                null, // fileName – auto
                                null, // storageKey – auto
                                null, // fileSize
                                null, // mimeType
                                request.format(), // template format (EXCEL/WORD)
                                request.runtimeValues(),
                                request.shipmentId());
                var docResponse = documentService.create(createReq);
                UUID docId = docResponse.id();

                // 2. Save selections
                selectionService.saveSelectionsFromRequests(docId, request.selections());

                // 3. Update status to PROCESSING
                documentService.updateStatus(docId, GeneratedDocument.DocumentStatus.PROCESSING, userId);
                int attempt = documentService.markGenerationQueued(docId);

                // 4. Queue async generation
                UUID messageId = UUID.randomUUID();
                DocumentGenerationMessage message = new DocumentGenerationMessage(
                                messageId,
                                null,
                                docId,
                                request.format(),
                                userId,
                                request.wantsPdf(),
                                request.signatureId(),
                                attempt);
                outboxPublisher.saveOutboxMessage(docId, "DOCUMENT_GENERATION", message);
                eventPublisher.publishEvent(new DocumentGenerationMessageEvent(message));

                return ResponseEntity.accepted()
                                .body(new DocumentGenerationResponse(
                                                docResponse,
                                                "Document created and generation queued.",
                                                null));
        }

        /**
         * Queues generation again for an existing DRAFT or FAILED document (no new
         * document is created).
         * The status change and the outbox row are written in one transaction, so a
         * failure to queue leaves the
         * document as it was; the outbox then publishes the message exactly like a new
         * generation.
         */
        @PostMapping("/{id}/requeue")
        @PreAuthorize("hasAuthority('DOCUMENT_GENERATE')")
        @Transactional
        public ResponseEntity<DocumentGenerationResponse> requeue(@PathVariable UUID id,
                        @RequestBody(required = false) RequeueGenerationRequest request) {

                String userId = SecurityContextHolder.getContext().getAuthentication().getName();
                // Generating again reads the document's selected data, as the original
                // requester did.
                documentDataAccess.requireDocumentDataReadable(id);
                boolean wantsPdf = request != null && request.wantsPdf();
                UUID signatureId = request == null ? null : request.signatureId();

                // Same signature rule as /generate: an explicit signature must belong to the
                // requester.
                if (signatureId != null && signatureService.resolveForStamping(signatureId, userId) == null) {
                        throw ResourceNotFoundException.of("Signature", signatureId);
                }

                GeneratedDocument doc = documentService.requeueForGeneration(id, userId);
                String format = switch (doc.getTemplateVersion().getSourceType()) {
                        case UPLOADED_EXCEL -> "EXCEL";
                        case UPLOADED_WORD -> "WORD";
                        default -> throw new IllegalStateException("Only Excel and Word templates can be generated.");
                };

                DocumentGenerationMessage message = new DocumentGenerationMessage(UUID.randomUUID(), null, id, format,
                                userId, wantsPdf, signatureId, doc.getGenerationAttempts());
                outboxPublisher.saveOutboxMessage(id, "DOCUMENT_GENERATION", message);
                eventPublisher.publishEvent(new DocumentGenerationMessageEvent(message));

                return ResponseEntity.accepted().body(new DocumentGenerationResponse(documentService.findById(id),
                                "Document generation requeued.", null));
        }
}
