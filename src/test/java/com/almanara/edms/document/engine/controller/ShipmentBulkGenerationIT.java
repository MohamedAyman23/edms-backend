package com.almanara.edms.document.engine.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.almanara.edms.document.generated.GeneratedDocumentService;
import com.almanara.edms.support.EdmsApiIntegrationTest;

import tools.jackson.databind.JsonNode;

/**
 * Spec 011 S-14: the bulk endpoints end to end over HTTP against a throwaway PostgreSQL ({@link EdmsApiIntegrationTest}):
 * real JWT login, method security, the strict table check, the real resolver, numbering, outbox and audit, with the
 * Flyway chain of the application properties. The caller is the administrator; the role matrix is S-11
 * ({@code ShipmentBulkAuthorizationIT}).
 *
 * <p>
 * RabbitMQ listeners are disabled, so no consumer runs. A generation failure is recorded through the consumer's own
 * transition, {@link GeneratedDocumentService#markGenerationFailed}, called on the attempt being processed; everything
 * after it (retry, retry-all, reconciliation GET) is the real request path.
 */
class ShipmentBulkGenerationIT extends EdmsApiIntegrationTest {

    @Autowired
    private GeneratedDocumentService generatedDocuments;

    @Test
    void aValidRequestQueuesOneBulkDocumentPerTypeWithNumberSnapshotOutboxAndAudit() throws Exception {
        UUID a = publishedType("BKA");
        UUID b = publishedType("BKB");
        UUID shipment = createShipment();

        JsonNode body = post(bulk(shipment), items(a, b)).expect(202).body();

        assertThat(body.get("shipmentId").asString()).isEqualTo(shipment.toString());
        assertThat(body.get("items")).hasSize(2);
        for (JsonNode item : body.get("items")) {
            assertThat(item.get("outcome").asString()).isEqualTo("QUEUED");
            assertThat(item.get("retryable").asBoolean()).isFalse();
            assertThat(item.get("documentNumber").asString()).isNotBlank();
            assertThat(item.get("documentStatus").asString()).isEqualTo("PROCESSING");
            assertThat(item.get("attempt").asInt()).isEqualTo(1);
            assertThat(item.get("origin").asString()).isEqualTo("BULK");
            assertThat(item.get("ignoredOptions")).isEmpty();
            UUID document = UUID.fromString(item.get("documentId").asString());
            Map<String, Object> row = jdbc.queryForMap("""
                    select shipment_id, bulk_generated, synced, template_version_id, data_snapshot, document_number
                    from edms.generated_documents where id = ?""", document);
            assertThat(row.get("shipment_id")).isEqualTo(shipment);
            assertThat(row.get("bulk_generated")).isEqualTo(true);
            assertThat(row.get("synced")).as("a bulk document is frozen").isEqualTo(false);
            assertThat(row.get("template_version_id")).isNotNull();
            assertThat(row.get("data_snapshot")).isNotNull();
            assertThat(row.get("document_number")).isEqualTo(item.get("documentNumber").asString());
            assertThat(outbox(document)).as("one outbox row per committed item").isEqualTo(1);
        }
        assertThat(counter(a)).isEqualTo(1);
        assertThat(counter(b)).isEqualTo(1);
        assertThat(auditRows(shipment, "BULK_DOCUMENT_GENERATION")).isEqualTo(1);
        assertThat(auditValue(shipment, "BULK_DOCUMENT_GENERATION")).contains("QUEUED");
    }

