package com.almanara.edms.document.engine.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.listener.ListenerExecutionFailedException;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;

import com.almanara.edms.common.web.CapturedLogs;
import com.almanara.edms.document.generated.GeneratedDocumentService;

/** F6: the recoverer logs the class chain of a failure, never its message; the stored failure reason is unchanged. */
class DocumentGenerationFailureRecovererLogTest {

    private static final String SECRET_MESSAGE = "cannot read generated/secret-KEY-123/secret-name.xlsx";

    private final MessageRecoverer deadLetter = mock(MessageRecoverer.class);
    private final GeneratedDocumentService documents = mock(GeneratedDocumentService.class);
    private final DocumentGenerationFailureRecoverer recoverer = new DocumentGenerationFailureRecoverer(deadLetter,
            documents);
    private final UUID docId = UUID.randomUUID();

    private Message message(String json) {
        return new Message(json.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }

    private Throwable failure() {
        // a failure that identifies a storage object: its message names the key and must stay out of logs and storage
        return new ListenerExecutionFailedException("Listener threw exception",
                new com.almanara.edms.file.exception.StorageObjectNotFoundException(
                        "generated/secret-KEY-123/secret-name.xlsx", null),
                new Message(new byte[0]));
    }

    @Test
    void aMarkedFailureLogsTheClassChainAndStoresASafeReason() {
        when(documents.markGenerationFailed(eq(docId), anyInt(), anyString())).thenReturn(true);

        try (CapturedLogs logs = new CapturedLogs(DocumentGenerationFailureRecoverer.class)) {
            recoverer.recover(message("{\"documentId\":\"" + docId + "\",\"attempt\":2}"), failure());

            assertThat(logs.text()).contains(docId.toString()).contains("StorageObjectNotFoundException")
                    .doesNotContain("secret-KEY-123").doesNotContain("secret-name.xlsx");
        }
        verify(documents).markGenerationFailed(docId, 2,
                "StorageObjectNotFoundException: A required stored file was not found");
    }

    @Test
    void aFailureThatDoesNotIdentifyStorageLogsItsFullMessageButStoresOnlyAFixedText() {
        when(documents.markGenerationFailed(eq(docId), anyInt(), anyString())).thenReturn(true);
        Throwable cause = new ListenerExecutionFailedException("Listener threw exception",
                new IllegalStateException("render failed at S!A1"), new Message(new byte[0]));

        try (CapturedLogs logs = new CapturedLogs(DocumentGenerationFailureRecoverer.class)) {
            recoverer.recover(message("{\"documentId\":\"" + docId + "\"}"), cause);

            assertThat(logs.text()).contains(docId.toString()).contains("render failed at S!A1");
        }
        verify(documents).markGenerationFailed(docId, 0, "IllegalStateException: Document generation failed");
    }

    @Test
    void aMessageWithoutADocumentIdLogsNoFailureMessage() {
        try (CapturedLogs logs = new CapturedLogs(DocumentGenerationFailureRecoverer.class)) {
            recoverer.recover(message("{}"), failure());

            assertThat(logs.eventCount()).isEqualTo(1);
            assertThat(logs.text()).doesNotContain("secret-KEY-123").doesNotContain("secret-name.xlsx");
        }
    }

    @Test
    void aFailureWhileMarkingLogsTheClassOnly() {
        doThrow(new IllegalStateException("db rejected " + SECRET_MESSAGE)).when(documents)
                .markGenerationFailed(any(), anyInt(), any());

        try (CapturedLogs logs = new CapturedLogs(DocumentGenerationFailureRecoverer.class)) {
            recoverer.recover(message("{\"documentId\":\"" + docId + "\"}"), failure());

            assertThat(logs.text()).contains("IllegalStateException").doesNotContain("secret-KEY-123")
                    .doesNotContain("secret-name.xlsx");
        }
    }
}
