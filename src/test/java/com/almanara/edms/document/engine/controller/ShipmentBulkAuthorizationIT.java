package com.almanara.edms.document.engine.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.support.EdmsApiIntegrationTest;

import tools.jackson.databind.JsonNode;

/**
 * Spec 011 S-11 / AC6: the authority matrix of the bulk generation and retry-all endpoints over HTTP, with users that
 * hold the real seed roles of the migrated database (not literal authority sets), real JWT login, method security and
 * the real strict table check. Expected by the verified seed grants (spec "Verified facts"): SALES lacks
 * {@code SHIPMENT_READ} and LOGISTICS and MANAGEMENT lack {@code DOCUMENT_GENERATE}, so all three get the generic 403;
 * DOCUMENTATION holds both but not the party and port reads, so it gets a 403 whose details are exactly the missing
 * authority names; ADMINISTRATOR is accepted. No grant is changed.
 *
 * <p>
 * The shipment carries a FAILED bulk document that an accepted bulk request or retry-all would requeue, so "a refusal
 * has no effect" is observable: the document, the outbox, the counters and the audit log must be unchanged.
 */
class ShipmentBulkAuthorizationIT extends EdmsApiIntegrationTest {

    private static final String PASSWORD = ADMIN_PASSWORD;

    @Autowired
    private GeneratedDocumentService generatedDocuments;

    @Test
    void onlyAnAdministratorMayGenerateInBulkAndEveryOtherSeedRoleIsRefusedWithoutEffect() throws Exception {
        UUID type = publishedType("AUZ");
        String customerName = "IT Auth Customer " + UUID.randomUUID();
        UUID shipment = createShipmentWithPartyAndPort(customerName);
        Map<String, Object> request = Map.of("items", List.of(Map.of("documentTypeId", type.toString())));
        UUID failed = UUID.fromString(post(bulk(shipment), request).expect(202).body().get("items").get(0)
                .get("documentId").asString());
        failAsTheConsumerWould(failed);
        List<Object> before = effects(shipment, failed, type);

        for (String role : List.of("SALES", "LOGISTICS", "MANAGEMENT")) {
            String token = login(userWithRole(role), PASSWORD);
            assertGenericForbidden(role, send("POST", bulk(shipment), token, request));
            assertGenericForbidden(role + " retry-all", send("POST", bulk(shipment) + "/retry-failed", token, null));
        }

        // DOCUMENTATION passes method security and is refused by the strict check, naming exactly what it lacks: the
        // read authority of every table this shipment contributes that the role does not hold
        String documentation = login(userWithRole("DOCUMENTATION"), PASSWORD);
        assertDocumentationRefused(documentation, shipment, request, customerName, activeCompanyExists());
        // the other state of the exporter profile (`companies` is contributed only while one is active): add one when
        // the shared database has none, and remove it again so no other class sees it
        if (!activeCompanyExists()) {
            UUID company = UUID.randomUUID();
            jdbc.update("insert into edms.companies(id, company_name) values (?, 'IT Auth Exporter')", company);
            try {
                assertDocumentationRefused(documentation, shipment, request, customerName, true);
            } finally {
                jdbc.update("delete from edms.companies where id = ?", company);
            }
        }

        assertThat(effects(shipment, failed, type)).as("no refused request had any effect").isEqualTo(before);

        // the administrator is accepted and its retry-all requeues the document
        JsonNode accepted = send("POST", bulk(shipment) + "/retry-failed", login(ADMIN_USER, ADMIN_PASSWORD), null)
                .expect(202).body().get("items").get(0);
        assertThat(accepted.get("outcome").asString()).isEqualTo("REQUEUED");
        assertThat(accepted.get("documentId").asString()).isEqualTo(failed.toString());
        assertThat(column(failed, "generation_attempts")).isEqualTo(2);
    }

