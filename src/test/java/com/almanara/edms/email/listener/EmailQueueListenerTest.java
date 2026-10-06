package com.almanara.edms.email.listener;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.service.GraphEmailService;

/** The legacy /email/send/async consumer is unchanged by the new delivery worker. */
class EmailQueueListenerTest {

    private final GraphEmailService graphEmailService = mock(GraphEmailService.class);
    private final EmailQueueListener listener = new EmailQueueListener(graphEmailService);
    private final SendEmailRequest request = new SendEmailRequest("to@example.com", "t", Map.of(), null, null, null);

    @Test
    void deliversTheLegacyRequestThroughGraphEmailService() {
        listener.processEmail(request);

        verify(graphEmailService).sendEmailFromTemplate(request);
    }

    @Test
    void aFailureIsRethrownForTheRetryAndDlq() {
        doThrow(new RuntimeException("graph down")).when(graphEmailService).sendEmailFromTemplate(request);

        assertThatThrownBy(() -> listener.processEmail(request)).isInstanceOf(RuntimeException.class)
                .hasMessage("Email processing failed");
    }
}
