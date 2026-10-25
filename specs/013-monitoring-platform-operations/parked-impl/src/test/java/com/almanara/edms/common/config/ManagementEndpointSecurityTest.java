package com.almanara.edms.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.actuate.autoconfigure.endpoint.EndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.endpoint.jackson.JacksonEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.endpoint.web.WebEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.env.EnvironmentEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.info.InfoContributorAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.info.InfoEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.web.server.ManagementContextAutoConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.availability.ApplicationAvailabilityAutoConfiguration;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.autoconfigure.info.ProjectInfoAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.health.autoconfigure.actuate.endpoint.AvailabilityProbesAutoConfiguration;
import org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointAutoConfiguration;
import org.springframework.boot.health.autoconfigure.application.AvailabilityHealthContributorAutoConfiguration;
import org.springframework.boot.health.autoconfigure.contributor.HealthContributorAutoConfiguration;
import org.springframework.boot.health.autoconfigure.registry.HealthContributorRegistryAutoConfiguration;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsEndpointAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.prometheus.PrometheusMetricsExportAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.jvm.JvmMetricsAutoConfiguration;
import org.springframework.boot.micrometer.observation.autoconfigure.ObservationAutoConfiguration;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.servlet.autoconfigure.actuate.web.ServletManagementContextAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.actuate.web.server.TomcatServletManagementContextAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcObservationAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.actuate.endpoint.web.WebMvcHealthEndpointExtensionAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;

import com.almanara.edms.common.outbox.repository.OutboxRepository;
import com.almanara.edms.common.outbox.service.OutboxMessagePublisher;
import com.almanara.edms.common.outbox.service.OutboxMetrics;
import com.almanara.edms.document.engine.messaging.DocumentGenerationConsumer;
import com.almanara.edms.document.engine.messaging.DocumentGenerationDlqListener;
import com.almanara.edms.document.engine.service.DocumentEngineService;
import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.email.delivery.EmailDeliveryFailureRecoverer;
import com.almanara.edms.email.delivery.EmailDeliveryStore;
import com.almanara.edms.email.delivery.EmailDeliveryWorker;
import com.almanara.edms.email.delivery.EmailSender;
import com.almanara.edms.security.entity.Permission;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.security.jwt.AuthenticationUnavailableEntryPoint;
import com.almanara.edms.security.jwt.JwtAuthenticationFilter;
import com.almanara.edms.security.jwt.JwtService;
import com.almanara.edms.security.principal.AppUserPrincipal;
import com.almanara.edms.security.service.CustomUserDetailsService;
import com.almanara.edms.security.service.TokenBlacklistService;

import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.json.JsonMapper;

/**
 * Performance tracking on real Tomcat servers: the shipped application.properties, the real SecurityConfig and a real
 * Boot management child context on its own port, with the database, Redis and RabbitMQ replaced by switchable health
 * indicators and the real metric producers built on mocks. Ports are random; everything else is the shipped setting.
 * <ul>
 * <li>Boot runs the same springSecurityFilterChain on the management port; the management chain is selected by the
 * connection's local port and opens only health, its two groups, prometheus and info.</li>
 * <li>The application port keeps its rules and no longer serves actuator.</li>
 * <li>Liveness ignores the datastores; readiness follows the database and Redis but not RabbitMQ.</li>
 * </ul>
 */
class ManagementEndpointSecurityTest {

    private static final Pattern UUID_PATTERN = Pattern
            .compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** A datastore health check the test turns DOWN and UP. */
    static class SwitchableHealth implements HealthIndicator {
        volatile boolean up = true;

        @Override
        public Health health() {
            return up ? Health.up().build() : Health.down().withDetail("secret", "jdbc:postgresql://db").build();
        }
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({ PropertyPlaceholderAutoConfiguration.class,
            ApplicationAvailabilityAutoConfiguration.class, TomcatServletWebServerAutoConfiguration.class,
            DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class,
            HttpMessageConvertersAutoConfiguration.class, SecurityAutoConfiguration.class,
            ServletWebSecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class,
            EndpointAutoConfiguration.class, WebEndpointAutoConfiguration.class,
            JacksonEndpointAutoConfiguration.class, ManagementContextAutoConfiguration.class,
            ServletManagementContextAutoConfiguration.class, TomcatServletManagementContextAutoConfiguration.class,
            HealthContributorAutoConfiguration.class, HealthContributorRegistryAutoConfiguration.class,
            HealthEndpointAutoConfiguration.class, WebMvcHealthEndpointExtensionAutoConfiguration.class,
            AvailabilityHealthContributorAutoConfiguration.class, AvailabilityProbesAutoConfiguration.class,
            InfoEndpointAutoConfiguration.class, InfoContributorAutoConfiguration.class,
            ProjectInfoAutoConfiguration.class, EnvironmentEndpointAutoConfiguration.class,
            ObservationAutoConfiguration.class, WebMvcObservationAutoConfiguration.class,
            MetricsAutoConfiguration.class, CompositeMeterRegistryAutoConfiguration.class,
            MetricsEndpointAutoConfiguration.class, JvmMetricsAutoConfiguration.class,
            PrometheusMetricsExportAutoConfiguration.class })
    @Import({ SecurityConfig.class, AuthenticationUnavailableEntryPoint.class })
    static class TestApplication {

