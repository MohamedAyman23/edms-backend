package com.almanara.edms.document.engine.messaging;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.aop.framework.ProxyFactory;

import com.almanara.edms.document.engine.dto.DocumentGenerationMessage;
import com.almanara.edms.document.engine.exception.MissingSelectedRowsException;
import com.almanara.edms.document.engine.exception.MissingTemplateDataException;
import com.almanara.edms.document.engine.exception.TemplateResourceLimitException;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.document.generated.entity.GeneratedDocument.DocumentStatus;
import com.almanara.edms.document.signature.service.InvalidSignatureImageException;

/**
 * E4 end to end through a real retry interceptor (same builder and policy shape as the document container factory,
 * with a tiny backoff): retries stay as before, a message that exhausts them marks its document FAILED once, and
 * the permanent-failure paths still end FAILED without a retry loop.
 */
class DocumentGenerationRetryFlowTest {

    /** The shape of a Rabbit listener invocation: the retry advice reads the AMQP message from args[1]. */
    interface Listener {
        void onMessage(Object channel, Message message);
    }

    private final DocumentEngineService engine = mock(DocumentEngineService.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final MessageRecoverer deadLetter = mock(MessageRecoverer.class);
    private final DocumentGenerationConsumer consumer = new DocumentGenerationConsumer(engine, documents);
    private final DocumentGenerationFailureRecoverer recoverer = new DocumentGenerationFailureRecoverer(deadLetter,
            documents);

    private final UUID docId = UUID.randomUUID();
    private GeneratedDocument doc;
    private Listener listener;
    /** The attempt the listener's message carries (the document starts on attempt 0, like one queued before DE-07). */
    private int deliveredAttempt = 0;
    private Message amqp;

    @BeforeEach
    void setUp() {
        doc = new GeneratedDocument();
        doc.setStatus(DocumentStatus.PROCESSING);
        when(documents.getEntityOrThrow(docId)).thenReturn(doc);
        // the real service moves PROCESSING -> FAILED on the failing attempt only; mimic it so a redelivery sees it
        doAnswer(inv -> {
            if (doc.getStatus() == DocumentStatus.PROCESSING
                    && doc.getGenerationAttempts() == (int) inv.getArgument(1)) {
                doc.setStatus(DocumentStatus.FAILED);
                doc.setGenerationError(inv.getArgument(2));
                return true;
            }
            return false;
        }).when(documents).markGenerationFailed(eq(docId), anyInt(), anyString());
        doAnswer(inv -> {
            doc.setStatus(inv.getArgument(1));
            return null;
        }).when(documents).updateStatus(eq(docId), any(), anyString());

        MethodInterceptor retry = (MethodInterceptor) RetryInterceptorBuilder.stateless().maxRetries(3)
                .backOffOptions(1, 1.0, 1).recoverer(recoverer).build();
        ProxyFactory factory = new ProxyFactory(
                (Listener) (channel, message) -> consumer.process(new DocumentGenerationMessage(UUID.randomUUID(),
                        null, docId, "EXCEL", "alice", false, null, deliveredAttempt)));
        factory.addAdvice(retry);
        listener = (Listener) factory.getProxy();

        amqp = new Message(("{\"documentId\":\"" + docId + "\"}").getBytes(StandardCharsets.UTF_8),
                new MessageProperties());
    }

    // ------------------------------------------------------------ render / template failures

    @Test
    void aRenderFailureIsRetriedThenMarksTheDocumentFailedOnceAndIsDeadLettered() {
        RuntimeException failure = new IllegalArgumentException("Repeating blocks overlap on sheet 'S'");
        doThrow(failure).when(engine).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());

        listener.onMessage(null, amqp); // the recoverer handles the exhausted message: nothing propagates

        verify(engine, atLeast(2)).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt()); // it was retried
        verify(documents, times(1)).markGenerationFailed(eq(docId), anyInt(), eq(
                "IllegalArgumentException: Document generation failed"));
        verify(deadLetter, times(1)).recover(eq(amqp), any());
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.FAILED);
    }

    @Test
    void aTransientFailureThatRecoversNeverMarksFailedOrDeadLetters() {
        doThrow(new IllegalStateException("storage unavailable")).doReturn(null).when(engine)
                .generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());

        listener.onMessage(null, amqp);

        verify(engine, times(2)).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());
        verify(documents, never()).markGenerationFailed(any(), anyInt(), any());
        verify(deadLetter, never()).recover(any(), any());
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.PROCESSING);
    }

    // ------------------------------------------------------------ DE-12: permanent failures run once
    //
    // The document is marked FAILED with its reason and the message is acknowledged: the listener returns normally,
    // so the retry interceptor neither runs it again nor hands it to the recoverer (no dead letter).

    /** Exactly one delivery, which failed the document with {@code reason} and dead-lettered nothing. */
    private void assertFailedOnceWithoutRetryOrRecoverer(String reason) {
        verify(documents, times(1)).getEntityOrThrow(docId); // no second delivery
        verify(engine, times(1)).validateBeforeGeneration(eq(docId), anyString());
        verify(documents, times(1)).markGenerationFailed(docId, 0, reason);
        verify(documents, never()).updateStatus(any(), any(), any());
        verify(deadLetter, never()).recover(any(), any());
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.FAILED);
        assertThat(doc.getGenerationError()).isEqualTo(reason);
    }

    @Test
    void aValidationFailureEndsFailedWithoutRetryOrRecoverer() {
        doThrow(new IllegalArgumentException("No selections found")).when(engine).validateBeforeGeneration(eq(docId),
                anyString());

        listener.onMessage(null, amqp);

        assertFailedOnceWithoutRetryOrRecoverer("IllegalArgumentException: No selections found");
        verify(engine, never()).generateDocument(any(), anyString(), any(), anyString(), anyInt());
    }

    @Test
    void aForeignSignatureEndsFailedWithoutRetryOrRecoverer() {
        doThrow(new IllegalArgumentException("Signature not found or not owned")).when(engine)
                .validateSignatureAccess(eq(docId), any(), any());

        listener.onMessage(null, amqp);

        assertFailedOnceWithoutRetryOrRecoverer("IllegalArgumentException: Signature not found or not owned");
        verify(engine, never()).generateDocument(any(), anyString(), any(), anyString(), anyInt());
    }

    @Test
    void missingRowsAtFetchTimeEndFailedOnceWithoutRetryOrRecoverer() {
        doThrow(new MissingSelectedRowsException("Selected rows are missing or inactive for Employee: 1")).when(engine)
                .generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());

        listener.onMessage(null, amqp);

        assertFailedOnceWithoutRetryOrRecoverer(
                "MissingSelectedRowsException: Selected rows are missing or inactive for Employee: 1");
        verify(engine, times(1)).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());
    }

    // DE-03: a template reading data the selection does not include fails the same way on every attempt
    @Test
    void unselectedTemplateDataEndsFailedOnceWithoutRetryOrRecoverer() {
        String reason = "Template token {{orders.notes}} at S!A1 reads field 'notes' of orders, which the document's"
                + " selection does not include; add it to the selection.";
        doThrow(new MissingTemplateDataException(reason)).when(engine)
                .generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());

        listener.onMessage(null, amqp);

        assertFailedOnceWithoutRetryOrRecoverer("MissingTemplateDataException: " + reason);
        verify(engine, times(1)).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());
    }

    @Test
    void aTemplateOverAResourceLimitEndsFailedOnceWithoutRetryOrRecoverer() {
        doThrow(new TemplateResourceLimitException("Formula at S!B1 is nested deeper than 64 levels.")).when(engine)
                .generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());

        listener.onMessage(null, amqp);

        assertFailedOnceWithoutRetryOrRecoverer(
                "TemplateResourceLimitException: Formula at S!B1 is nested deeper than 64 levels.");
        verify(engine, times(1)).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());
    }

    @Test
    void anInvalidStoredSignatureImageEndsFailedOnceWithoutRetryOrRecoverer() {
        doThrow(new InvalidSignatureImageException("Signature image dimensions 60000x60000 are not allowed"))
                .when(engine).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());

        listener.onMessage(null, amqp);

        assertFailedOnceWithoutRetryOrRecoverer(
                "InvalidSignatureImageException: Signature image dimensions 60000x60000 are not allowed");
        verify(engine, times(1)).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());
    }

    @Test
    void aPermanentFailureReturnsNormallyOnTheFirstDelivery() {
        doThrow(new IllegalArgumentException("No selections found")).when(engine).validateBeforeGeneration(eq(docId),
                anyString());

        consumer.process(new DocumentGenerationMessage(UUID.randomUUID(), null, docId, "EXCEL", "alice", false, null,
                0)); // no exception: the container acknowledges the message

        verify(documents).markGenerationFailed(docId, 0, "IllegalArgumentException: No selections found");
    }

    @Test
    void aFailureToMarkTheDocumentFailedStillPropagatesAndIsRetried() {
        doThrow(new IllegalArgumentException("No selections found")).when(engine).validateBeforeGeneration(eq(docId),
                anyString());
        doThrow(new IllegalStateException("database unavailable")).doReturn(true).when(documents)
                .markGenerationFailed(eq(docId), anyInt(), anyString());

        listener.onMessage(null, amqp); // first marking fails and propagates; the retry marks it

        verify(documents, times(2)).markGenerationFailed(docId, 0, "IllegalArgumentException: No selections found");
        verify(deadLetter, never()).recover(any(), any());
    }

    // ------------------------------------------------------------ DE-07: stale deliveries stay inert

    // attempt 1 fails permanently, the user requeues (attempt 2), then a duplicate of attempt 1's message arrives
    @Test
    void aDuplicateOfAnEarlierAttemptLeavesTheRequeuedAttemptAloneWhichThenCompletes() {
        doc.setGenerationAttempts(1);
        deliveredAttempt = 1;
        doThrow(new MissingSelectedRowsException("Selected rows are missing or inactive for Employee: 1")).when(engine)
                .generateDocument(eq(docId), anyString(), any(), anyString(), eq(1));

        listener.onMessage(null, amqp); // attempt 1: FAILED, acknowledged

        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.FAILED);
        doc.setStatus(DocumentStatus.PROCESSING); // the requeue: attempt 2
        doc.setGenerationAttempts(2);
        doc.setGenerationError(null);

        listener.onMessage(null, amqp); // a duplicate publish of attempt 1's message

        verify(engine, times(1)).generateDocument(eq(docId), anyString(), any(), anyString(), eq(1)); // not again
        verify(engine, times(1)).validateBeforeGeneration(eq(docId), anyString()); // the duplicate validated nothing
        verify(documents, times(1)).markGenerationFailed(eq(docId), anyInt(), anyString()); // attempt 2 never failed
        verify(deadLetter, never()).recover(any(), any());
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.PROCESSING);
        assertThat(doc.getGenerationAttempts()).isEqualTo(2);
        assertThat(doc.getGenerationError()).isNull();

        deliveredAttempt = 2; // attempt 2's own message
        listener.onMessage(null, amqp);

        verify(engine).generateDocument(eq(docId), anyString(), any(), anyString(), eq(2));
        verify(deadLetter, never()).recover(any(), any());
    }

    @Test
    void aSuccessfulGenerationIsUntouchedByTheRecoverer() {
        listener.onMessage(null, amqp);

        verify(engine, times(1)).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());
        verify(documents, never()).markGenerationFailed(any(), anyInt(), any());
        verify(deadLetter, never()).recover(any(), any());
    }
}
