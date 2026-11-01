package com.almanara.edms.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.amqp.rabbit.config.RabbitListenerConfigUtils;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.lifecycle.Startables;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Full-stack test against a real PostgreSQL: real Flyway migrations, real HTTP, real JWT login.
 *
 * <p>Infrastructure is disposable and owned by the run: PostgreSQL 16 ({@link V1ChainPostgres}: datasource and Flyway
 * pinned to the container, which refuses the dev database), Redis and RabbitMQ, every port published on loopback only.
 * The containers start once per JVM and are shared by all subclasses, like the Spring context they back; Testcontainers
 * removes them when the JVM exits. RabbitMQ listener containers do not start ({@link ClockConfiguration}): the outbox
 * publishes to the broker, nothing consumes. Files go to a run-owned temporary directory deleted at JVM exit
 * ({@link RunOwnedTempDirectory}). Skipped (not passed) without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "logging.level.org.hibernate.SQL=WARN",
        "logging.level.org.hibernate.type.descriptor.sql.BasicBinder=WARN",
        "spring.jpa.show-sql=false",
        "app.file-storage.provider=local",
        "microsoft.graph.tenant-id=00000000-0000-0000-0000-000000000000",
        "microsoft.graph.client-id=00000000-0000-0000-0000-000000000000",
        "microsoft.graph.client-secret=it-not-a-secret",
        "microsoft.graph.sender-email=it@example.invalid",
        "app.jwt.secret=integration-test-secret-integration-test-secret-integration-test-secret-0123456789"
})
@Import(EdmsApiIntegrationTest.ClockConfiguration.class)
public abstract class EdmsApiIntegrationTest {

    private static final String RABBIT_USER = "it";
    private static final String RABBIT_PASSWORD = "it-rabbit-password";

    private static volatile PostgreSQLContainer<?> postgres;
    private static volatile GenericContainer<?> rabbit;
    private static volatile GenericContainer<?> redis;
    private static volatile Path storageRoot;

    protected static final String ADMIN_USER = "it_admin";
    protected static final String ADMIN_PASSWORD = "It-Admin-Passw0rd!";

    /** Controllable clock for numbering boundaries; replaces the production numbering clock. */
    public static final MutableClock CLOCK = new MutableClock(Instant.parse("2026-01-15T10:00:00Z"));

    @TestConfiguration
    static class ClockConfiguration {
        // A different bean name from production's, with @Primary, so it wins injection by type.
        @Bean("testNumberingClock")
        @Primary
        Clock testNumberingClock() {
            return CLOCK;
        }

        /**
         * No RabbitMQ consumer runs: the tests play the consumer's part themselves. Neither
         * {@code spring.rabbitmq.listener.*.auto-startup} (RabbitMQConfig builds every container factory by hand) nor a
         * factory's {@code autoStartup=false} is enough: when the test framework restarts this cached context after
         * another context ran, the registry starts every container regardless. So the registry never starts any.
         */
        @Bean
        static BeanFactoryPostProcessor rabbitListenersNeverStart() {
            return beanFactory -> ((AbstractBeanDefinition) beanFactory.getBeanDefinition(
                    RabbitListenerConfigUtils.RABBIT_LISTENER_ENDPOINT_REGISTRY_BEAN_NAME))
                    .setBeanClass(NonStartingListenerRegistry.class);
        }
    }