        @Bean
        JwtService jwtService() {
            return new JwtService("0123456789abcdef0123456789abcdef-test-secret", "almanara-edms", 15, 30);
        }

        @Bean
        TokenBlacklistService tokenBlacklistService() {
            return mock(TokenBlacklistService.class);
        }

        @Bean
        CustomUserDetailsService customUserDetailsService() {
            return mock(CustomUserDetailsService.class);
        }

        @Bean
        JwtAuthenticationFilter jwtAuthenticationFilter(JwtService jwt, CustomUserDetailsService users,
                TokenBlacklistService blacklist) {
            return new JwtAuthenticationFilter(jwt, users, blacklist);
        }

        @Bean
        SwitchableHealth dbHealthIndicator() {
            return new SwitchableHealth();
        }

        @Bean
        SwitchableHealth redisHealthIndicator() {
            return new SwitchableHealth();
        }

        @Bean
        SwitchableHealth rabbitHealthIndicator() {
            return new SwitchableHealth();
        }

        @Bean
        OutboxMetrics outboxMetrics(MeterRegistry registry) {
            return new OutboxMetrics(mock(OutboxRepository.class), registry);
        }

        @Bean
        OutboxMessagePublisher outboxMessagePublisher(MeterRegistry registry) {
            return new OutboxMessagePublisher(mock(OutboxRepository.class), mock(RabbitTemplate.class),
                    JsonMapper.builder().build(), mock(GeneratedDocumentService.class),
                    mock(PlatformTransactionManager.class), 5000, 1, 1, registry);
        }

        @Bean
        DocumentGenerationConsumer documentGenerationConsumer(MeterRegistry registry) {
            return new DocumentGenerationConsumer(mock(DocumentEngineService.class),
                    mock(GeneratedDocumentService.class), registry);
        }

        @Bean
        DocumentGenerationDlqListener documentGenerationDlqListener(MeterRegistry registry) {
            return new DocumentGenerationDlqListener(mock(OutboxRepository.class), registry);
        }

        @Bean
        @SuppressWarnings("unchecked")
        EmailDeliveryWorker emailDeliveryWorker(MeterRegistry registry) {
            return new EmailDeliveryWorker(mock(ObjectProvider.class), mock(EmailSender.class), registry);
        }

        @Bean
        @SuppressWarnings("unchecked")
        EmailDeliveryFailureRecoverer emailDeliveryFailureRecoverer(MeterRegistry registry) {
            ObjectProvider<EmailDeliveryStore> stores = mock(ObjectProvider.class);
            return new EmailDeliveryFailureRecoverer(mock(RabbitTemplate.class), stores, registry);
        }
    }

    private static ConfigurableApplicationContext context;
    private static int appPort;
    private static int managementPort;
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @BeforeAll
    static void start() {
        // Command-line arguments outrank application.properties; only the ports change (random, loopback app port).
        context = new SpringApplicationBuilder(TestApplication.class)
                .web(WebApplicationType.SERVLET)
                .run("--server.port=0", "--server.address=127.0.0.1", "--management.server.port=0",
                        "--spring.main.banner-mode=off");
        appPort = Integer.parseInt(context.getEnvironment().getRequiredProperty("local.server.port"));
        managementPort = Integer.parseInt(context.getEnvironment().getRequiredProperty("local.management.port"));
    }

    @AfterAll
    static void stop() {
        if (context != null) {
            context.close();
        }
    }

    @AfterEach
    void allHealthy() {
        context.getBeansOfType(SwitchableHealth.class).values().forEach(health -> health.up = true);
    }

    // ---------------------------------------------------------------- the management port

    @Test
    void theManagementPortIsSeparateAndBoundToTheShippedLoopbackAddress() {
        assertThat(managementPort).isPositive().isNotEqualTo(appPort);
        assertThat(context.getEnvironment().getProperty("management.server.address")).isEqualTo("127.0.0.1");
    }

