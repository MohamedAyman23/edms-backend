package com.almanara.edms.email.message.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.almanara.edms.email.delivery.EmailSender;
import com.almanara.edms.email.delivery.OutgoingEmail;
import com.almanara.edms.email.entity.EmailTemplate;
import com.almanara.edms.email.repository.EmailTemplateRepository;

/**
 * F6 / BR-022: system emails are sent through the one mail provider after commit and never stored (the reset token
 * exists only in the email); variables are HTML-escaped in the body, the subject stays raw.
 */
class SystemEmailServiceTest {

    /** Body of the seeded "password_reset" template (V15). */
    private static final String RESET_BODY = "<html><body style=\"font-family: Arial, sans-serif; color: #222;\">"
            + "<p>Hello {{fullName}},</p>"
            + "<p>We received a request to reset your Almanara EDMS password. "
            + "Use the link below to choose a new password. The link expires in 30 minutes and can be used once.</p>"
            + "<p><a href=\"{{resetLink}}\">Reset your password</a></p>"
            + "<p>If the button does not work, copy this address into your browser:<br>{{resetLink}}</p>"
            + "<p>If you did not request this, you can ignore this email; your password will not change.</p>"
            + "</body></html>";
    private static final String LINK = "https://app.example.test/reset-password?token=Ab-_9xYz0123456789Ab-_9xYz0123456789Ab-_9xY";

    private final EmailTemplateRepository templates = mock(EmailTemplateRepository.class);
    private final EmailSender sender = mock(EmailSender.class);
    private final SystemEmailService service = new SystemEmailService(templates, sender, "noreply@example.com",
            Runnable::run);

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void sendsOneToRecipientFromTheConfiguredMailboxWithNoAttachments() {
        OutgoingEmail email = send("Reset", "<p>x</p>", Map.of());

        assertThat(email.to()).containsExactly(new OutgoingEmail.Address("to@example.com", null));
        assertThat(email.senderMailbox()).isEqualTo("noreply@example.com");
        assertThat(email.attachments()).isEmpty();
        assertThat(email.subject()).isEqualTo("Reset");
    }

    @Test
    void insideATransactionItIsSentOnlyAfterCommit() {
        givenTemplate("s", "b");
        TransactionSynchronizationManager.initSynchronization();

        service.sendFromTemplateAfterCommit("to@example.com", "t", Map.of());
        verifyNoInteractions(sender);

        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
        verify(sender).send(any());
    }

    @Test
    void aProviderFailureIsSwallowed() {
        givenTemplate("s", "b");
        when(sender.send(any())).thenThrow(new IllegalStateException("graph down"));

        service.sendFromTemplateAfterCommit("to@example.com", "t", Map.of());

        verify(sender).send(any());
    }

    @Test
    void maliciousFullNameRendersAsTextAndAddsNoMarkup() {
        String fullName = "<script>alert(1)</script><a href=\"https://evil.example\">x</a><img src=x onerror=alert(1)>";

        Document body = Jsoup.parse(reset("Almanara EDMS - Password Reset", fullName, LINK).bodyHtml());

        assertThat(body.select("script, img")).isEmpty();
        assertThat(body.select("a")).hasSize(1);
        assertThat(body.selectFirst("a").attr("href")).isEqualTo(LINK);
        assertThat(body.select("p").first().text()).isEqualTo("Hello " + fullName + ",");
    }

    @Test
    void valueCannotBreakOutOfTheQuotedHrefAttribute() {
        String link = "https://app.example.test/reset-password?token=a&b=\"x\" onclick=\"alert(1)";

        Document body = Jsoup.parse(reset("s", "Jane", link).bodyHtml());

        Element anchor = body.selectFirst("a");
        assertThat(anchor.attributes().size()).isEqualTo(1);
        assertThat(anchor.attr("href")).isEqualTo(link);
    }

    @Test
    void normalNameAndResetLinkAreDeliveredUnchanged() {
        String bodyHtml = reset("s", "Jane O'Neil محمد", LINK).bodyHtml();
        Document body = Jsoup.parse(bodyHtml);

        assertThat(body.select("p").first().text()).isEqualTo("Hello Jane O'Neil محمد,");
        assertThat(bodyHtml).contains("محمد"); // non-ASCII is not turned into entities
        assertThat(body.selectFirst("a").attr("href")).isEqualTo(LINK);
        assertThat(body.select("p").get(3).text()).endsWith(LINK);
    }

    @Test
    void subjectGetsRawValuesOnOneLine() {
        assertThat(reset("Reset for {{fullName}}", "A & B <x>", LINK).subject()).isEqualTo("Reset for A & B <x>");
        assertThat(reset("Reset for {{fullName}}", "A\r\nBcc: x", LINK).subject()).doesNotContain("\n")
                .doesNotContain("\r");
    }

    @Test
    void anyVariableIsEscapedInTheBody() {
        OutgoingEmail email = send("s", "<p>{{v}}</p>", Map.of("v", "<b>x</b>"));

        assertThat(email.bodyHtml()).isEqualTo("<p>&lt;b&gt;x&lt;/b&gt;</p>");
    }

    @Test
    void anUnknownTemplateSendsNothing() {
        when(templates.findByName("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.sendFromTemplateAfterCommit("to@example.com", "missing", Map.of()))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(sender);
    }

    // ==================== helpers ====================

    private OutgoingEmail reset(String subject, String fullName, String resetLink) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("fullName", fullName);
        variables.put("resetLink", resetLink);
        return send(subject, RESET_BODY, variables);
    }

    private OutgoingEmail send(String subject, String body, Map<String, ?> variables) {
        givenTemplate(subject, body);

        org.mockito.Mockito.clearInvocations(sender);
        service.sendFromTemplateAfterCommit("to@example.com", "t", variables); // no transaction: handed off at once

        ArgumentCaptor<OutgoingEmail> sent = ArgumentCaptor.forClass(OutgoingEmail.class);
        verify(sender).send(sent.capture());
        return sent.getValue();
    }

    private void givenTemplate(String subject, String body) {
        EmailTemplate template = new EmailTemplate();
        template.setName("t");
        template.setSubject(subject);
        template.setBody(body);
        when(templates.findByName("t")).thenReturn(Optional.of(template));
    }
}
