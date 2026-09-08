package com.almanara.edms.document.engine.messaging;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentGenerationDlqListener {

    private final OutboxRepository outboxRepository;

    /**
     * Handles messages that have been moved to the Dead Letter Queue.
     * @param message The document generation message.
     */
    @RabbitListener(queues = RabbitMQConfig.DOC_DLQ)
    public void handleDlq(DocumentGenerationMessage message) {
        log.error("Document moved to DLQ: {}", message.documentId());

        List<OutboxMessage> outboxList = outboxRepository.findByAggregateIdAndType(
                message.documentId(), "DOCUMENT_GENERATION");
        if (!outboxList.isEmpty()) {
            OutboxMessage outbox = outboxList.get(0);
            outboxRepository.markAsFailed(outbox.getId(), "Message moved to DLQ");
            log.info("Outbox {} marked as FAILED", outbox.getId());
        } else {
            log.warn("No outbox record found for document: {}", message.documentId());
        }
        // Send alert (Slack/email) if we need to notify someone about the failure(future feature "Hassan")
    }
}