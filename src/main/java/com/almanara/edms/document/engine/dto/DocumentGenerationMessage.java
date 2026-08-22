package com.almanara.edms.document.engine.dto;

import java.io.Serializable;
import java.util.UUID;

public record DocumentGenerationMessage(
        UUID messageId,
        UUID outboxId,      // <-- now included to let DLQ listener update outbox
        UUID documentId,
        String format,
        String userId
) implements Serializable {}