    @Test
    void theItemOptionsAndTheShipmentCustomValuesReachTheStoredDocumentAndTheQueuedMessage() throws Exception {
        UUID type = publishedType("BKO");
        // a second published format: with two and no default template, an item without a format would be refused,
        // so the requested WORD must come from the item
        UUID wordTemplate = UUID.randomUUID();
        UUID wordVersion = UUID.randomUUID();
        jdbc.update("insert into edms.templates(id, document_type_id, name, format) values (?,?,?,'WORD')", wordTemplate,
                type, "BKO word template");
        jdbc.update("""
                insert into edms.template_versions(id, template_id, version_number, status, source_type, storage_key, published_at)
                values (?,?,1,'PUBLISHED','UPLOADED_WORD','templates/it.docx', now())""", wordVersion, wordTemplate);
        jdbc.update("update edms.templates set published_version_id = ? where id = ?", wordVersion, wordTemplate);
        UUID shipment = createShipment();
        put("/shipments/" + shipment + "/custom-values", Map.of("vesselNote", "from shipment", "shared", "shipment"))
                .expect(200);
        UUID signature = UUID.randomUUID();
        jdbc.update("insert into edms.signatures(id, label, storage_key, owner_username) values (?,?,?,?)", signature,
                "IT signature", "signatures/it.png", ADMIN_USER);
        Map<String, Object> item = Map.of("documentTypeId", type.toString(), "format", "WORD", "wantsPdf", true,
                "signatureId", signature.toString(), "runtimeValues", Map.of("shared", "item", "itemOnly", "x"));

        JsonNode result = post(bulk(shipment), Map.of("items", List.of(item))).expect(202).body().get("items").get(0);

        assertThat(result.get("outcome").asString()).isEqualTo("QUEUED");
        assertThat(result.get("ignoredOptions")).isEmpty();
        UUID document = UUID.fromString(result.get("documentId").asString());
        assertThat(column(document, "template_version_id")).as("the requested format's template").isEqualTo(wordVersion);
        JsonNode runtimeValues = json.readTree((String) column(document, "runtime_values"));
        assertThat(runtimeValues.properties()).extracting(Map.Entry::getKey)
                .containsExactlyInAnyOrder("vesselNote", "shared", "itemOnly");
        assertThat(runtimeValues.get("vesselNote").asString()).isEqualTo("from shipment");
        assertThat(runtimeValues.get("shared").asString()).as("the item wins").isEqualTo("item");
        assertThat(runtimeValues.get("itemOnly").asString()).isEqualTo("x");
        assertThat(snapshot(document)).as("custom values are runtime values, not a shipment field (AUD-02)")
                .doesNotContain("vesselNote").doesNotContain("from shipment");
        JsonNode message = json.readTree(jdbc.queryForObject(
                "select payload from edms.outbox_messages where aggregate_id = ?", String.class, document));
        assertThat(message.get("format").asString()).isEqualTo("WORD");
        assertThat(message.get("wantsPdf").asBoolean()).isTrue();
        assertThat(message.get("signatureId").asString()).isEqualTo(signature.toString());
        assertThat(message.get("documentId").asString()).isEqualTo(document.toString());
    }

    @Test
    void aPartialFailureRejectsTheUnreadyTypeWithoutANumberAndQueuesTheOthers() throws Exception {
        UUID ready = publishedType("BKR");
        UUID unready = typeWithoutTemplate("BKN");
        UUID shipment = createShipment();

        JsonNode items = post(bulk(shipment), items(ready, unready)).expect(202).body().get("items");

        assertThat(items).hasSize(2);
        JsonNode queued = itemOf(items, ready);
        JsonNode rejected = itemOf(items, unready);
        assertThat(queued.get("outcome").asString()).isEqualTo("QUEUED");
        assertThat(rejected.get("outcome").asString()).isEqualTo("REJECTED");
        assertThat(rejected.get("reason").asString()).isEqualTo("NO_TEMPLATE");
        assertThat(rejected.get("retryable").asBoolean()).isFalse();
        assertThat(rejected.get("documentId").isNull()).isTrue();
        assertThat(documents(shipment, unready)).isZero();
        assertThat(counter(unready)).as("a rejected item consumes no number").isZero();
        assertThat(documents(shipment, ready)).isEqualTo(1);
        assertThat(outbox(UUID.fromString(queued.get("documentId").asString()))).isEqualTo(1);
        assertThat(auditValue(shipment, "BULK_DOCUMENT_GENERATION")).as("one request entry with both outcomes")
                .contains("QUEUED", "REJECTED");

        // rejected-only is 200, not 202
        JsonNode onlyRejected = post(bulk(shipment), items(unready)).expect(200).body().get("items");
        assertThat(onlyRejected.get(0).get("outcome").asString()).isEqualTo("REJECTED");
    }

