package com.almanara.edms.document.engine.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.exception.GenerationSupersededException;
import com.almanara.edms.document.engine.exception.MissingTemplateDataException;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;

import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** edms.document.generation: one timed delivery per message, tagged only with its result. */
class DocumentGenerationMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final DocumentEngineService engine = mock(DocumentEngineService.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentGenerationConsumer consumer = new DocumentGenerationConsumer(engine, documents, registry);

    private final UUID docId = UUID.randomUUID();

    @Test
    void everyResultSeriesExistsAtZeroAndCarriesOnlyTheResultTag() {
        assertThat(registry.find(DocumentGenerationConsumer.GENERATION_METRIC).timers()).hasSize(5)
                .allSatisfy(timer -> {
                    assertThat(timer.count()).isZero();
                    assertThat(timer.getId().getTags()).extracting(tag -> tag.getKey()).containsExactly("result");
                });
    }

    @Test
    void aGeneratedDocumentIsSucceeded() {
        document(GeneratedDocument.DocumentStatus.PROCESSING);

        consumer.process(message());

        assertThat(timer("succeeded").count()).isEqualTo(1);
        assertThat(timer("succeeded").totalTime(java.util.concurrent.TimeUnit.NANOSECONDS)).isPositive();
    }

    @Test
    void aValidationFailureIsFailed() {
        document(GeneratedDocument.DocumentStatus.PROCESSING);
        doThrow(new IllegalArgumentException("no template")).when(engine).validateBeforeGeneration(docId, "EXCEL");

        consumer.process(message());

        assertThat(timer("failed").count()).isEqualTo(1);
        assertThat(timer("succeeded").count()).isZero();
    }

    @Test
    void aPermanentRenderingFailureIsFailed() {
        document(GeneratedDocument.DocumentStatus.PROCESSING);
        when(engine.generateDocument(eq(docId), anyString(), any(), anyString(), anyInt()))
                .thenThrow(new MissingTemplateDataException("missing data"));

        consumer.process(message());

        assertThat(timer("failed").count()).isEqualTo(1);
    }

    @Test
    void aDiscardedGenerationIsSuperseded() {
        document(GeneratedDocument.DocumentStatus.PROCESSING);
        when(engine.generateDocument(eq(docId), anyString(), any(), anyString(), anyInt()))
                .thenThrow(new GenerationSupersededException("cancelled"));

        consumer.process(message());

        assertThat(timer("superseded").count()).isEqualTo(1);
    }

    @Test
    void aDuplicateDeliveryIsSkipped() {
        document(GeneratedDocument.DocumentStatus.COMPLETED);

        consumer.process(message());

        assertThat(timer("skipped").count()).isEqualTo(1);
    }

    @Test
    void aDeliveryThatThrowsIsErrorAndStillThrows() {
        document(GeneratedDocument.DocumentStatus.PROCESSING);
        when(engine.generateDocument(eq(docId), anyString(), any(), anyString(), anyInt()))
                .thenThrow(new IllegalStateException("storage unavailable"));

        assertThatThrownBy(() -> consumer.process(message())).isInstanceOf(IllegalStateException.class);

        assertThat(timer("error").count()).isEqualTo(1);
        assertThat(timer("succeeded").count()).isZero();
    }

    private Timer timer(String result) {
        return registry.get(DocumentGenerationConsumer.GENERATION_METRIC).tag("result", result).timer();
    }

    private void document(GeneratedDocument.DocumentStatus status) {
        GeneratedDocument doc = new GeneratedDocument();
        doc.setStatus(status);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);
    }

    private DocumentGenerationMessage message() {
        return new DocumentGenerationMessage(UUID.randomUUID(), UUID.randomUUID(), docId, "EXCEL", "user", false,
                null, 0);
    }
}
