package com.almanara.edms.support;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Full-stack test against a real PostgreSQL: real Flyway migrations, real HTTP, real JWT login.
 *
 * <p>Runs only when {@code EDMS_TEST_JDBC_URL} points at a <b>throwaway</b> database (the same
 * variables the numbering PostgreSQL tests use); otherwise every subclass is skipped. The schema
 * is created and migrated from scratch on first use, so never point this at a database you care
 * about. Redis and RabbitMQ are not exercised, and RabbitMQ listeners are disabled.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "spring.rabbitmq.listener.direct.auto-startup=false",
        "spring.flyway.clean-disabled=false",
        "logging.level.org.hibernate.SQL=WARN",
        "logging.level.org.hibernate.type.descriptor.sql.BasicBinder=WARN",
        "spring.jpa.show-sql=false",
        "app.numbering.time-zone=UTC",
        "app.file-storage.provider=local",
        "app.file-storage.local-root=target/it-storage",
        "GRAPH_TENANT_ID=", "GRAPH_CLIENT_ID=", "GRAPH_CLIENT_SECRET=", "GRAPH_SENDER_EMAIL=",
        "app.jwt.secret=integration-test-secret-integration-test-secret-integration-test-secret-0123456789"
})
@ActiveProfiles("dev")
@Import(EdmsApiIntegrationTest.ClockConfiguration.class)
public abstract class EdmsApiIntegrationTest {

    private static final String URL = System.getenv("EDMS_TEST_JDBC_URL");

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
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        if (URL == null || URL.isBlank()) {
            return;
        }
        registry.add("spring.datasource.url", () -> URL.contains("?") ? URL : URL + "?currentSchema=edms");
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("EDMS_TEST_JDBC_USER", "postgres"));
        registry.add("spring.datasource.password",
                () -> System.getenv().getOrDefault("EDMS_TEST_JDBC_PASSWORD", "postgres"));
        // The dev stack runs with ddl-auto=none too: a fresh migration fails Hibernate validation
        // (password_reset_tokens has no created_by column), a pre-existing entity/schema drift.
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    }

    @BeforeAll
    static void requireDatabase() {
        assumeTrue(URL != null && !URL.isBlank(), "Set EDMS_TEST_JDBC_URL to run API integration tests");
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
            jdbc.update("insert into edms.user_roles(user_id, role_id) select ?, id from edms.roles where name = 'ADMINISTRATOR'",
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
        String boundary = "----edms" + UUID.randomUUID();
        var out = new java.io.ByteArrayOutputStream();
        for (var field : fields.entrySet()) {
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field.getKey()
                    + "\"\r\n\r\n" + field.getValue() + "\r\n").getBytes());
        }
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes());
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
