package com.almanara.edms.document.engine.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** edms.document.dlq.received: one count per dead-lettered generation message, no tags. */
class DocumentGenerationDlqMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final DocumentGenerationDlqListener listener = new DocumentGenerationDlqListener(
            mock(OutboxRepository.class), registry);

    @Test
    void theCounterExistsAtZeroWithoutTags() {
        assertThat(registry.get(DocumentGenerationDlqListener.DLQ_METRIC).counter().count()).isZero();
        assertThat(registry.get(DocumentGenerationDlqListener.DLQ_METRIC).counter().getId().getTags()).isEmpty();
    }

    @Test
    void eachDeadLetteredMessageIsCounted() {
        listener.handleDlq(message());
        listener.handleDlq(message());

        assertThat(registry.get(DocumentGenerationDlqListener.DLQ_METRIC).counter().count()).isEqualTo(2);
    }

    private static DocumentGenerationMessage message() {
        return new DocumentGenerationMessage(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "EXCEL",
                "user", false, null, 0);
    }
}
