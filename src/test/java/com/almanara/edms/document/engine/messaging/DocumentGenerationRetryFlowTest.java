package com.almanara.edms.document.engine.messaging;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import com.almanara.edms.document.engine.exception.PermanentFailureException;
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
                "IllegalArgumentException: Repeating blocks overlap on sheet 'S'"));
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

    // ------------------------------------------------------------ permanent failures keep their behaviour

    @Test
    void aValidationFailureEndsFailedWithoutRetryLoopOrRecoverer() {
        doThrow(new IllegalArgumentException("No selections found")).when(engine).validateBeforeGeneration(eq(docId),
                anyString());

        listener.onMessage(null, amqp);

        // first delivery -> FAILED (with its reason) + PermanentFailureException; the retry sees FAILED and ends
        verify(documents, times(1)).markGenerationFailed(docId, 0, "No selections found");
        verify(engine, never()).generateDocument(any(), anyString(), any(), anyString(), anyInt());
        verify(documents, never()).updateStatus(any(), any(), any());
        verify(deadLetter, never()).recover(any(), any());
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.FAILED);
    }

    @Test
    void missingRowsAtFetchTimeEndFailedOnceWithoutRetryLoopOrRecoverer() {
        doThrow(new MissingSelectedRowsException("Selected rows are missing or inactive for Employee: 1")).when(engine)
                .generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());

        listener.onMessage(null, amqp);

        verify(documents, times(1)).markGenerationFailed(docId, 0,
                "Selected rows are missing or inactive for Employee: 1");
        verify(engine, times(1)).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());
        verify(documents, never()).updateStatus(any(), any(), any());
        verify(deadLetter, never()).recover(any(), any());
    }

    // DE-03: a template reading data the selection does not include fails the same way on every attempt
    @Test
    void unselectedTemplateDataEndsFailedOnceWithoutRetryLoopOrRecoverer() {
        doThrow(new MissingTemplateDataException("Template token {{orders.notes}} at S!A1 reads field 'notes' of"
                + " orders, which the document's selection does not include; add it to the selection."))
                .when(engine).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());

        listener.onMessage(null, amqp);

        verify(documents, times(1)).markGenerationFailed(docId, 0, "Template token {{orders.notes}} at S!A1 reads field"
                + " 'notes' of orders, which the document's selection does not include; add it to the selection.");
        verify(engine, times(1)).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt()); // never rendered again
        // the retry delivered once more, saw FAILED instead of PROCESSING and ended before validating or generating
        verify(documents, times(2)).getEntityOrThrow(docId);
        verify(engine, times(1)).validateBeforeGeneration(eq(docId), anyString());
        verify(documents, never()).updateStatus(any(), any(), any());
        verify(deadLetter, never()).recover(any(), any());
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.FAILED);
    }

    // DE-07: attempt 1 fails permanently and the user requeues (attempt 2) before attempt 1's retry is delivered
    @Test
    void aLateRetryOfAnEarlierAttemptLeavesTheRequeuedAttemptAloneWhichThenCompletes() {
        doc.setGenerationAttempts(1);
        deliveredAttempt = 1;
        doThrow(new MissingSelectedRowsException("Selected rows are missing or inactive for Employee: 1")).when(engine)
                .generateDocument(eq(docId), anyString(), any(), anyString(), eq(1));
        doAnswer(inv -> {
            boolean marked = doc.getStatus() == DocumentStatus.PROCESSING && doc.getGenerationAttempts() == 1;
            if (marked) { // attempt 1 is FAILED; the requeue lands before its retry: PROCESSING again, attempt 2
                doc.setGenerationAttempts(2);
                doc.setGenerationError(null);
            }
            return marked;
        }).when(documents).markGenerationFailed(eq(docId), anyInt(), anyString());

        listener.onMessage(null, amqp); // attempt 1: fails, then its retry arrives during attempt 2

        verify(engine, times(1)).generateDocument(eq(docId), anyString(), any(), anyString(), eq(1)); // not again
        verify(documents, times(2)).getEntityOrThrow(docId); // the retry was delivered ...
        verify(engine, times(1)).validateBeforeGeneration(eq(docId), anyString()); // ... and ended before validating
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
    void anInvalidStoredSignatureImageEndsFailedOnceWithoutRetryLoopOrRecoverer() {
        doThrow(new InvalidSignatureImageException("Signature image dimensions 60000x60000 are not allowed"))
                .when(engine).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());

        listener.onMessage(null, amqp);

        // first delivery -> FAILED + PermanentFailureException; the redelivery sees FAILED and ends without generating
        verify(documents, times(1)).markGenerationFailed(docId, 0,
                "Signature image dimensions 60000x60000 are not allowed");
        verify(engine, times(1)).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());
        verify(documents, never()).updateStatus(any(), any(), any());
        verify(deadLetter, never()).recover(any(), any());
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.FAILED);
    }

    @Test
    void theConsumerStillThrowsPermanentFailureOnTheFirstDelivery() {
        doThrow(new IllegalArgumentException("No selections found")).when(engine).validateBeforeGeneration(eq(docId),
                anyString());

        assertThatThrownBy(() -> consumer.process(new DocumentGenerationMessage(UUID.randomUUID(), null, docId,
                "EXCEL", "alice", false, null, 0))).isInstanceOf(PermanentFailureException.class);
    }

    @Test
    void aSuccessfulGenerationIsUntouchedByTheRecoverer() {
        listener.onMessage(null, amqp);

        verify(engine, times(1)).generateDocument(eq(docId), anyString(), any(), anyString(), anyInt());
        verify(documents, never()).markGenerationFailed(any(), anyInt(), any());
        verify(deadLetter, never()).recover(any(), any());
    }
}