    @Test
    void aLostResponseIsRecoveredByTheGetAndAResubmissionCreatesNothing() throws Exception {
        UUID type = publishedType("BKL");
        UUID shipment = createShipment();

        post(bulk(shipment), items(type)).expect(202); // the response is "lost"

        JsonNode reconciled = get(bulk(shipment)).expect(200).body();
        assertThat(reconciled.get("items")).hasSize(1);
        JsonNode seen = reconciled.get("items").get(0);
        assertThat(seen.get("documentTypeId").asString()).isEqualTo(type.toString());
        assertThat(seen.get("documentStatus").asString()).isEqualTo("PROCESSING");
        assertThat(seen.get("failed").asBoolean()).isFalse();
        assertThat(seen.get("documentsOfType").asInt()).isEqualTo(1);
        String document = seen.get("documentId").asString();

        // duplicate-only is 200: the live document is reported, nothing is written
        JsonNode again = post(bulk(shipment), items(type)).expect(200).body().get("items").get(0);
        assertThat(again.get("outcome").asString()).isEqualTo("IN_PROGRESS");
        assertThat(again.get("documentId").asString()).isEqualTo(document);
        assertThat(documents(shipment, type)).isEqualTo(1);
        assertThat(counter(type)).isEqualTo(1);
        assertThat(outbox(UUID.fromString(document))).isEqualTo(1);

        // a live document that is not in progress (here DRAFT) is ALREADY_EXISTS: 200, its own id, nothing written
        jdbc.update("update edms.generated_documents set status = 'DRAFT' where id = ?", UUID.fromString(document));
        JsonNode existing = post(bulk(shipment), items(type)).expect(200).body().get("items").get(0);
        assertThat(existing.get("outcome").asString()).isEqualTo("ALREADY_EXISTS");
        assertThat(existing.get("documentId").asString()).isEqualTo(document);
        assertThat(documents(shipment, type)).isEqualTo(1);
        assertThat(counter(type)).isEqualTo(1);
        assertThat(outbox(UUID.fromString(document))).isEqualTo(1);
    }

    @Test
    void aFailedDocumentIsRequeuedByTheBulkRequestWithARefreshedSnapshotKeepingItsNumberAndTheGetIsCurrent()
            throws Exception {
        UUID type = publishedType("BKF");
        UUID shipment = createShipment();
        JsonNode created = post(bulk(shipment), items(type)).expect(202).body().get("items").get(0);
        UUID document = UUID.fromString(created.get("documentId").asString());
        String number = created.get("documentNumber").asString();
        Object templateVersion = column(document, "template_version_id");
        Object runtimeValues = column(document, "runtime_values");
        // a shipment edit after the commit does not reach the frozen document
        jdbc.update("update edms.shipments set vessel = 'MSC EDITED' where id = ?", shipment);
        assertThat(snapshot(document)).contains("MSC BULK").doesNotContain("MSC EDITED");
        failAsTheConsumerWould(document);
        assertThat(get(bulk(shipment)).expect(200).body().get("items").get(0).get("failed").asBoolean()).isTrue();

        JsonNode retried = post(bulk(shipment), items(type)).expect(202).body().get("items").get(0);

        assertThat(retried.get("outcome").asString()).isEqualTo("REQUEUED");
        assertThat(retried.get("documentId").asString()).isEqualTo(document.toString());
        assertThat(retried.get("documentNumber").asString()).as("a retry keeps the number").isEqualTo(number);
        assertThat(retried.get("attempt").asInt()).isEqualTo(2);
        assertThat(retried.get("refreshed").asBoolean()).as("an unsynced bulk document is refreshed").isTrue();
        assertThat(snapshot(document)).as("the refreshed snapshot reads the current shipment").contains("MSC EDITED")
                .doesNotContain("MSC BULK");
        assertThat(column(document, "template_version_id")).as("template version kept").isEqualTo(templateVersion);
        assertThat(column(document, "runtime_values")).as("runtime values kept").isEqualTo(runtimeValues);
        assertThat(counter(type)).as("a retry takes no number").isEqualTo(1);
        assertThat(outbox(document)).as("the create row and one requeue row").isEqualTo(2);
        assertThat(auditValues(shipment, "BULK_DOCUMENT_GENERATION")).as("the retry request's entry")
                .anyMatch(value -> value.contains("REQUEUED"));
        // the GET after the real requeue reports the database state
        JsonNode seen = get(bulk(shipment)).expect(200).body().get("items").get(0);
        assertThat(seen.get("documentStatus").asString()).isEqualTo("PROCESSING");
        assertThat(seen.get("generationStatus").asString()).isEqualTo("QUEUED");
        assertThat(seen.get("attempt").asInt()).isEqualTo(2);
        assertThat(seen.get("failed").asBoolean()).isFalse();
    }