    @Test
    void shipmentReadIsCheckedBeforeTheLookupSoAnUnknownIdCannotBeProbed() throws Exception {
        UUID type = publishedType("AUP");
        UUID shipment = createShipmentWithPartyAndPort("IT Probe Customer " + UUID.randomUUID());
        Map<String, Object> request = Map.of("items", List.of(Map.of("documentTypeId", type.toString())));
        String sales = login(userWithRole("SALES"), PASSWORD);

        Response existing = send("POST", bulk(shipment), sales, request);
        Response unknown = send("POST", bulk(UUID.randomUUID()), sales, request);

        assertGenericForbidden("SALES existing", existing);
        assertGenericForbidden("SALES unknown", unknown);
        assertThat(unknown.body().get("message").asString()).isEqualTo(existing.body().get("message").asString());

        // a caller with SHIPMENT_READ learns 404 for an unknown id, as for any shipment read
        String documentation = login(userWithRole("DOCUMENTATION"), PASSWORD);
        send("POST", bulk(UUID.randomUUID()), documentation, request).expect(404);
        // no token at all
        send("POST", bulk(shipment), null, request).expect(401);
        assertThat(jdbc.queryForObject("select count(*) from edms.generated_documents where shipment_id = ?",
                Integer.class, shipment)).isZero();
    }

    @Test
    void creatingAShipmentNeverGeneratesADocumentEvenWithAReadyShipmentDefault() throws Exception {
        // AC12: shipment creation and bulk generation stay separate operations (mandatory requirement 2)
        UUID type = publishedType("AC12");
        jdbc.update("update edms.document_types set shipment_default = true where id = ?", type);
        try {
            int documentsBefore = jdbc.queryForObject("select count(*) from edms.generated_documents", Integer.class);
            int outboxBefore = jdbc.queryForObject("select count(*) from edms.outbox_messages", Integer.class);

            UUID shipment = createShipmentWithPartyAndPort("IT AC12 Customer " + UUID.randomUUID());

            assertThat(jdbc.queryForObject("select count(*) from edms.generated_documents", Integer.class))
                    .as("documents").isEqualTo(documentsBefore);
            assertThat(jdbc.queryForObject("select count(*) from edms.outbox_messages", Integer.class))
                    .as("outbox rows").isEqualTo(outboxBefore);
            assertThat(jdbc.queryForObject("select count(*) from edms.shipment_document_selections"
                    + " where shipment_id = ?", Integer.class, shipment)).as("saved selection").isZero();
        } finally {
            jdbc.update("update edms.document_types set shipment_default = false where id = ?", type);
        }
    }

    // ------------------------------------------------------------------ helpers

    /** The strict check names exactly the read authorities the role lacks, and no party or port data. */
    private void assertDocumentationRefused(String token, UUID shipment, Map<String, Object> request,
            String customerName, boolean companyActive) throws Exception {
        TreeSet<String> missing = new TreeSet<>(List.of("CONSIGNEE_READ", "CUSTOMER_READ", "PORT_READ"));
        if (companyActive) {
            missing.add("COMPANY_READ");
        }
        Map<String, Object> linked = jdbc.queryForMap("""
                select c.consignee_name, p.unlocode from edms.shipments s
                join edms.consignees c on c.id = s.consignee_id join edms.ports p on p.id = s.port_of_loading_id
                where s.id = ?""", shipment);
        for (String path : List.of(bulk(shipment), bulk(shipment) + "/retry-failed")) {
            Response refused = send("POST", path, token, path.endsWith("retry-failed") ? null : request);
            refused.expect(403);
            List<String> details = new ArrayList<>();
            refused.body().get("details").forEach(name -> details.add(name.asString()));
            assertThat(details).as("DOCUMENTATION " + path + " (company active: " + companyActive
                    + "): the missing authority names, nothing else").containsExactlyElementsOf(missing);
            assertThat(refused.body().toString()).as("no party or port data in the refusal")
                    .doesNotContain(customerName, (String) linked.get("consignee_name"),
                            (String) linked.get("unlocode"));
        }
    }

    private static void assertGenericForbidden(String label, Response response) {
        response.expect(403);
        JsonNode details = response.body() == null ? null : response.body().get("details");
        assertThat(details == null || details.isNull() || details.isEmpty()).as(label + ": generic 403, no details")
                .isTrue();
    }

    private static String bulk(UUID shipment) {
        return "/shipments/" + shipment + "/bulk-document-generation";
    }

