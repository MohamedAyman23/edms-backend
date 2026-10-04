package com.almanara.edms.document.engine.messaging;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.rabbit.support.ListenerExecutionFailedException;

import com.almanara.edms.document.generated.GeneratedDocumentService;

/** E4: a message that exhausted its retries marks its document FAILED (best effort), then is dead-lettered. */
class DocumentGenerationFailureRecovererTest {

    private final MessageRecoverer deadLetter = mock(MessageRecoverer.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentGenerationFailureRecoverer recoverer = new DocumentGenerationFailureRecoverer(deadLetter,
            documents);
    private final UUID docId = UUID.randomUUID();

    private Message message(String json) {
        return new Message(json.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }

    private Message messageFor(UUID id) {
        return message("{\"messageId\":\"" + UUID.randomUUID() + "\",\"documentId\":\"" + id
                + "\",\"format\":\"EXCEL\",\"userId\":\"alice\",\"wantsPdf\":false,\"signatureId\":null}");
    }

    private Throwable listenerFailure(Throwable root) {
        return new ListenerExecutionFailedException("Listener threw exception", root, new Message(new byte[0]));
    }

    @Test
    void anExhaustedRenderFailureMarksTheDocumentFailedOnceAndThenDeadLetters() {
        Message message = messageFor(docId);
        Throwable cause = listenerFailure(new IllegalArgumentException("Formula token at S!A1 is invalid"));
        when(documents.markGenerationFailed(eq(docId), anyInt(), anyString())).thenReturn(true);

        recoverer.recover(message, cause);

        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        InOrder order = inOrder(documents, deadLetter);
        order.verify(documents).markGenerationFailed(eq(docId), anyInt(), error.capture());
        order.verify(deadLetter).recover(message, cause);
        assertThat(error.getValue()).isEqualTo("IllegalArgumentException: Formula token at S!A1 is invalid");
        verify(documents, org.mockito.Mockito.times(1)).markGenerationFailed(any(), anyInt(), any());
    }

    // DE-07: exhausted retries fail only the attempt of their message; a stale one is still dead-lettered
    @Test
    void exhaustedRetriesFailOnlyTheMessagesAttemptAndAStaleOneIsStillDeadLettered() {
        Message stale = message("{\"documentId\":\"" + docId + "\",\"format\":\"EXCEL\",\"attempt\":1}");
        Throwable cause = listenerFailure(new IllegalStateException("render failed"));
        when(documents.markGenerationFailed(eq(docId), anyInt(), anyString())).thenReturn(false); // now on attempt 2

        recoverer.recover(stale, cause);

        verify(documents).markGenerationFailed(docId, 1, "IllegalStateException: render failed");
        verify(deadLetter).recover(stale, cause);
    }

    @Test
    void aMessageFromBeforeAttemptsFailsAttemptZero() {
        recoverer.recover(messageFor(docId), listenerFailure(new IllegalStateException("render failed")));

        verify(documents).markGenerationFailed(docId, 0, "IllegalStateException: render failed");
    }

    @Test
    void theErrorIsTheDeepestCauseNotAStackTrace() {
        Throwable cause = listenerFailure(new RuntimeException("wrapper", new IllegalStateException("disk full")));

        recoverer.recover(messageFor(docId), cause);

        verify(documents).markGenerationFailed(docId, 0, "IllegalStateException: disk full");
    }

    @Test
    void aDocumentThatIsNoLongerProcessingIsNotTouchedAgainButStillDeadLetters() {
        Message message = messageFor(docId);
        when(documents.markGenerationFailed(eq(docId), anyInt(), anyString())).thenReturn(false);

        recoverer.recover(message, listenerFailure(new RuntimeException("boom")));

        verify(documents).markGenerationFailed(eq(docId), anyInt(), anyString());
        verify(deadLetter).recover(eq(message), any());
    }

    @Test
    void aFailureWhileMarkingNeverPreventsDeadLettering() {
        Message message = messageFor(docId);
        doThrow(new RuntimeException("db down")).when(documents).markGenerationFailed(any(), anyInt(), any());

        assertThatCode(() -> recoverer.recover(message, listenerFailure(new RuntimeException("boom"))))
                .doesNotThrowAnyException();

        verify(deadLetter).recover(eq(message), any());
    }

    @Test
    void unreadableMessagesAreDeadLetteredWithoutMarkingAnything() {
        for (String body : new String[] { "not json", "{}", "{\"documentId\":null}", "{\"documentId\":\"not-a-uuid\"}",
                "" }) {
            Message message = message(body);

            recoverer.recover(message, listenerFailure(new RuntimeException("boom")));

            verify(deadLetter).recover(eq(message), any());
        }
        verify(documents, never()).markGenerationFailed(any(), anyInt(), any());
    }
}
