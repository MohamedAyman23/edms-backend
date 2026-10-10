package com.almanara.edms.email.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.email.dto.SendEmailRequest;
import com.almanara.edms.email.entity.EmailTemplate;
import com.almanara.edms.email.repository.EmailTemplateRepository;
import com.almanara.edms.file.service.FileStorageService;
import com.microsoft.graph.models.Message;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.graph.users.item.sendmail.SendMailPostRequestBody;

/** F6: password-reset variables are HTML-escaped in the body; the subject stays raw. BR-022 extends this to the legacy path. */
class GraphEmailServiceHtmlEscapingTest {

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
    private final GraphServiceClient graph = mock(GraphServiceClient.class, RETURNS_DEEP_STUBS);
    private final GraphEmailService service = new GraphEmailService(graph, templates,
            mock(GeneratedDocumentRepository.class), mock(FileStorageService.class));

    @Test
    void maliciousFullNameRendersAsTextAndAddsNoMarkup() {
        String fullName = "<script>alert(1)</script><a href=\"https://evil.example\">x</a><img src=x onerror=alert(1)>";

        Document body = Jsoup.parse(sendEscaped("Almanara EDMS - Password Reset", fullName, LINK).getBody().getContent());

        assertThat(body.select("script, img")).isEmpty();
        assertThat(body.select("a")).hasSize(1);
        assertThat(body.selectFirst("a").attr("href")).isEqualTo(LINK);
        assertThat(body.select("p").first().text()).isEqualTo("Hello " + fullName + ",");
    }

    @Test
    void valueCannotBreakOutOfTheQuotedHrefAttribute() {
        String link = "https://app.example.test/reset-password?token=a&b=\"x\" onclick=\"alert(1)";

        Document body = Jsoup.parse(sendEscaped("s", "Jane", link).getBody().getContent());

        Element anchor = body.selectFirst("a");
        assertThat(anchor.attributes().size()).isEqualTo(1);
        assertThat(anchor.attr("href")).isEqualTo(link);
    }

    @Test
    void normalNameAndResetLinkAreDeliveredUnchanged() {
        String bodyHtml = sendEscaped("s", "Jane O'Neil محمد", LINK).getBody().getContent();
        Document body = Jsoup.parse(bodyHtml);

        assertThat(body.select("p").first().text()).isEqualTo("Hello Jane O'Neil محمد,");
        assertThat(bodyHtml).contains("محمد"); // non-ASCII is not turned into entities
        assertThat(body.selectFirst("a").attr("href")).isEqualTo(LINK);
        assertThat(bodyHtml).contains("href=\"" + LINK + "\"").contains("<br>" + LINK + "</p>");
        assertThat(body.select("p").get(3).text()).endsWith(LINK);
    }

    @Test
    void subjectGetsRawValues() {
        Message message = sendEscaped("Reset for {{fullName}}", "A & B <x>", LINK);

        assertThat(message.getSubject()).isEqualTo("Reset for A & B <x>");
    }

    @Test
    void legacySendPathAlsoEscapesValues() {
        givenTemplate("s", "<p>{{v}}</p>");

        service.sendEmailFromTemplate(new SendEmailRequest("to@example.com", "t", Map.of("v", "<b>x</b>"), null,
                null, null));

        assertThat(sentMessage().getBody().getContent()).isEqualTo("<p>&lt;b&gt;x&lt;/b&gt;</p>");
    }

    // ==================== helpers ====================

    private Message sendEscaped(String subject, String fullName, String resetLink) {
        givenTemplate(subject, RESET_BODY);
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("fullName", fullName);
        variables.put("resetLink", resetLink);

        service.sendHtmlEscapedEmailFromTemplate(new SendEmailRequest("to@example.com", "t", variables, null,
                null, null));
        return sentMessage();
    }

    private void givenTemplate(String subject, String body) {
        EmailTemplate template = mock(EmailTemplate.class);
        when(template.getSubject()).thenReturn(subject);
        when(template.getBody()).thenReturn(body);
        when(templates.findByName("t")).thenReturn(Optional.of(template));
        ReflectionTestUtils.setField(service, "defaultSenderEmail", "default@example.com");
        ReflectionTestUtils.setField(service, "defaultBounceEmail", "bounce@example.com");
    }

    private Message sentMessage() {
        ArgumentCaptor<SendMailPostRequestBody> sent = ArgumentCaptor.forClass(SendMailPostRequestBody.class);
        verify(graph.users().byUserId("default@example.com").sendMail()).post(sent.capture());
        return sent.getValue().getMessage();
    }
}
