package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.almanara.edms.support.LoopbackContainers;
import com.almanara.edms.support.V1ChainPostgres;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Spec 015 D15-21: the real create-to-download path over HTTP. The whole application runs on a random port against
 * disposable, loopback-bound PostgreSQL 16 (migrated through V34), RabbitMQ and Redis containers and the local file
 * storage provider. Every call goes through the real security chain with a JWT from {@code /auth/login}; the
 * identities, roles, document type and template are created through the API. Generation runs asynchronously through
 * the outbox, RabbitMQ and {@code DocumentGenerationConsumer}, as in production. Local storage, not R2: this does not
 * verify R2 (U4). Skipped (not passed) without Docker. The context is closed after the class, before the containers
 * stop, so its RabbitMQ listeners do not keep reconnecting to a stopped broker for the rest of the run.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GenerateToDownloadE2ePostgresTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = V1ChainPostgres.container();

    @Container
    private static final GenericContainer<?> RABBIT = LoopbackContainers.bind(new GenericContainer<>("rabbitmq:3.13-alpine"))
            .withEnv("RABBITMQ_DEFAULT_USER", "e2e")
            .withEnv("RABBITMQ_DEFAULT_PASS", "e2e-rabbit-password")
            .withExposedPorts(5672)
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

    @Container
    private static final GenericContainer<?> REDIS = LoopbackContainers.bind(new GenericContainer<>("redis:7-alpine"))
            .withExposedPorts(6379);

    private static final Path STORAGE_ROOT = createStorageRoot();

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String CODE = "E2EGEN";
    /** DASHED, NEVER, padding 5 on a fresh database: the first number does not depend on the clock. */
    private static final String FIRST_NUMBER = CODE + "-00001";
    private static final String PASSWORD = "E2e-Passw0rd!";
    private static final String CUSTOMER = "E2E Customer Ltd";
    /**
     * Upper bound for one asynchronous generation. Normally the outbox publishes right after the commit; if that
     * fast path is missed, the 5 s scheduled relay (OutboxMessagePublisher) picks the message up, after a publisher
     * confirm wait of at most 5 s (app.outbox.confirm-timeout-ms). Rendering a one-cell workbook takes well under
     * a second; 60 s leaves room for a slow first run without hiding a stuck generation.
     */
    private static final Duration GENERATION_TIMEOUT = Duration.ofSeconds(60);
    /** Bounds every HTTP call, so a hung request fails the test instead of blocking the fork. */
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        for (String property : V1ChainPostgres.properties(POSTGRES)) {
            int eq = property.indexOf('=');
            registry.add(property.substring(0, eq), () -> property.substring(eq + 1));
        }
        registry.add("spring.data.redis.host", () -> "127.0.0.1");
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.rabbitmq.host", () -> "127.0.0.1");
        registry.add("spring.rabbitmq.port", () -> RABBIT.getMappedPort(5672));
        registry.add("spring.rabbitmq.username", () -> "e2e");
        registry.add("spring.rabbitmq.password", () -> "e2e-rabbit-password");
        registry.add("app.file-storage.provider", () -> "local");
        registry.add("app.file-storage.local-root", STORAGE_ROOT::toString);
        registry.add("app.jwt.secret", () -> "e2e-test-secret-e2e-test-secret-e2e-test-secret-e2e-test-0123456789");
        // the fixture bootstraps its administrator through POST /auth/register, which is off by default
        registry.add("app.security.registration.enabled", () -> "true");
        // GraphConfig has no defaults; dummy, non-secret values (no e-mail is sent in this test)
        registry.add("microsoft.graph.tenant-id", () -> "00000000-0000-0000-0000-000000000000");
        registry.add("microsoft.graph.client-id", () -> "00000000-0000-0000-0000-000000000000");
        registry.add("microsoft.graph.client-secret", () -> "e2e-not-a-secret");
        registry.add("microsoft.graph.sender-email", () -> "e2e@example.invalid");
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    /** Set up once for the class (the Spring context and the containers are shared by every test in the class). */
    private static Fixture fixture;
    /** A failed setup is reported as such by every test, never retried against a half-built database. */
    private static Exception fixtureFailure;

    /** {@code typeId} serves only the create-to-download test, so its first number is E2EGEN-00001 in any order. */
    private record Fixture(String adminToken, String noGenerateToken, String noDownloadToken, UUID typeId,
            UUID securityTypeId, UUID customerId) {
    }

    @BeforeEach
    void setUpOnce() throws Exception {
        if (fixtureFailure != null) {
            throw new IllegalStateException("fixture setup failed earlier in this class", fixtureFailure);
        }
        if (fixture == null) {
            try {
                fixture = createFixture();
            } catch (Exception | AssertionError e) {
                fixtureFailure = e instanceof Exception ex ? ex : new IllegalStateException(e);
                throw e;
            }
        }
    }

    @AfterAll
    static void deleteStorage() throws IOException {
        fixture = null;
        fixtureFailure = null;
        try (Stream<Path> paths = Files.walk(STORAGE_ROOT)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    @Test
    void generateAllocatesTheNumberAndTheDownloadServesTheStoredFileUnderIt() throws Exception {
        Response accepted = send("POST", "/documents/generate", fixture.adminToken(),
                generateRequest(fixture.typeId())).expect(202);
        JsonNode document = accepted.body().get("document");
        UUID id = UUID.fromString(document.get("id").asString());
        assertThat(document.get("documentNumber").asString()).isEqualTo(FIRST_NUMBER);

        JsonNode completed = awaitCompleted(id, fixture.adminToken());
        assertThat(completed.get("documentNumber").asString()).isEqualTo(FIRST_NUMBER);
        assertThat(completed.get("fileName").asString()).isEqualTo(FIRST_NUMBER + ".xlsx");
        assertThat(completed.get("downloadFileName").asString()).isEqualTo(FIRST_NUMBER + ".xlsx");

        Map<String, Object> row = jdbc.queryForMap("""
                select document_number, file_name, storage_key, mime_type, file_size, status
                from edms.generated_documents where id = ?""", id);
        assertThat(row.get("document_number")).isEqualTo(FIRST_NUMBER);
        assertThat(row.get("file_name")).isEqualTo(FIRST_NUMBER + ".xlsx");
        assertThat(row.get("status")).isEqualTo("COMPLETED");
        assertThat(row.get("mime_type")).isEqualTo(XLSX);
        String storageKey = (String) row.get("storage_key");
        assertThat(storageKey).startsWith("generated/excel/").endsWith(".xlsx");
        byte[] stored = Files.readAllBytes(STORAGE_ROOT.resolve(storageKey));
        assertThat(((Number) row.get("file_size")).longValue()).isEqualTo(stored.length);

        HttpResponse<byte[]> download = getBytes("/documents/" + id + "/download", fixture.adminToken());
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.headers().firstValue("Content-Disposition"))
                .hasValue("attachment; filename=\"" + FIRST_NUMBER + ".xlsx\"");
        assertThat(download.headers().firstValue("Content-Type")).hasValue(XLSX);
        assertThat(download.body()).isEqualTo(stored);
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(download.body()))) {
            assertThat(workbook.getSheetAt(0).getRow(1).getCell(1).getStringCellValue())
                    .as("the {{document.number}} token is rendered with the allocated number")
                    .isEqualTo(FIRST_NUMBER);
            assertThat(workbook.getSheetAt(0).getRow(2).getCell(1).getStringCellValue())
                    .as("the selected customer is rendered").isEqualTo(CUSTOMER);
        }
    }

    @Test
    void generateAndDownloadRefuseMissingAuthenticationAndMissingAuthority() throws Exception {
        Map<String, Object> request = generateRequest(fixture.securityTypeId());
        UUID existing = UUID.fromString(send("POST", "/documents/generate", fixture.adminToken(), request)
                .expect(202).body().get("document").get("id").asString());
        awaitCompleted(existing, fixture.adminToken());
        int documentsBefore = documentCount();

        send("POST", "/documents/generate", null, request).expect(401);
        assertThat(getBytes("/documents/" + existing + "/download", null).statusCode()).isEqualTo(401);

        send("POST", "/documents/generate", fixture.noGenerateToken(), request).expect(403);
        assertThat(getBytes("/documents/" + existing + "/download", fixture.noDownloadToken()).statusCode())
                .isEqualTo(403);
        assertThat(documentCount()).as("a refused generate creates no document").isEqualTo(documentsBefore);

        // each identity is refused only for the authority it lacks
        assertThat(getBytes("/documents/" + existing + "/download", fixture.noGenerateToken()).statusCode())
                .isEqualTo(200);
        UUID allowed = UUID.fromString(send("POST", "/documents/generate", fixture.noDownloadToken(), request)
                .expect(202).body().get("document").get("id").asString());
        awaitCompleted(allowed, fixture.adminToken());
    }

    @Test
    void aGenerationTheConsumerRefusesIsMarkedFailedWithoutDeadLetteringAndCannotBeDownloaded() throws Exception {
        // a selected row that does not exist: accepted, then refused by the consumer when it resolves the data
        Map<String, Object> request = Map.of("documentTypeId", fixture.securityTypeId().toString(), "format", "EXCEL",
                "wantsPdf", false, "selections", List.of(Map.of("tableName", "customers",
                        "rowIds", List.of(UUID.randomUUID().toString()), "fieldNames", List.of("companyName"))));
        UUID id = UUID.fromString(send("POST", "/documents/generate", fixture.adminToken(), request)
                .expect(202).body().get("document").get("id").asString());

        awaitFailed(id, fixture.adminToken());
        Map<String, Object> row = jdbc.queryForMap(
                "select generation_error, file_size from edms.generated_documents where id = ?", id);
        assertThat((String) row.get("generation_error")).as("the consumer's permanent-failure branch")
                .contains("Selected rows are missing");
        assertThat(row.get("file_size")).isNull();
        assertThat(getBytes("/documents/" + id + "/download", fixture.adminToken()).statusCode()).isEqualTo(409);

        // The message went through the broker (outbox SENT). A retried-then-exhausted failure is dead-lettered before
        // the document is marked FAILED, and the DLQ listener then marks the outbox row FAILED within milliseconds;
        // the row staying SENT over a bounded window shows the permanent path acknowledged the message instead.
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!"SENT".equals(outboxStatus(id)) && System.nanoTime() - deadline < 0) {
            Thread.sleep(100);
        }
        assertThat(outboxStatus(id)).as("published through the broker").isEqualTo("SENT");
        long window = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (System.nanoTime() - window < 0) {
            assertThat(outboxStatus(id)).as("not dead-lettered").isEqualTo("SENT");
            Thread.sleep(250);
        }
    }

    private String outboxStatus(UUID documentId) {
        return jdbc.queryForObject("select status from edms.outbox_messages where aggregate_id = ?", String.class,
                documentId);
    }

    // ---------------------------------------------------------------- fixture, through the API only

    private Fixture createFixture() throws Exception {
        // the disposable database is exactly at V34 (no version 33, no ledger tables), like the other Spec 015 tests
        V1ChainPostgres.assertAtTarget(jdbc.getDataSource());
        // a fresh database has no administrator: the first registration bootstraps one (AuthService.register)
        send("POST", "/auth/register", null, Map.of("username", "e2e_admin", "email", "e2e_admin@example.invalid",
                "password", PASSWORD, "fullName", "E2E administrator")).expect(201);
        String admin = login("e2e_admin");

        // Both may read the selected customer data (DocumentDataAccess), so each lacks only the authority under test.
        Map<String, String> permissionIds = permissionIds(admin);
        UUID noGenerateRole = createRole(admin, "E2E_NO_GENERATE", permissionIds, "DOCUMENT_READ", "CUSTOMER_READ",
                "DOCUMENT_DOWNLOAD");
        UUID noDownloadRole = createRole(admin, "E2E_NO_DOWNLOAD", permissionIds, "DOCUMENT_READ", "CUSTOMER_READ",
                "DOCUMENT_GENERATE");
        createUser(admin, "e2e_no_generate", noGenerateRole);
        createUser(admin, "e2e_no_download", noDownloadRole);

        UUID typeId = publishedType(admin, CODE);
        UUID securityTypeId = publishedType(admin, "E2ESEC");
        // a generate request must select data (a request without selections is refused with 400); the selected customer
        // row is what the template renders
        UUID customerId = UUID.fromString(send("POST", "/customers", admin, Map.of("companyName", CUSTOMER))
                .expect(201).body().get("id").asString());

        return new Fixture(admin, login("e2e_no_generate"), login("e2e_no_download"), typeId, securityTypeId,
                customerId);
    }

    private Map<String, String> permissionIds(String admin) throws Exception {
        Map<String, String> ids = new HashMap<>();
        for (int page = 0; ; page++) {
            JsonNode body = send("GET", "/permissions?size=100&page=" + page, admin, null).expect(200).body();
            body.get("content").forEach(p -> ids.put(p.get("name").asString(), p.get("id").asString()));
            if (body.get("last").asBoolean()) {
                return ids;
            }
        }
    }

    /** A role with exactly {@code names}; the response must show them, so the missing authority is a fact. */
    private UUID createRole(String admin, String name, Map<String, String> permissionIds, String... names)
            throws Exception {
        List<String> ids = new ArrayList<>();
        for (String permission : names) {
            assertThat(permissionIds).as("seeded permission " + permission).containsKey(permission);
            ids.add(permissionIds.get(permission));
        }
        JsonNode role = send("POST", "/roles", admin, Map.of("name", name, "permissionIds", ids)).expect(201).body();
        Set<String> granted = new HashSet<>();
        role.get("permissions").forEach(p -> granted.add(p.get("name").asString()));
        assertThat(granted).as("permissions of role " + name).containsExactlyInAnyOrder(names);
        return UUID.fromString(role.get("id").asString());
    }

    private void createUser(String admin, String username, UUID roleId) throws Exception {
        send("POST", "/users", admin, Map.of("username", username, "email", username + "@example.invalid",
                "password", PASSWORD, "fullName", username, "roleIds", List.of(roleId.toString()))).expect(201);
    }

    /**
     * A DASHED/NEVER/5 document type and its uploaded Excel template (a document-number and a customer token), mapped
     * and published through the API.
     */
    private UUID publishedType(String admin, String code) throws Exception {
        Map<String, Object> type = new HashMap<>(Map.of("code", code, "name", code + " generate-to-download",
                "numberingPrefix", code, "numberingFormat", "DASHED", "resetPolicy", "NEVER",
                "numberingPadding", 5));
        UUID typeId = UUID.fromString(send("POST", "/document-types", admin, type).expect(201).body().get("id")
                .asString());
        JsonNode analysis = postMultipart("/template-mapper/upload-and-analyze", admin,
                Map.of("documentTypeId", typeId.toString(), "name", code + " template", "format", "EXCEL"),
                "e2e.xlsx", workbook()).expect(200).body();
        Map<String, Object> mapping = Map.of("fileId", analysis.get("fileId").asString(), "type", "EXCEL",
                "name", code + " template", "documentTypeId", typeId.toString(), "format", "EXCEL",
                "mappings", Map.of(), "locationMap", Map.of());
        JsonNode created = send("POST", "/template-mapper/create-from-mapping", admin, mapping).expect(200).body();
        String versionId = created.get("version").get("id").asString();
        send("PATCH", "/template-versions/" + versionId + "/publish", admin, null).expect(200);
        return typeId;
    }

    private static byte[] workbook() throws IOException {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("Document");
            sheet.createRow(0).createCell(0).setCellValue("E2E DOCUMENT");
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("NUMBER");
            row.createCell(1).setCellValue("{{document.number}}");
            var customer = sheet.createRow(2);
            customer.createCell(0).setCellValue("CUSTOMER");
            customer.createCell(1).setCellValue("{{customers.companyName}}");
            wb.write(out);
            return out.toByteArray();
        }
    }

    private Map<String, Object> generateRequest(UUID typeId) {
        return Map.of("documentTypeId", typeId.toString(), "format", "EXCEL", "wantsPdf", false,
                "selections", List.of(Map.of("tableName", "customers",
                        "rowIds", List.of(fixture.customerId().toString()), "fieldNames", List.of("companyName"))));
    }

    /** Polls the document until COMPLETED; FAILED or the timeout fails with the stored generation error. */
    private JsonNode awaitCompleted(UUID id, String token) throws Exception {
        long deadline = System.nanoTime() + GENERATION_TIMEOUT.toNanos();
        JsonNode last = null;
        while (System.nanoTime() - deadline < 0) {
            last = send("GET", "/documents/" + id, token, null).expect(200).body();
            String status = last.get("status").asString();
            if ("COMPLETED".equals(status)) {
                return last;
            }
            if ("FAILED".equals(status)) {
                throw new AssertionError("generation FAILED: " + generationError(id) + "; document " + last);
            }
            Thread.sleep(250);
        }
        throw new AssertionError("generation not COMPLETED within " + GENERATION_TIMEOUT + ": "
                + generationError(id) + "; last document " + last);
    }

    /** Polls the document until FAILED; COMPLETED or the timeout fails the test. */
    private void awaitFailed(UUID id, String token) throws Exception {
        long deadline = System.nanoTime() + GENERATION_TIMEOUT.toNanos();
        JsonNode last = null;
        while (System.nanoTime() - deadline < 0) {
            last = send("GET", "/documents/" + id, token, null).expect(200).body();
            String status = last.get("status").asString();
            if ("FAILED".equals(status)) {
                return;
            }
            if ("COMPLETED".equals(status)) {
                throw new AssertionError("generation unexpectedly COMPLETED: " + last);
            }
            Thread.sleep(250);
        }
        throw new AssertionError("generation not FAILED within " + GENERATION_TIMEOUT + "; last document " + last);
    }

    private String generationError(UUID id) {
        return jdbc.queryForObject("select coalesce(generation_status, '') || ' ' || coalesce(generation_error, '')"
                + " from edms.generated_documents where id = ?", String.class, id);
    }

    private int documentCount() {
        return jdbc.queryForObject("select count(*) from edms.generated_documents", Integer.class);
    }

    // ---------------------------------------------------------------- HTTP

    private String login(String username) throws Exception {
        return send("POST", "/auth/login", null, Map.of("username", username, "password", PASSWORD)).expect(200)
                .body().get("accessToken").asString();
    }

    private record Response(int status, JsonNode body) {
        /** Fails with the response body, which is what you need when a status is wrong. */
        Response expect(int expected) {
            if (status != expected) {
                throw new AssertionError("expected HTTP " + expected + " but got " + status + ": " + body);
            }
            return this;
        }
    }

    private Response send(String method, String path, String token, Object body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path)).timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/json");
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return toResponse(res);
    }

    private Response postMultipart(String path, String token, Map<String, String> fields, String fileName, byte[] file)
            throws Exception {
        String boundary = "----edms" + UUID.randomUUID();
        var out = new ByteArrayOutputStream();
        for (var field : fields.entrySet()) {
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field.getKey()
                    + "\"\r\n\r\n" + field.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(file);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(uri(path)).timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray())).build();
        HttpResponse<String> res = http.send(request, HttpResponse.BodyHandlers.ofString());
        return toResponse(res);
    }

    private Response toResponse(HttpResponse<String> res) {
        String body = res.body();
        return new Response(res.statusCode(), body == null || body.isBlank() ? null : json.readTree(body));
    }

    private HttpResponse<byte[]> getBytes(String path, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path)).timeout(REQUEST_TIMEOUT).GET();
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + "/api/v1" + path);
    }

    // ---------------------------------------------------------------- containers

    private static Path createStorageRoot() {
        try {
            return Files.createTempDirectory("edms-e2e-storage");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
