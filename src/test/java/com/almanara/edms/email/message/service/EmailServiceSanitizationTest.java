package com.almanara.edms.email.message.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.email.message.entity.EmailMessage;
import com.almanara.edms.email.message.entity.EmailRecipient;
import com.almanara.edms.email.message.repository.EmailMessageRepository;

/** queue() stores (and so sends) only sanitized HTML, and derives the text part only when none is supplied. */
class EmailServiceSanitizationTest {

    private static final String UNSAFE = "<p onclick=\"steal()\">Hello <b>there</b></p><script>alert(1)</script>"
            + "<img src=\"https://tracker.com/p.gif\"><a href=\"javascript:alert(1)\">click</a>";
    private static final String SANITIZED = "<p>Hello <b>there</b></p><a rel=\"noopener noreferrer\">click</a>";

    private final EmailMessageRepository repository = mock(EmailMessageRepository.class);
    private final OutboxMessagePublisher outbox = mock(OutboxMessagePublisher.class);
    private final EmailService service = new EmailService(repository, mock(GeneratedDocumentRepository.class), outbox,
            new EmailHtmlSanitizer(), "noreply@almanara.com");

    @BeforeEach
    void setUp() {
        when(repository.save(any(EmailMessage.class))).thenAnswer(inv -> {
            EmailMessage email = inv.getArgument(0);
            email.setId(UUID.randomUUID());
            return email;
        });
    }

    @Test
    void theStoredBodyIsTheSanitizedHtml() {
        EmailMessage stored = queue(UNSAFE, "Explicit text");

        assertThat(stored.getBodyHtml()).isEqualTo(SANITIZED);
        verify(outbox).enqueue(eq(stored.getId()), eq(OutboxMessagePublisher.EMAIL), any());
    }

    @Test
    void storedHtmlNeverContainsTheAttackersActiveMarkup() {
        String attack = "<svg onload=alert(1)><a xlink:href=javascript:x>s</a></svg>"
                + "<a href=\"java\nscript:alert(1)\" onmouseover=x()>l</a><p style=\"x:expression(alert(1))\">p</p>"
                + "<iframe srcdoc=\"<script>x</script>\"></iframe><form><button formaction=javascript:x>b</button></form>";

        String stored = queue(attack, null).getBodyHtml();

        assertThat(stored).isEqualTo("<a rel=\"noopener noreferrer\">l</a><p>p</p>");
        assertThat(stored.toLowerCase()).doesNotContain("svg", "javascript", "onload", "onmouseover", "expression",
                "iframe", "srcdoc", "formaction", "<script");
    }

    @Test
    void aBlankBodyTextIsDerivedFromTheSanitizedHtml() {
        assertThat(queue(UNSAFE, null).getBodyText()).isEqualTo("Hello there\nclick");
        assertThat(queue(UNSAFE, "   ").getBodyText()).isEqualTo("Hello there\nclick"); // nothing from the script
    }

    @Test
    void anExplicitBodyTextIsKeptAsGiven() {
        assertThat(queue(UNSAFE, "Hi,\n<not html> & kept").getBodyText()).isEqualTo("Hi,\n<not html> & kept");
    }

    private EmailMessage queue(String bodyHtml, String bodyText) {
        org.mockito.Mockito.clearInvocations(repository, outbox);
        service.queue(new EmailService.QueueCommand(
                List.of(new EmailService.Recipient(EmailRecipient.Type.TO, "to@example.com", null)),
                "Subject", bodyHtml, bodyText, null, null, null));
        ArgumentCaptor<EmailMessage> saved = ArgumentCaptor.forClass(EmailMessage.class);
        verify(repository).save(saved.capture());
        return saved.getValue();
    }
}