    @Test
    void retryAllRequeuesEveryFailedBulkDocumentOnceAndThenFindsNothing() throws Exception {
        UUID a = publishedType("BRA");
        UUID b = publishedType("BRB");
        UUID shipment = createShipment();
        List<UUID> failed = new ArrayList<>();
        for (JsonNode item : post(bulk(shipment), items(a, b)).expect(202).body().get("items")) {
            UUID document = UUID.fromString(item.get("documentId").asString());
            failAsTheConsumerWould(document);
            failed.add(document);
        }

        JsonNode items = send("POST", bulk(shipment) + "/retry-failed", adminToken(), null).expect(202).body()
                .get("items");

        assertThat(items).hasSize(2);
        for (JsonNode item : items) {
            assertThat(item.get("outcome").asString()).isEqualTo("REQUEUED");
            assertThat(item.get("refreshed").asBoolean()).isTrue();
            assertThat(failed).contains(UUID.fromString(item.get("documentId").asString()));
        }
        for (UUID document : failed) {
            assertThat(outbox(document)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select generation_attempts from edms.generated_documents where id = ?",
                    Integer.class, document)).isEqualTo(2);
        }
        assertThat(counter(a) + counter(b)).as("retry-all takes no number").isEqualTo(2);
        assertThat(auditRows(shipment, "BULK_DOCUMENT_RETRY_FAILED")).isEqualTo(1);

