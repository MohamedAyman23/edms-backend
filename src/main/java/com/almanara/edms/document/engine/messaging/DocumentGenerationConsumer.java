package com.almanara.edms.document.engine.messaging;

import java.util.UUID;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.exception.GenerationSupersededException;
import com.almanara.edms.document.engine.exception.MissingSelectedRowsException;
import com.almanara.edms.document.engine.exception.PermanentFailureException;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.GeneratedDocumentStorageKeys;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.signature.service.InvalidSignatureImageException;
import com.almanara.edms.file.service.FileStorageService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentGenerationConsumer {

    private final DocumentEngineService documentEngineService;
    private final GeneratedDocumentService generatedDocumentService;
    private final FileStorageService fileStorageService;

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

        if (doc.getStatus() == GeneratedDocument.DocumentStatus.PROCESSING
                && doc.getFileSize() != null
                && GeneratedDocumentStorageKeys.isGenerated(doc.getStorageKey())
                && fileStorageService.fileExists(doc.getStorageKey())) {
            log.warn("Document {} is PROCESSING but file exists in R2. Fixing DB.", docId);
            generatedDocumentService.updateStatus(docId, GeneratedDocument.DocumentStatus.COMPLETED, "system");
            return;
        }

        if (doc.getStatus() != GeneratedDocument.DocumentStatus.PROCESSING) {
            log.warn("Document {} status is {}, not PROCESSING. Ignoring.", docId, doc.getStatus());
            return;
        }

        // Permanent failure detection – mark document as FAILED before throwing
        try {
            documentEngineService.validateBeforeGeneration(docId, format);
            documentEngineService.validateSignatureAccess(docId, message.signatureId(), message.userId());
        } catch (IllegalArgumentException e) {
            log.error("Permanent failure for {}: {}", docId, e.getMessage());
            generatedDocumentService.updateStatus(docId, GeneratedDocument.DocumentStatus.FAILED, "system");
            throw new PermanentFailureException("Permanent failure: " + e.getMessage(), e);
        }

        // Generate – if this fails with a non-permanent exception, it will be retried
        // by the interceptor
        try {
            documentEngineService.generateDocument(docId, format, message.signatureId(), message.userId());
        } catch (MissingSelectedRowsException | TemplateResourceLimitException | InvalidSignatureImageException e) {
            // A selected row was deleted/deactivated after validation, the template exceeds a resource limit,
            // or the stored signature image is unusable: retrying cannot help.
            log.error("Permanent failure for {}: {}", docId, e.getMessage());
            generatedDocumentService.updateStatus(docId, GeneratedDocument.DocumentStatus.FAILED, "system");
            throw new PermanentFailureException("Permanent failure: " + e.getMessage(), e);
        } catch (GenerationSupersededException e) {
            // Cancelled or deleted while rendering: the document stays as the user left it, nothing to retry.
            log.warn("Generation for {} discarded: {}", docId, e.getMessage());
            return;
        }
        log.info("Generation SUCCEEDED for: {}", docId);
    }
}