package com.almanara.edms.common.outbox.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.outbox.entity.OutboxMessage;
import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.email.delivery.EmailDeliveryMessage;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Service
public class OutboxMessagePublisher {

    static final int MAX_OUTBOX_ATTEMPTS = 5;

    static final String DOCUMENT_GENERATION = "DOCUMENT_GENERATION";

    public static final String EMAIL = "EMAIL";

    /** Where a message type is published, and the type its stored JSON payload is read back as. */
    record Route(String exchange, String routingKey, Class<?> payloadType) {
    }

    static final Map<String, Route> ROUTES = Map.of(
            DOCUMENT_GENERATION, new Route(RabbitMQConfig.DOC_EXCHANGE, RabbitMQConfig.DOC_ROUTING_KEY,
                    DocumentGenerationMessage.class),
            // the email module's delivery queue, not the legacy EMAIL_QUEUE (which carries SendEmailRequest)
            EMAIL, new Route(RabbitMQConfig.EMAIL_EXCHANGE, RabbitMQConfig.EMAIL_DELIVERY_ROUTING_KEY,
                    EmailDeliveryMessage.class));

    private final OutboxRepository outboxRepository;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper jsonMapper;
    private final GeneratedDocumentService generatedDocumentService;
    private final TransactionTemplate publishTransaction;
    private final long confirmTimeoutMs;

    public OutboxMessagePublisher(OutboxRepository outboxRepository, RabbitTemplate rabbitTemplate,
            ObjectMapper jsonMapper, GeneratedDocumentService generatedDocumentService,
            PlatformTransactionManager transactionManager,
            @Value("${app.outbox.confirm-timeout-ms:5000}") long confirmTimeoutMs) {
        this.outboxRepository = outboxRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.jsonMapper = jsonMapper;
        this.generatedDocumentService = generatedDocumentService;
        // The fast path runs after the caller's commit, so it needs a transaction of its own.
        this.publishTransaction = new TransactionTemplate(transactionManager);
        this.publishTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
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
            publishAfterCommit(saved.getId());
        } catch (JacksonException e) {
            throw new RuntimeException("Failed to serialize outbox payload", e);
        }
    }

    /**
     * Stores a message of any routed type (see {@link #ROUTES}) in the caller's transaction and publishes it right
     * after that transaction commits; the scheduled poller delivers it if that publish does not succeed.
     */
    @Transactional
    public void enqueue(UUID aggregateId, String type, Object payload) {
        if (!ROUTES.containsKey(type)) {
            throw new IllegalArgumentException("No outbox route for message type " + type);
        }
        OutboxMessage message = new OutboxMessage();
        message.setAggregateId(aggregateId);
        message.setType(type);
        message.setPayload(jsonMapper.writeValueAsString(payload));
        message.setStatus(OutboxMessage.Status.PENDING);
        message.setAttempts(0);
        OutboxMessage saved = outboxRepository.save(message);
        publishAfterCommit(saved.getId());
    }

    /**
     * Fast path: publish as soon as the row is committed instead of waiting for the poller. Without a transaction to
     * wait for (direct calls, tests), the row is already stored, so it is published now.
     */
    private void publishAfterCommit(UUID outboxId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publishNow(outboxId);
                }
            });
        } else {
            publishNow(outboxId);
        }
    }

    /**
     * Publishes one committed message now, under the same row lock the poller takes, so the two never publish it
     * together. It is marked SENT only after the broker confirmed it; any failure leaves it PENDING and untouched (no
     * attempt counted, no FAILED delay) for the poller to deliver. Never throws: the caller already committed.
     */
    void publishNow(UUID outboxId) {
        try {
            publishTransaction.executeWithoutResult(status -> outboxRepository.findAndLockPendingById(outboxId)
                    .ifPresent(message -> {
                        String failure = publish(message);
                        if (failure == null) {
                            outboxRepository.markAsSent(message.getId(), Instant.now());
                            log.debug("Outbox message {} published immediately", message.getId());
                        } else {
                            log.warn("Immediate publish of outbox message {} failed, left for the poller: {}",
                                    message.getId(), failure);
                        }
                    }));
        } catch (RuntimeException e) {
            log.warn("Immediate publish of outbox message {} failed, left for the poller: {}", outboxId,
                    e.getMessage());
        }
    }

    /** Publishes one message to its type's route and waits for the broker; null when confirmed and routed. */
    private String publish(OutboxMessage message) {
        Route route = ROUTES.get(message.getType());
        if (route == null) {
            return "No outbox route for message type " + message.getType();
        }
        try {
            Object payload = jsonMapper.readValue(message.getPayload(), route.payloadType());
            CorrelationData correlation = new CorrelationData(message.getId().toString());
            rabbitTemplate.convertAndSend(
                    route.exchange(),
                    route.routingKey(),
                    payload,
                    rabbitMessage -> {
                        rabbitMessage.getMessageProperties().setCorrelationId(UUID.randomUUID().toString());
                        return rabbitMessage;
                    },
                    correlation
            );
            return deliveryFailure(correlation);
        } catch (JacksonException | AmqpException e) {
            return e.getMessage();
        }
    }

    /** Recovery path: delivers whatever the fast path did not (failed publish, crash before the commit callback). */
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
            String failure = publish(message);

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