    /** What any accepted bulk request or retry-all would change. */
    private List<Object> effects(UUID shipment, UUID failed, UUID type) {
        return List.of(
                column(failed, "status"), column(failed, "generation_attempts"), column(failed, "version"),
                jdbc.queryForObject("select count(*) from edms.generated_documents where shipment_id = ?",
                        Integer.class, shipment),
                jdbc.queryForObject("select count(*) from edms.outbox_messages where aggregate_id = ?", Integer.class,
                        failed),
                jdbc.queryForObject("select coalesce(sum(current_sequence), 0) from edms.numbering_configurations"
                        + " where document_type_id = ?", Long.class, type),
                jdbc.queryForObject("select count(*) from edms.audit_logs where entity_type = 'Shipment'"
                        + " and entity_id = ? and action like 'BULK_DOCUMENT_%'", Integer.class, shipment.toString()));
    }

    private Object column(UUID document, String column) {
        return jdbc.queryForObject("select " + column + " from edms.generated_documents where id = ?", Object.class,
                document);
    }

    /** The consumer's own failure transition on the current attempt (no consumer runs here). */
    private void failAsTheConsumerWould(UUID document) {
        int attempt = jdbc.queryForObject("select generation_attempts from edms.generated_documents where id = ?",
                Integer.class, document);
        assertThat(generatedDocuments.markGenerationFailed(document, attempt, "IT")).isTrue();
    }

    private boolean activeCompanyExists() {
        return jdbc.queryForObject("select count(*) from edms.companies where is_active", Integer.class) > 0;
    }

    /** A new user holding exactly one seed role, as an administrator would create one. */
    private String userWithRole(String role) {
        String name = ("it_" + role + "_" + UUID.randomUUID().toString().substring(0, 8)).toLowerCase();
        UUID id = UUID.randomUUID();
        jdbc.update("insert into edms.users(id, username, email, password_hash, full_name) values (?,?,?,?,?)", id, name,
                name + "@example.invalid", passwordEncoder.encode(PASSWORD), name);
        assertThat(jdbc.update("insert into edms.user_roles(user_id, role_id) select ?, id from edms.roles where name = ?",
                id, role)).as("seed role " + role + " exists").isEqualTo(1);
        return name;
    }

    private UUID publishedType(String base) throws Exception {
        String code = base + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
        Map<String, Object> body = new HashMap<>(Map.of("code", code, "name", code + " auth IT type",
                "numberingPrefix", code, "numberingPadding", 4));
        UUID type = UUID.fromString(post("/document-types", body).expect(201).body().get("id").asString());
        UUID template = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        jdbc.update("insert into edms.templates(id, document_type_id, name, format) values (?,?,?,'EXCEL')", template,
                type, code + " template");
        jdbc.update("""
                insert into edms.template_versions(id, template_id, version_number, status, source_type, storage_key, published_at)
                values (?,?,1,'PUBLISHED','UPLOADED_EXCEL','templates/it.xlsx', now())""", version, template);
        jdbc.update("update edms.templates set published_version_id = ? where id = ?", version, template);
        return type;
    }

    /** A shipment with a customer (API), plus a consignee and a loading port linked to it. */
    private UUID createShipmentWithPartyAndPort(String customerName) throws Exception {
        Response customer = post("/customers", Map.of("companyName", customerName)).expect(201);
        UUID shipment = UUID.fromString(post("/shipments", Map.of("customerId", customer.body().get("id").asString(),
                "vessel", "MSC AUTH", "status", "PLANNED")).expect(201).body().get("id").asString());
        UUID consignee = UUID.randomUUID();
        UUID port = UUID.randomUUID();
        jdbc.update("insert into edms.consignees(id, consignee_name) values (?, ?)", consignee,
                "IT Consignee " + consignee);
        jdbc.update("insert into edms.ports(id, name, unlocode, port_type) values (?, 'IT Port', ?, 'LOADING')", port,
                "IT" + port.toString().substring(0, 6).toUpperCase());
        assertThat(jdbc.update("update edms.shipments set consignee_id = ?, port_of_loading_id = ? where id = ?",
                consignee, port, shipment)).isEqualTo(1);
        return shipment;
    }
}
