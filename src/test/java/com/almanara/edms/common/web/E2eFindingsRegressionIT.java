package com.almanara.edms.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.almanara.edms.support.EdmsApiIntegrationTest;

import tools.jackson.databind.JsonNode;

/**
 * Regression tests for the defects E2E-F1..F10 and F13 found by the Spec 011 Docker/Postman run (evidence.md EV-R19-10), over
 * real HTTP through the real security chain and servlet container: the error re-dispatch behind F1 (406) and F3 only
 * exists there, MockMvc never re-dispatches. F5 is covered for every mapper by EntityMapperNotNullUpdateGuardTest;
 * the two HTTP cases here show the end-to-end effect. F11/F12 are covered by TemplateVersionPublishFileCheckTest and
 * DocumentGenerationConsumerTest.
 */
class E2eFindingsRegressionIT extends EdmsApiIntegrationTest {

    @LocalServerPort
    int serverPort;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> raw(String method, String path, String token, Map<String, String> headers,
            String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + serverPort + path));
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        headers.forEach(b::header);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** One login per class: every login counts against the per-IP throttle window shared by all ITs. */
    private static String adminToken;

    private String admin() throws Exception {
        if (adminToken == null) {
            adminToken = login(ADMIN_USER, ADMIN_PASSWORD);
        }
        return adminToken;
    }

    /** A user with no role at all: authenticated, but holds no permission. */
    private String userWithoutPermissions() throws Exception {
        String username = "it_noperm_" + UUID.randomUUID().toString().substring(0, 8);
        String password = "It-NoPerm-Passw0rd!";
        jdbc.update("insert into edms.users(id, username, email, password_hash, full_name) values (?,?,?,?,?)",
                UUID.randomUUID(), username, username + "@example.invalid", passwordEncoder.encode(password),
                "No permissions");
        return login(username, password);
    }

    private JsonNode body(HttpResponse<String> res) {
        return json.readTree(res.body());
    }

    // ---------------------------------------------------------------- F1: framework client errors

    @Test
    void f1AnUnknownRouteIsA404() throws Exception {
        HttpResponse<String> res = raw("GET", "/api/v1/no-such-route", admin(), Map.of(), null);
        assertThat(res.statusCode()).isEqualTo(404);
        assertThat(body(res).get("message").asString()).isEqualTo("No endpoint matches the request");
    }

    @Test
    void f1AnUnsupportedMethodIsA405WithAllow() throws Exception {
        HttpResponse<String> res = raw("PATCH", "/api/v1/countries", admin(), Map.of(), null);
        assertThat(res.statusCode()).isEqualTo(405);
        assertThat(res.headers().firstValue("Allow").orElse("")).contains("GET").contains("POST");
    }

    @Test
    void f1AnUnsupportedContentTypeIsA415AndTheValueIsNotEchoed() throws Exception {
        HttpResponse<String> res = raw("POST", "/api/v1/countries", admin(),
                Map.of("Content-Type", "text/x-probe-value"), "x");
        assertThat(res.statusCode()).isEqualTo(415);
        assertThat(res.body()).doesNotContain("x-probe-value");
    }

    @Test
    void f1AMissingRequiredParameterIsA400() throws Exception {
        UUID shipment = createShipment();
        HttpResponse<String> res = raw("PATCH", "/api/v1/shipments/" + shipment + "/status", admin(), Map.of(), null);
        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(body(res).get("message").asString()).isEqualTo("Required parameter 'status' is missing");
    }

    @Test
    void f1AMissingMultipartPartIsA400() throws Exception {
        UUID shipment = createShipment();
        String boundary = "----edms" + UUID.randomUUID();
        String multipart = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"description\"\r\n\r\nd\r\n--"
                + boundary + "--\r\n";
        HttpResponse<String> res = raw("POST", "/api/v1/shipments/" + shipment + "/government-files", admin(),
                Map.of("Content-Type", "multipart/form-data; boundary=" + boundary), multipart);
        assertThat(res.statusCode()).isEqualTo(400);
        assertThat(body(res).get("message").asString()).isEqualTo("Required part 'file' is missing");
    }

    @Test
    void f1AnUnacceptableRepresentationIsA406NotA401() throws Exception {
        HttpResponse<String> res = raw("GET", "/api/v1/countries", admin(), Map.of("Accept", "application/xml"),
                null);
        assertThat(res.statusCode()).isEqualTo(406);
        assertThat(res.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
    }

    /** The error body is JSON whatever the client accepts; negotiating it turned every 4xx into a 500. */
    @Test
    void f1AClientErrorKeepsItsStatusWhenTheClientAcceptsOnlyXml() throws Exception {
        HttpResponse<String> res = raw("GET", "/api/v1/countries/" + UUID.randomUUID(), admin(),
                Map.of("Accept", "application/xml"), null);
        assertThat(res.statusCode()).isEqualTo(404);
        assertThat(res.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        assertThat(body(res).get("status").asInt()).isEqualTo(404);
    }

    @Test
    void f1AnAnonymousCallerStillGetsA401BeforeAnyRoutingAnswer() throws Exception {
        assertThat(raw("GET", "/api/v1/no-such-route", null, Map.of(), null).statusCode()).isEqualTo(401);
        assertThat(raw("PATCH", "/api/v1/countries", null, Map.of(), null).statusCode()).isEqualTo(401);
    }

    // ---------------------------------------------------------------- F2 / F3: actuator

    // F2/F3 were rewritten for SEC-01: no company user, including the seeded ADMINISTRATOR holding
    // SYSTEM_METRICS_READ, reaches metrics or build info; the URL-rule 403 body (F3) is unchanged.

    private static final String[] CLOSED_ACTUATOR_PATHS = { "/actuator/prometheus", "/actuator/info", "/actuator",
            "/actuator/health/db", "/actuator/health/liveness", "/actuator/health/readiness", "/actuator/env",
            "/actuator/metrics", "/actuator/beans", "/actuator/health/", "/actuator/prometheus/",
            "/actuator//prometheus", "/actuator/%70rometheus", "/ACTUATOR/prometheus" };

    @Test
    void sec01NoCompanyUserReachesMetricsOrInfoAndTheUrlRuleDenialKeepsItsBody() throws Exception {
        for (String token : new String[] { admin(), userWithoutPermissions() }) {
            for (String path : CLOSED_ACTUATOR_PATHS) {
                HttpResponse<String> res = raw("GET", path, token, Map.of(), null);
                assertThat(res.statusCode()).as(path).isIn(400, 403, 404);
                assertThat(res.body()).as(path).doesNotContain("jvm_", "\"git\"", "\"build\"", "\"components\"",
                        "\"_links\"");
            }
            HttpResponse<String> res = raw("GET", "/actuator/prometheus", token, Map.of(), null);
            assertThat(res.statusCode()).isEqualTo(403);
            assertThat(body(res).get("message").asString())
                    .isEqualTo("You do not have permission to perform this action");
        }
    }

    @Test
    void sec01AnonymousCallerReachesNoClosedPath() throws Exception {
        for (String path : CLOSED_ACTUATOR_PATHS) {
            HttpResponse<String> res = raw("GET", path, null, Map.of(), null);
            assertThat(res.statusCode()).as(path).isIn(400, 401, 404);
            assertThat(res.body()).as(path).doesNotContain("jvm_", "\"_links\"", "\"components\"");
        }
        assertThat(raw("GET", "/actuator/prometheus", null, Map.of(), null).statusCode()).isEqualTo(401);
    }

    /** The container healthcheck's call: anonymous, from loopback, status only (may be 503 when a component is down). */
    @Test
    void sec01LoopbackHealthIsStatusOnly() throws Exception {
        HttpResponse<String> res = raw("GET", "/actuator/health", null,
                Map.of("X-Forwarded-For", "198.51.100.1"), null);
        assertThat(res.statusCode()).isIn(200, 503);
        // the status and the probe group names only: no components, details or state of any dependency
        assertThat(body(res).properties()).extracting(Map.Entry::getKey).containsOnly("status", "groups");
        assertThat(res.body()).doesNotContain("components", "details", "db", "redis", "rabbit", "diskSpace");
    }

    /** A real TCP connection from a non-loopback address of this host: health is refused, the API still answers. */
    @Test
    void sec01HealthIsRefusedToANonLoopbackPeer() throws Exception {
        java.net.InetAddress lan = nonLoopbackAddress();
        org.junit.jupiter.api.Assumptions.assumeTrue(lan != null, "this host has no non-loopback IPv4 address");
        String host = lan.getHostAddress();
        for (String[] headers : new String[][] { {}, { "X-Forwarded-For", "127.0.0.1" } }) {
            HttpRequest.Builder b = HttpRequest.newBuilder(
                    URI.create("http://" + host + ":" + serverPort + "/actuator/health"));
            if (headers.length > 0) {
                b.header(headers[0], headers[1]);
            }
            HttpResponse<String> res = http.send(b.GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(res.statusCode()).as("from %s %s", host, String.join(":", headers)).isEqualTo(401);
            assertThat(res.body()).doesNotContain("\"status\":\"UP\"");
        }
        HttpResponse<String> health = http.send(HttpRequest.newBuilder(
                URI.create("http://" + host + ":" + serverPort + "/actuator/health"))
                .header("Authorization", "Bearer " + admin()).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(health.statusCode()).isEqualTo(403);
    }

    private static java.net.InetAddress nonLoopbackAddress() throws Exception {
        for (java.net.NetworkInterface nic : java.util.Collections.list(
                java.net.NetworkInterface.getNetworkInterfaces())) {
            if (!nic.isUp() || nic.isLoopback()) {
                continue;
            }
            for (java.net.InetAddress address : java.util.Collections.list(nic.getInetAddresses())) {
                if (address instanceof java.net.Inet4Address && !address.isLoopbackAddress()
                        && !address.isLinkLocalAddress()) {
                    return address;
                }
            }
        }
        return null;
    }

    @Test
    void f3MethodSecurityDenialIsUnchanged() throws Exception {
        assertThat(send("GET", "/countries", userWithoutPermissions(), null).status()).isEqualTo(403);
    }

    // ---------------------------------------------------------------- F4

    @Test
    void f4AnUnknownAuditLogIsA404() throws Exception {
        assertThat(get("/audit-logs/" + UUID.randomUUID()).status()).isEqualTo(404);
    }

    // ---------------------------------------------------------------- F5

    @Test
    void f5APutWithoutTheOptionalStatusKeepsItAndAProvidedStatusApplies() throws Exception {
        String name = "CT " + UUID.randomUUID();
        UUID id = UUID.fromString(post("/certificate-types", Map.of("name", name)).expect(201).body().get("id")
                .asString());

        put("/certificate-types/" + id, Map.of("name", name + " renamed")).expect(200);
        assertThat(jdbc.queryForObject("select user_status from edms.certificate_types where id = ?", String.class,
                id)).isEqualTo("ACTIVE");

        put("/certificate-types/" + id, Map.of("name", name + " renamed", "userStatus", "INACTIVE")).expect(200);
        assertThat(jdbc.queryForObject("select user_status from edms.certificate_types where id = ?", String.class,
                id)).isEqualTo("INACTIVE");
    }

    @Test
    void f5APutWithoutTheSupplierCodeKeepsIt() throws Exception {
        JsonNode created = post("/suppliers", Map.of("companyName", "IT Supplier " + UUID.randomUUID())).expect(201)
                .body();
        String code = created.get("supplierCode").asString();

        put("/suppliers/" + created.get("id").asString(), Map.of("companyName", "IT Supplier " + UUID.randomUUID()))
                .expect(200);

        assertThat(jdbc.queryForObject("select supplier_code from edms.suppliers where id = ?::uuid", String.class,
                created.get("id").asString())).isEqualTo(code);
    }

    // ---------------------------------------------------------------- F6

    @Test
    void f6ADeletedShipmentIsNotReadableById() throws Exception {
        UUID shipment = createShipment();
        get("/shipments/" + shipment).expect(200); // also fills the cache
        delete("/shipments/" + shipment).expect(204);

        assertThat(get("/shipments/" + shipment).status()).isEqualTo(404);
        assertThat(jdbc.queryForObject("select is_active from edms.shipments where id = ?", Boolean.class, shipment))
                .isFalse();
    }

    // ---------------------------------------------------------------- F7 / F10: employees

    @Test
    void f7DeletingAnEmployeeIsRefusedWithA409AndTheRowStays() throws Exception {
        UUID employee = createEmployee();

        Response res = delete("/employees/" + employee);

        assertThat(res.status()).isEqualTo(409);
        assertThat(res.body().get("message").asString()).contains("terminate");
        assertThat(jdbc.queryForObject("select is_active from edms.employees where id = ?", Boolean.class, employee))
                .isTrue();
        assertThat(delete("/employees/" + UUID.randomUUID()).status()).isEqualTo(404);
    }

    @Test
    void f10AnUnparseableTerminationDateIsA400AndChangesNothing() throws Exception {
        UUID employee = createEmployee();

        assertThat(patch("/employees/" + employee + "/terminate?terminationDate=31-12-2026").status()).isEqualTo(400);
        assertThat(jdbc.queryForObject("select status from edms.employees where id = ?", String.class, employee))
                .isEqualTo("ACTIVE");

        patch("/employees/" + employee + "/terminate?terminationDate=2026-12-31").expect(200);
        assertThat(jdbc.queryForObject("select termination_date::text from edms.employees where id = ?",
                String.class, employee)).isEqualTo("2026-12-31");
    }

    // ---------------------------------------------------------------- F8 / F9: government files

    @Test
    void f8CreatingAGovernmentFileFromJsonIsA400PointingToTheUpload() throws Exception {
        UUID shipment = createShipment();
        String base = "/shipments/" + shipment + "/government-files";

        Response res = post(base + "/create", Map.of("fileName", "a.pdf", "fileType", "PDF"));
        assertThat(res.status()).isEqualTo(400);
        assertThat(res.body().get("message").asString()).contains("multipart/form-data");

        Response invalid = post(base + "/create", Map.of());
        assertThat(invalid.status()).isEqualTo(400);
        assertThat(invalid.body().get("error").asString()).isEqualTo("VALIDATION_ERROR");

        assertThat(jdbc.queryForObject("select count(*) from edms.government_files where shipment_id = ?",
                Integer.class, shipment)).isZero();
    }

    @Test
    void f9TheFilteredListWorksWithAndWithoutFiltersAndHidesDeletedFiles() throws Exception {
        UUID shipment = createShipment();
        String base = "/shipments/" + shipment + "/government-files";
        String pdf = postMultipart(base, Map.of(), "export-REPORT.pdf", "%PDF-1.4".getBytes()).expect(200).body()
                .get("id").asString();
        postMultipart(base, Map.of(), "notes.png", new byte[] { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A })
                .expect(200);
        UUID other = createShipment();
        postMultipart("/shipments/" + other + "/government-files", Map.of(), "other.pdf", "%PDF-1.4".getBytes())
                .expect(200);

        assertThat(get(base + "/filtered").expect(200).body().get("content")).hasSize(2);
        assertThat(get(base + "/filtered?search=report").expect(200).body().get("content")).hasSize(1);
        assertThat(get(base + "/filtered?fileType=PDF").expect(200).body().get("content")).hasSize(1);
        assertThat(get(base + "/filtered?fileType=PDF&search=notes").expect(200).body().get("content")).isEmpty();

        delete(base + "/" + pdf).expect(204);
        assertThat(get(base + "/filtered").expect(200).body().get("content")).hasSize(1);

        assertThat(get("/shipments/" + UUID.randomUUID() + "/government-files/filtered").status()).isEqualTo(404);
        assertThat(get(base + "/filtered?sort=storageKey,asc").status()).isEqualTo(400);
    }

    // ---------------------------------------------------------------- F13: government files are scoped to their shipment

    @Test
    void f13AFileIsReachedOnlyThroughItsOwnShipment() throws Exception {
        UUID mine = createShipment();
        UUID other = createShipment();
        String base = "/shipments/" + mine + "/government-files";
        String otherBase = "/shipments/" + other + "/government-files";
        String own = postMultipart(base, Map.of(), "own.pdf", "%PDF-1.4".getBytes()).expect(200).body().get("id")
                .asString();
        String foreign = postMultipart(otherBase, Map.of(), "foreign.pdf", "%PDF-1.4".getBytes()).expect(200).body()
                .get("id").asString();

        assertThat(get(base + "/" + foreign).status()).isEqualTo(404);
        assertThat(getBytes(base + "/" + foreign + "/download").statusCode()).isEqualTo(404);
        assertThat(put(base + "/" + foreign, Map.of("fileName", "renamed.pdf", "fileType", "PDF")).status())
                .isEqualTo(404);
        assertThat(delete(base + "/" + foreign).status()).isEqualTo(404);
        assertThat(jdbc.queryForObject(
                "select file_name || ':' || is_active from edms.government_files where id = ?::uuid", String.class,
                foreign)).isEqualTo("foreign.pdf:true");

        JsonNode listed = get(base).expect(200).body().get("content");
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0).get("id").asString()).isEqualTo(own);
        assertThat(get(base + "/" + own).expect(200).body().get("shipmentId").asString()).isEqualTo(mine.toString());

        delete(otherBase + "/" + foreign).expect(204);
        assertThat(get(base + "/deleted").expect(200).body().get("content")).isEmpty();
        assertThat(get(otherBase + "/deleted").expect(200).body().get("content")).hasSize(1);
        assertThat(delete(base + "/" + foreign + "/purge").status()).isEqualTo(404);
        assertThat(jdbc.queryForObject("select count(*) from edms.government_files where id = ?::uuid",
                Integer.class, foreign)).isEqualTo(1);
        // no retention gate (owner decision 2026-10-31): purged at once, but only through its own shipment
        delete(otherBase + "/" + foreign + "/purge").expect(204);
        assertThat(jdbc.queryForObject("select count(*) from edms.government_files where id = ?::uuid",
                Integer.class, foreign)).isZero();

        assertThat(get("/shipments/" + UUID.randomUUID() + "/government-files").status()).isEqualTo(404);
        assertThat(get("/shipments/" + UUID.randomUUID() + "/government-files/deleted").status()).isEqualTo(404);
    }

    /** A soft-deleted file is not downloadable (once a generic 500); since GF-04 its stored object is retained. */
    @Test
    void f13ADeletedFileIsNotFoundOnDownload() throws Exception {
        UUID shipment = createShipment();
        String base = "/shipments/" + shipment + "/government-files";
        String id = postMultipart(base, Map.of(), "gone.pdf", "%PDF-1.4".getBytes()).expect(200).body().get("id")
                .asString();
        assertThat(getBytes(base + "/" + id + "/download").statusCode()).isEqualTo(200);

        delete(base + "/" + id).expect(204);
        assertThat(getBytes(base + "/" + id + "/download").statusCode()).isEqualTo(404);
        assertThat(get(base + "/" + id).status()).isEqualTo(404);
    }

    // ---------------------------------------------------------------- fixtures

    private UUID createShipment() throws Exception {
        Response customer = post("/customers", Map.of("companyName", "IT Customer " + UUID.randomUUID()));
        customer.expect(201);
        HashMap<String, Object> body = new HashMap<>();
        body.put("customerId", customer.body().get("id").asString());
        body.put("vessel", "IT VESSEL");
        body.put("blNumber", "BL-" + UUID.randomUUID().toString().substring(0, 8));
        body.put("status", "PLANNED");
        return UUID.fromString(post("/shipments", body).expect(201).body().get("id").asString());
    }

    private UUID createEmployee() throws Exception {
        return UUID.fromString(post("/employees", Map.of("firstName", "Test", "lastName", "Employee",
                "hireDate", "2025-01-01")).expect(201).body().get("id").asString());
    }
}
