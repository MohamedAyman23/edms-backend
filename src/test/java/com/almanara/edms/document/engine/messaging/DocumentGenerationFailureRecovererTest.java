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
import org.springframework.amqp.listener.ListenerExecutionFailedException;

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
        // a library or unclassified message is never stored: a fixed text after the error code
        assertThat(error.getValue()).isEqualTo("IllegalArgumentException: Document generation failed");
        verify(documents, org.mockito.Mockito.times(1)).markGenerationFailed(any(), anyInt(), any());
    }

    // DE-07: exhausted retries fail only the attempt of their message; a stale one is still dead-lettered
    @Test
    void exhaustedRetriesFailOnlyTheMessagesAttemptAndAStaleOneIsStillDeadLettered() {
        Message stale = message("{\"documentId\":\"" + docId + "\",\"format\":\"EXCEL\",\"attempt\":1}");
        Throwable cause = listenerFailure(new IllegalStateException("render failed"));
        when(documents.markGenerationFailed(eq(docId), anyInt(), anyString())).thenReturn(false); // now on attempt 2

        recoverer.recover(stale, cause);

        verify(documents).markGenerationFailed(docId, 1, "IllegalStateException: Document generation failed");
        verify(deadLetter).recover(stale, cause);
    }

    @Test
    void aMessageFromBeforeAttemptsFailsAttemptZero() {
        recoverer.recover(messageFor(docId), listenerFailure(new IllegalStateException("render failed")));

        verify(documents).markGenerationFailed(docId, 0, "IllegalStateException: Document generation failed");
    }

    @Test
    void theErrorIsTheDeepestCauseNotAStackTrace() {
        Throwable cause = listenerFailure(new RuntimeException("wrapper", new IllegalStateException("disk full")));

        recoverer.recover(messageFor(docId), cause);

        verify(documents).markGenerationFailed(docId, 0, "IllegalStateException: Document generation failed");
    }

    // ------------------------------------------------------------ stored error sanitization

    @Test
    void ourOwnUserFacingMessagesAreKeptAfterTheErrorCode() {
        recoverer.recover(messageFor(docId), listenerFailure(
                new com.almanara.edms.document.engine.exception.DocumentGenerationException("Sheet S has no data")));

        verify(documents).markGenerationFailed(docId, 0,
                "DocumentGenerationException: Sheet S has no data");
    }

    @Test
    void aStorageFailureNeverStoresItsKey() {
        recoverer.recover(messageFor(docId), listenerFailure(
                new com.almanara.edms.file.exception.StorageObjectNotFoundException("templates/secret-KEY.xlsx",
                        null)));

        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        verify(documents).markGenerationFailed(eq(docId), anyInt(), error.capture());
        assertThat(error.getValue()).startsWith("StorageObjectNotFoundException: ").doesNotContain("secret-KEY");
    }

    @Test
    void aStoredErrorIsOneLineAndBounded() {
        String stored = DocumentGenerationFailureRecoverer.storedError(
                new com.almanara.edms.document.engine.exception.DocumentGenerationException(
                        "line1\nline2\tx" + "y".repeat(900)),
                false);

        assertThat(stored).doesNotContain("\n").doesNotContain("\t");
        assertThat(stored.length()).isLessThanOrEqualTo("DocumentGenerationException: ".length() + 500);
    }

    @Test
    void ourValidationMessagesAreKeptWhenTheCallerSaysTheyAreOurs() {
        assertThat(DocumentGenerationFailureRecoverer.storedError(
                new IllegalArgumentException("No selections found"), true))
                .isEqualTo("IllegalArgumentException: No selections found");
        assertThat(DocumentGenerationFailureRecoverer.storedError(
                new IllegalArgumentException("No selections found"), false))
                .isEqualTo("IllegalArgumentException: Document generation failed");
    }

    // ------------------------------------------------------------ dead-letter copy

    @Test
    void theDeadLetterCopyHasNoExceptionHeadersOnlyTheErrorCodeAndOriginalRoutingKey() {
        org.springframework.amqp.core.AmqpTemplate amqp = mock(org.springframework.amqp.core.AmqpTemplate.class);
        MessageProperties properties = new MessageProperties();
        properties.setContentType("application/json");
        properties.setReceivedRoutingKey("edms.document.generate");
        properties.setHeader("__TypeId__", "com.almanara.edms.document.engine.dto.DocumentGenerationMessage");
        properties.setHeader("x-exception-message", "cannot read generated/secret-KEY.xlsx");
        properties.setHeader("x-exception-stacktrace", "at com.almanara.Internal");
        Message original = new Message(("{\"documentId\":\"" + docId + "\"}").getBytes(StandardCharsets.UTF_8),
                properties);
        Throwable cause = listenerFailure(new RuntimeException("wrapper", new IllegalStateException("secret-KEY")));

        new DocumentGenerationFailureRecoverer.SanitizedRepublisher(amqp, "edms.document.dlx",
                "edms.document.failed").recover(original, cause);

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(amqp).send(eq("edms.document.dlx"), eq("edms.document.failed"), sent.capture());
        java.util.Map<String, Object> headers = sent.getValue().getMessageProperties().getHeaders();
        assertThat(headers.keySet()).noneMatch(name -> name.startsWith("x-exception"));
        assertThat(headers).containsEntry("x-error-code", "IllegalStateException")
                .containsEntry("x-original-routing-key", "edms.document.generate")
                .containsEntry("__TypeId__", "com.almanara.edms.document.engine.dto.DocumentGenerationMessage");
        assertThat(headers.values()).noneMatch(value -> String.valueOf(value).contains("secret"));
        assertThat(sent.getValue().getBody()).isEqualTo(original.getBody());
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
