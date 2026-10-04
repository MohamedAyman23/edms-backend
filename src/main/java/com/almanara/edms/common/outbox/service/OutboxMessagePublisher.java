package com.almanara.edms.common.outbox.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.generated.GeneratedDocumentService;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Service
public class OutboxMessagePublisher {

    static final int MAX_OUTBOX_ATTEMPTS = 5;

    static final String DOCUMENT_GENERATION = "DOCUMENT_GENERATION";

    private final OutboxRepository outboxRepository;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper jsonMapper;
    private final GeneratedDocumentService generatedDocumentService;
    private final long confirmTimeoutMs;

    public OutboxMessagePublisher(OutboxRepository outboxRepository, RabbitTemplate rabbitTemplate,
            ObjectMapper jsonMapper, GeneratedDocumentService generatedDocumentService,
            @Value("${app.outbox.confirm-timeout-ms:5000}") long confirmTimeoutMs) {
        this.outboxRepository = outboxRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.jsonMapper = jsonMapper;
        this.generatedDocumentService = generatedDocumentService;
        this.confirmTimeoutMs = confirmTimeoutMs;
    }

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
                    payload.signatureId(),
                    payload.attempt()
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
            String failure;
            try {
                DocumentGenerationMessage payload = jsonMapper.readValue(
                        message.getPayload(), DocumentGenerationMessage.class);

                // Use constants from RabbitMQConfig
                CorrelationData correlation = new CorrelationData(message.getId().toString());
                rabbitTemplate.convertAndSend(
                        RabbitMQConfig.DOC_EXCHANGE,
                        RabbitMQConfig.DOC_ROUTING_KEY,
                        payload,
                        rabbitMessage -> {
                            rabbitMessage.getMessageProperties().setCorrelationId(UUID.randomUUID().toString());
                            return rabbitMessage;
                        },
                        correlation
                );
                failure = deliveryFailure(correlation);
            } catch (JacksonException | AmqpException e) {
                failure = e.getMessage();
            }

            if (failure == null) {
                outboxRepository.markAsSent(message.getId(), Instant.now());
                log.info("Outbox message {} published successfully", message.getId());
            } else {
                log.error("Failed to publish outbox message {}: {}", message.getId(), failure);
                outboxRepository.markAsFailed(message.getId(), failure);
            }
        }
    }

    /**
     * Waits for the broker's confirmation of one publish. Null when the broker acknowledged the message and routed
     * it to a queue; otherwise why it cannot count as sent (a nack, a return as unroutable, no confirmation in time).
     */
    private String deliveryFailure(CorrelationData correlation) {
        CorrelationData.Confirm confirm;
        try {
            confirm = correlation.getFuture().get(confirmTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return "No broker confirmation within " + confirmTimeoutMs + " ms";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Interrupted while waiting for the broker confirmation";
        } catch (ExecutionException e) {
            return "Broker confirmation failed: " + e.getCause().getMessage();
        }
        if (!confirm.ack()) {
            return "Broker rejected the message: " + confirm.reason();
        }
        ReturnedMessage returned = correlation.getReturned();
        if (returned != null) {
            return "Broker could not route the message: " + returned.getReplyCode() + " " + returned.getReplyText();
        }
        return null;
    }

    /**
     * Fails the documents of generation messages that used up their publish attempts, then gives the remaining FAILED
     * messages another try. Not one transaction: each step commits on its own, so one document that cannot be marked
     * does not undo the others or the reset.
     */
    @Scheduled(fixedDelay = 600000) // 10 minutes
    public void retryFailedMessages() {
        failExhaustedGenerations();
        Instant cutoff = Instant.now().minus(1, ChronoUnit.HOURS);
        int reset = outboxRepository.resetFailedToPending(MAX_OUTBOX_ATTEMPTS, cutoff);
        if (reset > 0) {
            log.info("Reset {} FAILED outbox messages back to PENDING for retry", reset);
        }
    }

    /**
     * A generation message that could not be delivered after {@link #MAX_OUTBOX_ATTEMPTS} publishes leaves its document
     * PROCESSING with nothing to generate it: the document becomes FAILED (and can be requeued), but only when this is
     * its latest generation message, so a newer requeue is never failed by an old message. The message then moves past
     * the ceiling, so it is handled once and never reset. A document that cannot be marked now is tried again on the
     * next run.
     */
    void failExhaustedGenerations() {
        for (OutboxMessage row : outboxRepository.findByStatusAndTypeAndAttempts(OutboxMessage.Status.FAILED,
                DOCUMENT_GENERATION, MAX_OUTBOX_ATTEMPTS)) {
            try {
                List<OutboxMessage> rows = outboxRepository.findByAggregateIdAndType(row.getAggregateId(),
                        DOCUMENT_GENERATION);
                if (!rows.isEmpty() && rows.get(0).getId().equals(row.getId())) {
                    boolean failed = generatedDocumentService.markGenerationFailed(row.getAggregateId(),
                            attemptOf(row), "Generation message could not be delivered: " + row.getLastError());
                    if (failed) {
                        log.error("Document {} marked FAILED: its generation message could not be delivered ({})",
                                row.getAggregateId(), row.getLastError());
                    }
                }
            } catch (ResourceNotFoundException e) {
                log.warn("Undeliverable generation message {} belongs to a missing document {}", row.getId(),
                        row.getAggregateId());
            } catch (RuntimeException e) {
                log.error("Could not fail the document of undeliverable message {}: {}", row.getId(), e.getMessage());
                continue; // stays at the ceiling: tried again on the next run
            }
            outboxRepository.markAsFailed(row.getId(), row.getLastError());
        }
    }

    /** The generation attempt a stored generation message was queued for (0 for a payload from before attempts). */
    private int attemptOf(OutboxMessage row) {
        return jsonMapper.readValue(row.getPayload(), DocumentGenerationMessage.class).attempt();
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