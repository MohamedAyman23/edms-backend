package com.almanara.edms.document.engine.messaging;

import java.util.UUID;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.common.web.StorageLogSafety;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.exception.GenerationSupersededException;
import com.almanara.edms.document.engine.exception.MissingSelectedRowsException;
import com.almanara.edms.document.engine.exception.MissingTemplateDataException;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.signature.service.InvalidSignatureImageException;
import com.almanara.edms.file.exception.StorageObjectNotFoundException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentGenerationConsumer {

    private final DocumentEngineService documentEngineService;
    private final GeneratedDocumentService generatedDocumentService;

    /**
     * Processes a document generation message.
     * @param message The document generation message.
     */
    @RabbitListener(queues = RabbitMQConfig.DOC_QUEUE, containerFactory = "documentGenerationContainerFactory")
    public void process(@Payload DocumentGenerationMessage message) {
        UUID docId = message.documentId();
        // wantsPdf asks for the rendered Excel/Word to be exported as PDF;
        // the engine converts only when the requested format is PDF.
        String format = message.wantsPdf() ? "PDF" : message.format();
        log.info("Processing generation for document: {}", docId);

        // Load document – if not found, exception is thrown (no ack, container will
        // retry)
        GeneratedDocument doc = generatedDocumentService.getEntityOrThrow(docId);

        // Idempotent checks – just return (container acks automatically)
        if (doc.getStatus() == GeneratedDocument.DocumentStatus.COMPLETED) {
            log.info("Document {} already COMPLETED. Ignoring duplicate.", docId);
            return;
        }

        if (doc.getStatus() != GeneratedDocument.DocumentStatus.PROCESSING) {
            log.warn("Document {} status is {}, not PROCESSING. Ignoring.", docId, doc.getStatus());
            return;
        }

        // A delivery of an earlier attempt (a late retry, a duplicate publish) must not run the current one: it
        // would generate with the earlier request's options or fail the newer attempt with its own error.
        if (message.attempt() != doc.getGenerationAttempts()) {
            log.warn("Stale generation message for document {}: attempt {}, current attempt {}. Ignoring.", docId,
                    message.attempt(), doc.getGenerationAttempts());
            return;
        }

        // Permanent failure detection – mark the document FAILED and acknowledge the message. Not thrown: the
        // listener's retry would only run again to find it FAILED, and a retry policy that excluded it would still
        // hand it to the recoverer, which dead-letters it. A failure to mark FAILED propagates and is retried.
        try {
            documentEngineService.validateBeforeGeneration(docId, format);
            documentEngineService.validateSignatureAccess(docId, message.signatureId(), message.userId());
        } catch (IllegalArgumentException e) {
            log.error("Permanent failure for {}: {}", docId, e.getMessage());
            // FAILED + "<ErrorCode>: <reason>"; these messages come from our own validation, so they are kept
            generatedDocumentService.markGenerationFailed(docId, message.attempt(),
                    DocumentGenerationFailureRecoverer.storedError(e, true));
            return;
        }

        // Generate – if this fails with a non-permanent exception, it will be retried
        // by the interceptor
        try {
            documentEngineService.generateDocument(docId, format, message.signatureId(), message.userId(),
                    message.attempt());
        } catch (MissingSelectedRowsException | MissingTemplateDataException | TemplateResourceLimitException
                | InvalidSignatureImageException | StorageObjectNotFoundException e) {
            // A selected row was deleted/deactivated after validation, the template reads data the selection does
            // not include, the template exceeds a resource limit, the stored signature image is unusable, or a
            // stored object (the template file) does not exist (E2E-F12): retrying cannot help. The stored reason is
            // a safe "<ErrorCode>: <message>" (never a storage key); the full message goes to the log, except when it
            // may name a storage key (F6).
            log.error("Permanent failure for {}: {}{}", docId, e.getClass().getSimpleName(),
                    StorageLogSafety.identifiesStorage(e) || e.getMessage() == null ? "" : ": " + e.getMessage());
            generatedDocumentService.markGenerationFailed(docId, message.attempt(),
                    DocumentGenerationFailureRecoverer.storedError(e, false)); // FAILED + safe reason
            return; // acknowledged: FAILED, no retry, no dead letter
        } catch (GenerationSupersededException e) {
            // Cancelled or deleted while rendering: the document stays as the user left it, nothing to retry.
            log.warn("Generation for {} discarded: {}", docId, e.getMessage());
            return;
        }
        log.info("Generation SUCCEEDED for: {}", docId);
    }
}