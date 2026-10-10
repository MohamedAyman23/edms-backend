package com.almanara.edms.email.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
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

/**
 * BR-022: the legacy send path (/email/send/sync, /async and the RabbitMQ listener all call sendEmailFromTemplate)
 * takes its variables from the request, so they must not be interpreted as HTML. The template body itself is
 * trusted markup and renders as written.
 */
class GraphEmailServiceLegacyPathEscapingTest {

    private static final String BODY = "<html><body><p>Hello {{name}},</p>"
            + "<p><a href=\"{{link}}\">Open</a></p></body></html>";

    private final EmailTemplateRepository templates = mock(EmailTemplateRepository.class);
    private final GraphServiceClient graph = mock(GraphServiceClient.class, RETURNS_DEEP_STUBS);
    private final GraphEmailService service = new GraphEmailService(graph, templates,
            mock(GeneratedDocumentRepository.class), mock(FileStorageService.class));

    @Test
    void variableMarkupInTheBodyRendersAsTextNotAsHtml() {
        String name = "<script>alert(1)</script><a href=\"https://evil.example/pay\">Pay now</a><img src=x onerror=alert(1)>";

        Message message = send("Hi {{name}}", Map.of("name", name, "link", "https://app.example.test/x"));
        Document body = Jsoup.parse(message.getBody().getContent());

        assertThat(body.select("script, img")).isEmpty();
        assertThat(body.select("a")).hasSize(1); // only the template's own anchor
        assertThat(body.selectFirst("a").attr("href")).isEqualTo("https://app.example.test/x");
        assertThat(body.select("p").first().text()).isEqualTo("Hello " + name + ",");
    }

    @Test
    void variableCannotBreakOutOfTheQuotedHrefAttribute() {
        String link = "https://app.example.test/x\" onclick=\"alert(1)";

        Document body = Jsoup.parse(send("s", Map.of("name", "Jane", "link", link)).getBody().getContent());

        assertThat(body.selectFirst("a").attributes().size()).isEqualTo(1);
        assertThat(body.selectFirst("a").attr("href")).isEqualTo(link);
    }

    @Test
    void ordinaryValuesAndTemplateMarkupAreDeliveredUnchanged() {
        String html = send("s", Map.of("name", "Jane O'Neil محمد", "link", "https://app.example.test/x?a=1&b=2"))
                .getBody().getContent();
        Document body = Jsoup.parse(html);

        assertThat(body.select("p").first().text()).isEqualTo("Hello Jane O'Neil محمد,");
        assertThat(html).contains("محمد");
        assertThat(body.selectFirst("a").attr("href")).isEqualTo("https://app.example.test/x?a=1&b=2");
    }

    @Test
    void subjectStaysPlainText() {
        assertThat(send("Hi {{name}}", Map.of("name", "A & B <x>", "link", "l")).getSubject())
                .isEqualTo("Hi A & B <x>");
    }

    private Message send(String subject, Map<String, Object> variables) {
        EmailTemplate template = mock(EmailTemplate.class);
        when(template.getSubject()).thenReturn(subject);
        when(template.getBody()).thenReturn(BODY);
        when(templates.findByName("t")).thenReturn(Optional.of(template));
        ReflectionTestUtils.setField(service, "defaultSenderEmail", "default@example.com");
        ReflectionTestUtils.setField(service, "defaultBounceEmail", "bounce@example.com");

        service.sendEmailFromTemplate(new SendEmailRequest("to@example.com", "t", variables, null, null, null));

        ArgumentCaptor<SendMailPostRequestBody> sent = ArgumentCaptor.forClass(SendMailPostRequestBody.class);
        verify(graph.users().byUserId("default@example.com").sendMail()).post(sent.capture());
        return sent.getValue().getMessage();
    }
}
