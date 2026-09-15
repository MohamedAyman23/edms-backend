package com.almanara.edms.common.outbox.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxMessagePublisher {

    private static final int MAX_OUTBOX_ATTEMPTS = 5;

    private final OutboxRepository outboxRepository;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper jsonMapper;

        @Transactional
    public void saveOutboxMessage(UUID aggregateId, String type, DocumentGenerationMessage payload) {
        try {
            // Step 1: Create and save a placeholder row to get the generated ID
            OutboxMessage message = new OutboxMessage();
            message.setAggregateId(aggregateId);
            message.setType(type);
            message.setPayload("{}");
            message.setStatus(OutboxMessage.Status.PENDING);
            message.setAttempts(0);

            OutboxMessage saved = outboxRepository.save(message);

            // Step 2: Build the real payload with the saved outboxId
            DocumentGenerationMessage payloadWithOutboxId = new DocumentGenerationMessage(
                    payload.messageId(),
                    saved.getId(),
                    payload.documentId(),
                    payload.format(),
                    payload.userId(),
                    payload.wantsPdf(),
                    payload.signatureId()
            );

            String json = jsonMapper.writeValueAsString(payloadWithOutboxId);

            saved.setPayload(json);
            outboxRepository.save(saved);

            log.debug("Outbox message saved for aggregateId: {}", aggregateId);
        } catch (JacksonException e) {
            throw new RuntimeException("Failed to serialize outbox payload", e);
        }
    }

    @Scheduled(fixedDelay = 5000)
    @Transactional
    public void publishPendingMessages() {
        Instant cutoff = Instant.now().minusSeconds(2);
        List<OutboxMessage> pending = outboxRepository.findAndLockPendingMessages(cutoff);

        if (pending.isEmpty()) {
            return;
        }

        log.info("Found {} pending outbox messages to publish", pending.size());

        for (OutboxMessage message : pending) {
            try {
                DocumentGenerationMessage payload = jsonMapper.readValue(
                        message.getPayload(), DocumentGenerationMessage.class);

                // Use constants from RabbitMQConfig
                rabbitTemplate.convertAndSend(
                        RabbitMQConfig.DOC_EXCHANGE,
                        RabbitMQConfig.DOC_ROUTING_KEY,
                        payload,
                        rabbitMessage -> {
                            rabbitMessage.getMessageProperties().setCorrelationId(UUID.randomUUID().toString());
                            return rabbitMessage;
                        }
                );

                outboxRepository.markAsSent(message.getId(), Instant.now());
                log.info("Outbox message {} published successfully", message.getId());

            } catch (JacksonException | AmqpException e) {
                log.error("Failed to publish outbox message {}: {}", message.getId(), e.getMessage());
                outboxRepository.markAsFailed(message.getId(), e.getMessage());
            }
        }
    }

    @Scheduled(fixedDelay = 600000) // 10 minutes
    @Transactional
    public void retryFailedMessages() {
        Instant cutoff = Instant.now().minus(1, ChronoUnit.HOURS);
        int reset = outboxRepository.resetFailedToPending(MAX_OUTBOX_ATTEMPTS, cutoff);
        if (reset > 0) {
            log.info("Reset {} FAILED outbox messages back to PENDING for retry", reset);
        }
    }

    @Scheduled(cron = "0 0 3 * * *") // daily at 3am
    @Transactional
    public void purgeSentMessages() {
        Instant cutoff = Instant.now().minus(30, ChronoUnit.DAYS);
        int deleted = outboxRepository.deleteByStatusAndSentAtBefore(OutboxMessage.Status.SENT, cutoff);
        if (deleted > 0) {
            log.info("Purged {} SENT outbox messages older than 30 days", deleted);
        }
    }
}