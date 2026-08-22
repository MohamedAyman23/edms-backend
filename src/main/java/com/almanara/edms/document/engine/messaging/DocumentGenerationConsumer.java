package com.almanara.edms.document.engine.messaging;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.exception.PermanentFailureException;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.file.service.FileStorageService;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentGenerationConsumer {

    private final DocumentEngineService documentEngineService;
    private final GeneratedDocumentService generatedDocumentService;
    private final FileStorageService fileStorageService;

    @RabbitListener(queues = RabbitMQConfig.DOC_QUEUE, containerFactory = "documentGenerationContainerFactory")
    public void process(@Payload DocumentGenerationMessage message,
            @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag,
            Channel channel) {

        UUID docId = message.documentId();
        String format = message.format();
        log.info("Processing generation for document: {}", docId);

        try {
            // Check if the document is already completed or in an inconsistent state
            GeneratedDocument doc = generatedDocumentService.getEntityOrThrow(docId);

            if (doc.getStatus() == GeneratedDocument.DocumentStatus.COMPLETED) {
                log.info("Document {} already COMPLETED. Ignoring duplicate.", docId);
                safeAck(channel, deliveryTag);
                return;
            }

            if (doc.getStatus() == GeneratedDocument.DocumentStatus.PROCESSING
                    && doc.getStorageKey() != null
                    && fileStorageService.fileExists(doc.getStorageKey())) {
                log.warn("Document {} is PROCESSING but file exists in R2. Fixing DB.", docId);
                generatedDocumentService.updateStatus(docId, GeneratedDocument.DocumentStatus.COMPLETED, "system");
                safeAck(channel, deliveryTag);
                return;
            }

            if (doc.getStatus() != GeneratedDocument.DocumentStatus.PROCESSING) {
                log.warn("Document {} status is {}, not PROCESSING. Ignoring.", docId, doc.getStatus());
                safeAck(channel, deliveryTag);
                return;
            }

            // Permanent failure detection
            try {
                documentEngineService.validateBeforeGeneration(docId, format);
            } catch (IllegalArgumentException e) {
                throw new PermanentFailureException("Permanent failure: " + e.getMessage(), e);
            }

            // Generate
            documentEngineService.generateDocument(docId, format);
            safeAck(channel, deliveryTag);
            log.info("Generation SUCCEEDED for: {}", docId);

        } catch (PermanentFailureException e) {
            log.error("Permanent failure for {}: {}", docId, e.getMessage());
            safeNack(channel, deliveryTag, false);
        } catch (Exception e) {
            log.error("Transient failure for {}: {}", docId, e.getMessage(), e);
            // Re-throw the exception so the container can retry (the retry interceptor will handle it)
            throw new RuntimeException(e);
        }
    }

    private void safeAck(Channel channel, long deliveryTag) {
        try {
            if (channel.isOpen()) {
                channel.basicAck(deliveryTag, false);
            } else {
                log.warn("Channel closed, cannot ack delivery tag {}", deliveryTag);
            }
        } catch (IOException e) {
            log.warn("Failed to ack delivery tag {}: {}", deliveryTag, e.getMessage());
        }
    }

    private void safeNack(Channel channel, long deliveryTag, boolean requeue) {
        try {
            if (channel.isOpen()) {
                channel.basicNack(deliveryTag, false, requeue);
            } else {
                log.warn("Channel closed, cannot nack delivery tag {}", deliveryTag);
            }
        } catch (IOException e) {
            log.warn("Failed to nack delivery tag {}: {}", deliveryTag, e.getMessage());
        }
    }
}