package com.almanara.edms.document.engine.messaging;

import java.util.UUID;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.rabbit.retry.RepublishMessageRecoverer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.common.web.StorageLogSafety;
import com.almanara.edms.document.generated.GeneratedDocumentService;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Called once by the retry interceptor when a document generation message has exhausted its retries. Marks the
 * document FAILED (it would otherwise stay PROCESSING forever) and then republishes the message to the
 * dead-letter exchange exactly as before.
 *
 * Marking is best-effort and never throws: whatever happens, the message is still republished, so a failure
 * here can neither redeliver the message again nor loop.
 */
@Slf4j
@Component
public class DocumentGenerationFailureRecoverer implements MessageRecoverer {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MessageRecoverer deadLetterRecoverer;
    private final GeneratedDocumentService documents;

    @Autowired
    public DocumentGenerationFailureRecoverer(RabbitTemplate rabbitTemplate, GeneratedDocumentService documents) {
        this(new RepublishMessageRecoverer(rabbitTemplate, RabbitMQConfig.DOC_DLX,
                RabbitMQConfig.DOC_DLQ_ROUTING_KEY), documents);
    }

    DocumentGenerationFailureRecoverer(MessageRecoverer deadLetterRecoverer, GeneratedDocumentService documents) {
        this.deadLetterRecoverer = deadLetterRecoverer;
        this.documents = documents;
    }

    @Override
    public void recover(Message message, Throwable cause) {
        markDocumentFailed(message, cause);
        deadLetterRecoverer.recover(message, cause);
    }

    private void markDocumentFailed(Message message, Throwable cause) {
        UUID documentId = null;
        try {
            documentId = documentIdOf(message);
            if (documentId == null) {
                log.error("Generation retries exhausted for a message without a readable documentId: {}",
                        rootClassName(cause));
                return;
            }
            boolean marked = documents.markGenerationFailed(documentId, attemptOf(message), rootMessage(cause));
            if (marked) {
                log.error("Generation retries exhausted for document {}: marked FAILED ({})", documentId,
                        rootClassName(cause));
            } else {
                log.warn("Generation retries exhausted for document {} but it is no longer PROCESSING on that"
                        + " attempt", documentId);
            }
        } catch (Exception e) {
            log.error("Could not mark document {} FAILED after exhausted retries: {}", documentId,
                    e.getClass().getSimpleName());
        }
    }

    private static UUID documentIdOf(Message message) {
        byte[] body = message == null ? null : message.getBody();
        if (body == null || body.length == 0) {
            return null;
        }
        JsonNode node = JSON.readTree(body).get("documentId");
        if (node == null || node.isNull()) {
            return null;
        }
        try {
            return UUID.fromString(node.asString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The generation attempt of the message (0 for a payload from before attempts, like a document of that time). */
    private static int attemptOf(Message message) {
        JsonNode node = JSON.readTree(message.getBody()).get("attempt");
        return node == null || node.isNull() ? 0 : node.asInt();
    }

    /** "ExceptionType: message" of the deepest cause: what actually went wrong, without a stack trace. */
    private static String rootMessage(Throwable cause) {
        Throwable root = cause;
        while (root != null && root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        if (root == null) {
            return "Unknown error";
        }
        return root.getClass().getSimpleName() + ": " + root.getMessage();
    }

    /** The class chain of the cause, for the log: the message may name a storage key or an original file name. */
    private static String rootClassName(Throwable cause) {
        return cause == null ? "Unknown error" : StorageLogSafety.classChain(cause);
    }
}
