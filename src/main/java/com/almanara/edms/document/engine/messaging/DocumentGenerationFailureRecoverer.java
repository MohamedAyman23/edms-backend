package com.almanara.edms.document.engine.messaging;

import java.util.Map;
import java.util.UUID;

import org.springframework.amqp.core.AmqpTemplate;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.almanara.edms.common.config.RabbitMQConfig;
import com.almanara.edms.common.web.StorageLogSafety;
import com.almanara.edms.document.engine.exception.DocumentGenerationException;
import com.almanara.edms.document.engine.exception.MissingSelectedRowsException;
import com.almanara.edms.document.engine.exception.MissingTemplateDataException;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.signature.service.InvalidSignatureImageException;
import com.almanara.edms.document.template.exception.TemplateValidationException;
import com.almanara.edms.file.exception.StorageObjectNotFoundException;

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
        this(new SanitizedRepublisher(rabbitTemplate, RabbitMQConfig.DOC_DLX, RabbitMQConfig.DOC_DLQ_ROUTING_KEY),
                documents);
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
            boolean marked = documents.markGenerationFailed(documentId, attemptOf(message),
                    storedError(deepestCause(cause), false));
            if (marked) {
                // Full detail stays in the server log; a message that may name a storage key or path is left out (F6).
                log.error("Generation retries exhausted for document {}: marked FAILED ({}{})", documentId,
                        rootClassName(cause), detailOf(cause));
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

    private static Throwable deepestCause(Throwable cause) {
        Throwable root = cause;
        while (root != null && root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root;
    }

    /** The deepest cause's message for the server log, unless it may identify a storage object. */
    private static String detailOf(Throwable cause) {
        Throwable root = deepestCause(cause);
        if (root == null || root.getMessage() == null || StorageLogSafety.identifiesStorage(cause)) {
            return "";
        }
        return ": " + root.getMessage();
    }

    static final String GENERIC_ERROR = "Document generation failed";
    private static final int MAX_STORED_LENGTH = 500;

    /**
     * The text stored on a failed document, which users can read: {@code "<ErrorCode>: <safe message>"}. The code is
     * the exception's simple class name. The message is kept only when it is ours and meant for the user (the
     * allow-listed exception types, or any message when {@code messageIsOurs}, for failures raised by our own
     * validation); anything else, including every storage failure, becomes a fixed text, so no storage key, file name,
     * stack trace or library message reaches the document. The full detail is in the server log.
     */
    static String storedError(Throwable error, boolean messageIsOurs) {
        if (error == null) {
            return "Error: " + GENERIC_ERROR;
        }
        String message;
        if (error instanceof StorageObjectNotFoundException) {
            message = "A required stored file was not found";
        } else if ((messageIsOurs || isUserFacing(error)) && error.getMessage() != null
                && !error.getMessage().isBlank()) {
            message = error.getMessage().replaceAll("\\p{Cntrl}+", " ").strip();
            if (message.length() > MAX_STORED_LENGTH) {
                message = message.substring(0, MAX_STORED_LENGTH);
            }
        } else {
            message = GENERIC_ERROR;
        }
        return errorCode(error) + ": " + message;
    }

    /** Exceptions whose messages we write for the user of the failed document (no keys, paths or library text). */
    private static boolean isUserFacing(Throwable error) {
        return error instanceof DocumentGenerationException || error instanceof TemplateValidationException
                || error instanceof MissingSelectedRowsException || error instanceof MissingTemplateDataException
                || error instanceof TemplateResourceLimitException || error instanceof InvalidSignatureImageException;
    }

    private static String errorCode(Throwable error) {
        String name = error == null ? "" : error.getClass().getSimpleName();
        return name.isEmpty() ? "Error" : name;
    }

    /**
     * Republishes the failed message to the dead-letter exchange like {@code RepublishMessageRecoverer}, but without
     * its {@code x-exception-message} / {@code x-exception-stacktrace} headers (a message can name a storage key and
     * a stack trace names internals): the copy carries the original body and properties, plus only
     * {@code x-error-code} (the deepest cause's simple class name) and {@code x-original-routing-key}.
     */
    static final class SanitizedRepublisher implements MessageRecoverer {

        static final String ERROR_CODE_HEADER = "x-error-code";
        static final String ORIGINAL_ROUTING_KEY_HEADER = "x-original-routing-key";

        private final AmqpTemplate template;
        private final String exchange;
        private final String routingKey;

        SanitizedRepublisher(AmqpTemplate template, String exchange, String routingKey) {
            this.template = template;
            this.exchange = exchange;
            this.routingKey = routingKey;
        }

        @Override
        public void recover(Message message, Throwable cause) {
            MessageProperties source = message.getMessageProperties();
            MessageProperties properties = new MessageProperties();
            properties.setContentType(source.getContentType());
            properties.setContentEncoding(source.getContentEncoding());
            properties.setMessageId(source.getMessageId());
            properties.setCorrelationId(source.getCorrelationId());
            properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            for (Map.Entry<String, Object> header : source.getHeaders().entrySet()) {
                String name = header.getKey();
                if (!name.startsWith("x-exception") && !name.equals(ERROR_CODE_HEADER)
                        && !name.equals(ORIGINAL_ROUTING_KEY_HEADER)) {
                    properties.setHeader(name, header.getValue());
                }
            }
            properties.setHeader(ERROR_CODE_HEADER, errorCode(deepestCause(cause)));
            if (source.getReceivedRoutingKey() != null) {
                properties.setHeader(ORIGINAL_ROUTING_KEY_HEADER, source.getReceivedRoutingKey());
            }
            template.send(exchange, routingKey, new Message(message.getBody(), properties));
        }
    }

    /** The class chain of the cause, for the log: the message may name a storage key or an original file name. */
    private static String rootClassName(Throwable cause) {
        return cause == null ? "Unknown error" : StorageLogSafety.classChain(cause);
    }
}