    @Test
    void theManagementPortIsNotReachableOnANonLoopbackAddress() throws IOException {
        // Positive control: a listener on all interfaces must be reachable on the address first, so a refusal below
        // means "bound to loopback", not "firewall or dead adapter".
        Optional<InetAddress> external;
        try (ServerSocket control = new ServerSocket(0, 50, null)) {
            external = Collections.list(NetworkInterface.getNetworkInterfaces()).stream()
                    .filter(nic -> {
                        try {
                            return nic.isUp() && !nic.isLoopback();
                        } catch (IOException e) {
                            return false;
                        }
                    })
                    .flatMap(nic -> Collections.list(nic.getInetAddresses()).stream())
                    .filter(address -> address instanceof Inet4Address && !address.isLoopbackAddress())
                    .filter(address -> reachable(address, control.getLocalPort()))
                    .findFirst();
        }
        assumeTrue(external.isPresent(), "no non-loopback IPv4 address that accepts local connections");

        // Windows retries a refused connect for about two seconds before reporting it, hence the long timeout
        assertThatThrownBy(() -> {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(external.get(), managementPort), 10000);
            }
        }).isInstanceOf(ConnectException.class);
    }

    private static boolean reachable(InetAddress address, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), 1000);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Test
    void prometheusIsAnonymousOnTheManagementPortAndCarriesTheAgreedSeriesAndTag() throws Exception {
        get(appPort, "/api/v1/countries", null); // one application request, so http_server_requests exists

        HttpResponse<String> res = get(managementPort, "/actuator/prometheus", null);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("Content-Type")).hasValueSatisfying(type -> assertThat(type)
                .startsWith("text/plain"));
        String body = res.body();
        assertSeries(body, "jvm_memory_used_bytes");
        assertSeries(body, "http_server_requests_seconds_count");
        assertSeries(body, "edms_outbox_pending");
        assertSeries(body, "edms_outbox_pending_oldest_age_seconds");
        for (String path : new String[] { "fast", "poller" }) {
            for (String type : new String[] { "DOCUMENT_GENERATION", "EMAIL", "OTHER" }) {
                for (String result : new String[] { "sent", "failed" }) {
                    assertSeries(body, "edms_outbox_publish_total", "path=\"" + path + "\"",
                            "type=\"" + type + "\"", "result=\"" + result + "\"");
                }
            }
        }
        for (String result : new String[] { "succeeded", "failed", "superseded", "skipped", "error" }) {
            assertSeries(body, "edms_document_generation_seconds_count", "result=\"" + result + "\"");
            assertSeries(body, "edms_document_generation_seconds_sum", "result=\"" + result + "\"");
        }
        for (String result : new String[] { "sent", "failed", "retry", "skipped", "invalid", "dead_lettered" }) {
            assertSeries(body, "edms_email_delivery_total", "result=\"" + result + "\"");
        }
        assertSeries(body, "edms_document_dlq_received_total");
        assertThat(body.lines().filter(line -> line.startsWith("edms_")))
                .noneMatch(line -> UUID_PATTERN.matcher(line).find());
        // the HTTP latency histogram is opt-in and off by default
        assertThat(body).doesNotContain("http_server_requests_seconds_bucket");
    }

    @Test
    void anonymousHealthShowsTheStatusOnlyWithoutComponentsOrDetails() throws Exception {
        context.getBean("rabbitHealthIndicator", SwitchableHealth.class).up = false; // has a "secret" detail

        for (String path : new String[] { "/actuator/health", "/actuator/health/liveness",
                "/actuator/health/readiness" }) {
            String body = get(managementPort, path, null).body();
            assertThat(body).as(path).contains("\"status\"").doesNotContain("components").doesNotContain("details")
                    .doesNotContain("secret").doesNotContain("jdbc");
        }
    }

    @Test
    void livenessStaysUpWhenTheDatabaseRedisAndRabbitMqAreDown() throws Exception {
        context.getBeansOfType(SwitchableHealth.class).values().forEach(health -> health.up = false);

        HttpResponse<String> res = get(managementPort, "/actuator/health/liveness", null);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.body()).contains("\"status\":\"UP\"");
    }

    @Test
    void readinessIsUpWhenEverythingIsUp() throws Exception {
        HttpResponse<String> res = get(managementPort, "/actuator/health/readiness", null);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.body()).contains("\"status\":\"UP\"");
    }

    @ParameterizedTest
    @ValueSource(strings = { "dbHealthIndicator", "redisHealthIndicator" })
    void readinessIsDownWhenTheDatabaseOrRedisIsDown(String indicator) throws Exception {
        context.getBean(indicator, SwitchableHealth.class).up = false;

        HttpResponse<String> res = get(managementPort, "/actuator/health/readiness", null);

        assertThat(res.statusCode()).isEqualTo(503);
        assertThat(res.body()).contains("\"status\":\"DOWN\"");
    }

    @Test
    void readinessIgnoresRabbitMqBecauseTheOutboxHoldsMessages() throws Exception {
        context.getBean("rabbitHealthIndicator", SwitchableHealth.class).up = false;

        assertThat(get(managementPort, "/actuator/health/readiness", null).statusCode()).isEqualTo(200);
    }

    @Test
    void infoIsAnonymousOnTheManagementPortAndShowsTheBuild() throws Exception {
        HttpResponse<String> res = get(managementPort, "/actuator/info", null);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.body()).contains("\"build\"").contains("almanara-edms");
    }

    @ParameterizedTest
    @ValueSource(strings = { "/actuator", "/actuator/env", "/actuator/metrics", "/actuator/beans",
            "/actuator/heapdump", "/actuator/threaddump", "/actuator/loggers", "/actuator/configprops",
            "/actuator/health/db", "/actuator/health/readiness/db", "/api/v1/countries", "/" })
    void everyOtherPathOnTheManagementPortIsDenied(String path) throws Exception {
        HttpResponse<String> res = get(managementPort, path, null);

        assertThat(res.statusCode()).as(path).isEqualTo(403);
        assertThat(res.body()).as(path).doesNotContain("_links").doesNotContain("\"status\"");
    }

    @Test
    void aMetricsTokenDoesNotOpenAnyOtherManagementPath() throws Exception {
        String token = tokenFor("SYSTEM_METRICS_READ");

        assertThat(get(managementPort, "/actuator/env", token).statusCode()).isEqualTo(403);
        assertThat(get(managementPort, "/actuator", token).statusCode()).isEqualTo(403);
    }

    // ---------------------------------------------------------------- the application port

    @Test
    void theApplicationPortKeepsItsRulesForActuatorPaths() throws Exception {
        assertThat(get(appPort, "/actuator/prometheus", null).statusCode()).isEqualTo(401);
        assertThat(get(appPort, "/actuator/info", null).statusCode()).isEqualTo(401);
        assertThat(get(appPort, "/actuator/prometheus", tokenFor("CUSTOMER_READ")).statusCode()).isEqualTo(403);
    }

    @Test
    void theApplicationPortNoLongerServesActuator() throws Exception {
        String token = tokenFor("SYSTEM_METRICS_READ");

        HttpResponse<String> prometheus = get(appPort, "/actuator/prometheus", token);
        assertThat(prometheus.statusCode()).isEqualTo(404);
        assertThat(prometheus.body()).doesNotContain("jvm_");
        assertThat(get(appPort, "/actuator/health", null).statusCode()).isEqualTo(404);
        assertThat(get(appPort, "/actuator/health/liveness", token).statusCode()).isEqualTo(404);
    }

    @Test
    void aHostHeaderNamingTheManagementPortDoesNotSelectTheManagementChain() throws IOException {
        // the chain follows the socket's local port; a forged Host header on the application port changes nothing
        try (Socket socket = new Socket("127.0.0.1", appPort)) {
            OutputStream out = socket.getOutputStream();
            out.write(("GET /actuator/prometheus HTTP/1.1\r\nHost: 127.0.0.1:" + managementPort
                    + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = socket.getInputStream();
            String response = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
            assertThat(response).startsWith("HTTP/1.1 401");
        }
    }

    // ---------------------------------------------------------------- helpers

    private static HttpResponse<String> get(int port, String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET();
        if (token != null) {
            request.header("Authorization", token);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** One exposition line of {@code name} that carries the application tag and every given label. */
    private static void assertSeries(String body, String name, String... labels) {
        assertThat(body.lines().filter(line -> line.startsWith(name + "{")))
                .as(name + " " + Arrays.toString(labels))
                .anyMatch(line -> line.contains("application=\"almanara-edms\"")
                        && Arrays.stream(labels).allMatch(line::contains));
    }

    private static String tokenFor(String... permissions) {
        Role role = new Role();
        role.setName("TEST_ROLE");
        for (String name : permissions) {
            Permission permission = new Permission();
            permission.setName(name);
            role.getPermissions().add(permission);
        }
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setUsername("user-" + user.getId());
        user.setRoles(Set.of(role));
        AppUserPrincipal principal = AppUserPrincipal.from(user);
        when(context.getBean(CustomUserDetailsService.class).loadUserById(user.getId())).thenReturn(principal);
        return "Bearer " + context.getBean(JwtService.class).generateAccessToken(principal);
    }
}