        // nothing is FAILED any more: 200 with no items, and a second audit row
        JsonNode none = post(bulk(shipment) + "/retry-failed", Map.of()).expect(200).body();
        assertThat(none.get("items")).isEmpty();
        assertThat(auditRows(shipment, "BULK_DOCUMENT_RETRY_FAILED")).isEqualTo(2);
    }

    @Test
    void wholeRequestErrorsAre400AndAnUnknownShipmentIs404() throws Exception {
        UUID type = publishedType("BKE");
        UUID shipment = createShipment();

        post(bulk(shipment), Map.of("items", List.of())).expect(400);
        List<Map<String, Object>> tooMany = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            tooMany.add(Map.of("documentTypeId", UUID.randomUUID().toString()));
        }
        post(bulk(shipment), Map.of("items", tooMany)).expect(400);
        post(bulk(shipment), items(type, type)).expect(400);
        assertThat(documents(shipment, type)).isZero();
        // the service writes its request entry only after these checks, so this does not show where a request stopped
        assertThat(auditRows(shipment, "BULK_DOCUMENT_GENERATION")).as("no request entry written").isZero();

        UUID unknown = UUID.randomUUID();
        post(bulk(unknown), items(type)).expect(404);
        send("POST", bulk(unknown) + "/retry-failed", adminToken(), null).expect(404);
        get(bulk(unknown)).expect(404);
        assertThat(counter(type)).isZero();
    }

    // ------------------------------------------------------------------ helpers

    private static String bulk(UUID shipment) {
        return "/shipments/" + shipment + "/bulk-document-generation";
    }

    private static Map<String, Object> items(UUID... types) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (UUID type : types) {
            items.add(Map.of("documentTypeId", type.toString()));
        }
        return Map.of("items", items);
    }

    private static JsonNode itemOf(JsonNode items, UUID type) {
        for (JsonNode item : items) {
            if (type.toString().equals(item.get("documentTypeId").asString())) {
                return item;
            }
        }
        throw new AssertionError("no item for type " + type + " in " + items);
    }

    private String adminToken() throws Exception {
        return login(ADMIN_USER, ADMIN_PASSWORD);
    }

    /** A type created through the API (with its numbering) and one published EXCEL template version. */
    private UUID publishedType(String base) throws Exception {
        UUID type = typeWithoutTemplate(base);
        UUID template = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        jdbc.update("insert into edms.templates(id, document_type_id, name, format) values (?,?,?,'EXCEL')", template,
                type, base + " template");
        jdbc.update("""
                insert into edms.template_versions(id, template_id, version_number, status, source_type, storage_key, published_at)
                values (?,?,1,'PUBLISHED','UPLOADED_EXCEL','templates/it.xlsx', now())""", version, template);
        jdbc.update("update edms.templates set published_version_id = ? where id = ?", version, template);
        return type;
    }

    private UUID typeWithoutTemplate(String base) throws Exception {
        String code = base + UUID.randomUUID().toString().substring(0, 4).toUpperCase(); // re-runnable on a used database
        Map<String, Object> body = new HashMap<>(Map.of("code", code, "name", code + " bulk IT type",
                "numberingPrefix", code, "numberingPadding", 4));
        return UUID.fromString(post("/document-types", body).expect(201).body().get("id").asString());
    }

    private UUID createShipment() throws Exception {
        Response customer = post("/customers", Map.of("companyName", "IT Bulk Customer " + UUID.randomUUID()))
                .expect(201);
        Response shipment = post("/shipments", Map.of(
                "customerId", customer.body().get("id").asString(),
                "vessel", "MSC BULK",
                "blNumber", "BL-" + UUID.randomUUID().toString().substring(0, 8),
                "status", "PLANNED",
                "containers", List.of(Map.of("containerNumber", "MSCU1234567", "sealNumber", "S-1",
                        "grossWeight", 20100, "netWeight", 18500)))).expect(201);
        return UUID.fromString(shipment.body().get("id").asString());
    }

    /** The consumer's own failure transition on the current attempt (no consumer runs here). */
    private void failAsTheConsumerWould(UUID document) {
        int attempt = jdbc.queryForObject("select generation_attempts from edms.generated_documents where id = ?",
                Integer.class, document);
        assertThat(generatedDocuments.markGenerationFailed(document, attempt, "IT")).as("moved to FAILED").isTrue();
        assertThat(column(document, "status")).isEqualTo("FAILED");
    }

    private Object column(UUID document, String column) {
        return jdbc.queryForObject("select " + column + " from edms.generated_documents where id = ?", Object.class,
                document);
    }

    private String snapshot(UUID document) {
        return jdbc.queryForObject("select data_snapshot::text from edms.generated_documents where id = ?",
                String.class, document);
    }

    private int documents(UUID shipment, UUID type) {
        return jdbc.queryForObject("select count(*) from edms.generated_documents where shipment_id = ?"
                + " and document_type_id = ?", Integer.class, shipment, type);
    }

    private long counter(UUID type) {
        return jdbc.queryForObject("select coalesce(sum(current_sequence), 0) from edms.numbering_configurations"
                + " where document_type_id = ?", Long.class, type);
    }

    private int outbox(UUID document) {
        return jdbc.queryForObject("select count(*) from edms.outbox_messages where aggregate_id = ?", Integer.class,
                document);
    }

    private int auditRows(UUID shipment, String action) {
        return jdbc.queryForObject("select count(*) from edms.audit_logs where entity_type = 'Shipment'"
                + " and entity_id = ? and action = ?", Integer.class, shipment.toString(), action);
    }

    private List<String> auditValues(UUID shipment, String action) {
        return jdbc.queryForList("select new_value from edms.audit_logs where entity_type = 'Shipment'"
                + " and entity_id = ? and action = ?", String.class, shipment.toString(), action);
    }

    private String auditValue(UUID shipment, String action) {
        return jdbc.queryForObject("select new_value from edms.audit_logs where entity_type = 'Shipment'"
                + " and entity_id = ? and action = ?", String.class, shipment.toString(), action);
    }
}