    /** Registers the application's listener containers (so they can be inspected) but never starts them. */
    public static class NonStartingListenerRegistry extends RabbitListenerEndpointRegistry {
        @Override
        public void start() {
            // intentionally empty: see ClockConfiguration#rabbitListenersNeverStart
        }
    }

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        startInfrastructure();
        // V1ChainPostgres also sets ddl-auto=none (the pre-existing entity/schema drift the dev stack shares). Its Flyway
        // target pin is dropped: the full-stack tests run on the newest migration chain, as the application does.
        for (String property : V1ChainPostgres.properties(postgres)) {
            int eq = property.indexOf('=');
            String name = property.substring(0, eq);
            if (!name.equals("spring.flyway.target")) {
                registry.add(name, () -> property.substring(eq + 1));
            }
        }
        registry.add("spring.data.redis.host", () -> "127.0.0.1");
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.rabbitmq.host", () -> "127.0.0.1");
        registry.add("spring.rabbitmq.port", () -> rabbit.getMappedPort(5672));
        registry.add("spring.rabbitmq.username", () -> RABBIT_USER);
        registry.add("spring.rabbitmq.password", () -> RABBIT_PASSWORD);
        registry.add("app.file-storage.local-root", storageRoot::toString);
    }

    /** Starts the shared containers once per JVM (only reached when Docker is available). */
    private static synchronized void startInfrastructure() {
        if (postgres != null) {
            return;
        }
        PostgreSQLContainer<?> db = V1ChainPostgres.container();
        GenericContainer<?> broker = LoopbackContainers.bind(new GenericContainer<>("rabbitmq:3.13-alpine"))
                .withEnv("RABBITMQ_DEFAULT_USER", RABBIT_USER)
                .withEnv("RABBITMQ_DEFAULT_PASS", RABBIT_PASSWORD)
                .withExposedPorts(5672)
                .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));
        GenericContainer<?> cache = LoopbackContainers.bind(new GenericContainer<>("redis:7-alpine")).withExposedPorts(6379);
        try {
            Startables.deepStart(db, broker, cache).join();
            // a fresh directory owned by this run, deleted at JVM exit whether the tests pass or fail
            storageRoot = RunOwnedTempDirectory.create("edms-it-storage").deleteOnExit().path();
        } catch (RuntimeException e) {
            // do not leave a half-started set running until the JVM exits
            db.stop();
            broker.stop();
            cache.stop();
            throw e;
        }
        rabbit = broker;
        redis = cache;
        postgres = db;
    }

    @LocalServerPort int port;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected PasswordEncoder passwordEncoder;
    protected final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newHttpClient();
    private String adminToken;

    @BeforeEach
    void loginAsAdmin() throws Exception {
        CLOCK.set(Instant.parse("2026-01-15T10:00:00Z"));
        if (adminToken != null) {
            return;
        }
        Integer existing = jdbc.queryForObject("select count(*) from edms.users where username = ?", Integer.class,
                ADMIN_USER);
        if (existing == null || existing == 0) {
            UUID userId = UUID.randomUUID();
            jdbc.update("insert into edms.users(id, username, email, password_hash, full_name) values (?,?,?,?,?)",
                    userId, ADMIN_USER, ADMIN_USER + "@example.invalid", passwordEncoder.encode(ADMIN_PASSWORD),
                    "Integration test admin");
            jdbc.update("insert into edms.user_roles(user_id, role_id) select ?, id from edms.roles where system_key = 'ADMINISTRATOR'",
                    userId);
        }
        adminToken = login(ADMIN_USER, ADMIN_PASSWORD);
    }

    protected String login(String username, String password) throws Exception {
        Response r = send("POST", "/auth/login", null, Map.of("username", username, "password", password));
        if (r.status != 200) {
            throw new IllegalStateException("login failed: " + r.status + " " + r.body);
        }
        return r.body.get("accessToken").asString();
    }

    public record Response(int status, JsonNode body) {
        /** Fails with the response body, which is what you need when a status is wrong. */
        public Response expect(int expected) {
            if (status != expected) {
                throw new AssertionError("expected HTTP " + expected + " but got " + status + ": " + body);
            }
            return this;
        }
    }

    protected Response send(String method, String path, String token, Object body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Content-Type", "application/json");
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode parsed = res.body() == null || res.body().isBlank() ? null : json.readTree(res.body());
        return new Response(res.statusCode(), parsed);
    }

    /** Multipart POST (file upload): text parts plus one file part named "file". */
    protected Response postMultipart(String path, Map<String, String> fields, String fileName, byte[] file) throws Exception {
        return postMultipart(path, fields, fileName, "application/octet-stream", file);
    }

    /** Multipart POST whose file part declares {@code contentType}. */
    protected Response postMultipart(String path, Map<String, String> fields, String fileName, String contentType,
            byte[] file) throws Exception {
        String boundary = "----edms" + UUID.randomUUID();
        var out = new java.io.ByteArrayOutputStream();
        for (var field : fields.entrySet()) {
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field.getKey()
                    + "\"\r\n\r\n" + field.getValue() + "\r\n").getBytes());
        }
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName
                + "\"\r\nContent-Type: " + contentType + "\r\n\r\n").getBytes());
        out.write(file);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes());
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("Authorization", "Bearer " + adminToken)
                .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray())).build();
        HttpResponse<String> res = http.send(request, HttpResponse.BodyHandlers.ofString());
        return new Response(res.statusCode(), res.body() == null || res.body().isBlank() ? null : json.readTree(res.body()));
    }

    /** GET returning raw bytes (downloads). */
    protected HttpResponse<byte[]> getBytes(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Authorization", "Bearer " + adminToken).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    protected Response get(String path) throws Exception { return send("GET", path, adminToken, null); }
    protected Response post(String path, Object body) throws Exception { return send("POST", path, adminToken, body); }
    protected Response put(String path, Object body) throws Exception { return send("PUT", path, adminToken, body); }
    protected Response patch(String path) throws Exception { return send("PATCH", path, adminToken, null); }
    protected Response delete(String path) throws Exception { return send("DELETE", path, adminToken, null); }

    /** Mutable clock so tests can cross year and month boundaries. */
    public static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant start) { this.now = start; }

        public void set(Instant instant) { this.now = instant; }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
