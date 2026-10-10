package com.almanara.edms.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.support.EdmsApiIntegrationTest;

/**
 * BR-041 end to end (real PostgreSQL, real audit aspect): updating or deleting entities whose associations are
 * bidirectional (shipment, generated document) used to fail with a 500 and roll back, because the audit serialized
 * the raw entity graph. The audit row now holds a flat scalar snapshot.
 */
class CrudAuditIT extends EdmsApiIntegrationTest {

    @Test
    void updatingAShipmentSucceedsAndAuditsAFlatBeforeState() throws Exception {
        UUID shipment = createShipment("MSC BEFORE");
        String customer = jdbc.queryForObject("select customer_id::text from edms.shipments where id = ?",
                String.class, shipment);

        put("/shipments/" + shipment, Map.of("customerId", customer, "vessel", "MSC AFTER")).expect(200);

        assertThat(jdbc.queryForObject("select vessel from edms.shipments where id = ?", String.class, shipment))
                .isEqualTo("MSC AFTER");
        String old = auditValue("Shipment", shipment, "UPDATE", "old_value");
        assertThat(old).contains("\"vessel\":\"MSC BEFORE\"").contains("\"customerId\":\"" + customer + "\"")
                .doesNotContain("containers").doesNotContain("documents");
        assertThat(auditValue("Shipment", shipment, "UPDATE", "new_value")).contains("MSC AFTER");
    }

    @Test
    void deletingAShipmentAndAGeneratedDocumentSucceedsAndIsAudited() throws Exception {
        UUID shipment = createShipment("MSC DELETE");
        UUID type = documentType();
        Response created = post("/documents", Map.of("documentTypeId", type.toString(), "format", "EXCEL"));
        created.expect(201);
        UUID doc = UUID.fromString(created.body().get("id").asString());
        String number = created.body().get("documentNumber").asString();

        delete("/documents/" + doc).expect(204);
        delete("/shipments/" + shipment).expect(204);

        assertThat(jdbc.queryForObject("select is_active from edms.generated_documents where id = ?", Boolean.class,
                doc)).isFalse();
        String old = auditValue("GeneratedDocument", doc, "DELETE", "old_value");
        assertThat(old).contains("\"documentNumber\":\"" + number + "\"").contains("\"documentTypeId\"")
                .doesNotContain("templateVersion\":{").doesNotContain("\"documentType\":{");
        assertThat(auditValue("Shipment", shipment, "DELETE", "old_value")).contains("\"vessel\":\"MSC DELETE\"");
    }

    @Test
    void theAuditSnapshotNeverHoldsPasswordHashes() throws Exception {
        // a user update goes through the same aspect: the hash must not appear (not even redacted) in old_value
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Response user = post("/users", Map.of("username", "audit_" + suffix, "email", "audit_" + suffix + "@example.test",
                "password", "Audit-Passw0rd!", "fullName", "Audit User"));
        user.expect(201);
        String id = user.body().get("id").asString();

        put("/users/" + id, Map.of("username", "audit_" + suffix, "email", "audit_" + suffix + "@example.test",
                "fullName", "Audit User Two")).expect(200);

        String old = auditValue("User", UUID.fromString(id), "UPDATE", "old_value");
        assertThat(old).contains("audit_" + suffix).doesNotContain("passwordHash").doesNotContain("$2a$");
    }

    // ------------------------------------------------------------ helpers

    private String auditValue(String entityType, UUID id, String action, String column) {
        List<String> rows = jdbc.queryForList("select " + column + "::text from edms.audit_logs where entity_type = ?"
                + " and entity_id = ? and action = ? order by created_at desc", String.class, entityType,
                id.toString(), action);
        assertThat(rows).as("audit row %s %s %s", entityType, action, id).isNotEmpty();
        return rows.get(0);
    }

    private UUID createShipment(String vessel) throws Exception {
        Response customer = post("/customers", Map.of("companyName", "IT Customer " + UUID.randomUUID()));
        customer.expect(201);
        HashMap<String, Object> body = new HashMap<>();
        body.put("customerId", customer.body().get("id").asString());
        body.put("vessel", vessel);
        body.put("blNumber", "BL-" + UUID.randomUUID().toString().substring(0, 8));
        body.put("status", "PLANNED");
        Response shipment = post("/shipments", body);
        shipment.expect(201);
        return UUID.fromString(shipment.body().get("id").asString());
    }

    private UUID documentType() throws Exception {
        String code = "AUD" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
        Response type = post("/document-types", Map.of("code", code, "name", code + " test type",
                "numberingPrefix", code, "numberingPadding", 4)).expect(201);
        UUID typeId = UUID.fromString(type.body().get("id").asString());
        UUID templateId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        jdbc.update("insert into edms.templates(id, document_type_id, name, format) values (?,?,?,'EXCEL')",
                templateId, typeId, code + " template");
        jdbc.update("""
                insert into edms.template_versions(id, template_id, version_number, status, source_type, storage_key, published_at)
                values (?,?,1,'PUBLISHED','UPLOADED_EXCEL','templates/it.xlsx', now())""", versionId, templateId);
        jdbc.update("update edms.templates set published_version_id = ? where id = ?", versionId, templateId);
        return typeId;
    }
}
