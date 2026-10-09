package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.support.EdmsApiIntegrationTest;

import tools.jackson.databind.JsonNode;

/** generated_documents.shipment_id: shipment data flows into a synced document and freezes on unsync. */
class ShipmentDocumentIT extends EdmsApiIntegrationTest {

    private UUID createPublishedDocumentType(String base) throws Exception {
        String code = base + UUID.randomUUID().toString().substring(0, 3).toUpperCase(); // re-runnable on a used database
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

    private UUID createShipment(String vessel) throws Exception {
        Response customer = post("/customers", Map.of("companyName", "IT Customer " + UUID.randomUUID()));
        customer.expect(201);
        Response shipment = post("/shipments", Map.of(
                "customerId", customer.body().get("id").asString(),
                "vessel", vessel,
                "blNumber", "BL-" + UUID.randomUUID().toString().substring(0, 8),
                "status", "PLANNED",
                "containers", List.of(
                        Map.of("containerNumber", "MSCU1234567", "sealNumber", "S-1", "grossWeight", 20100, "netWeight", 18500),
                        Map.of("containerNumber", "MSCU7654321", "sealNumber", "S-2", "grossWeight", 20510.45, "netWeight", 18530.5))));
        shipment.expect(201);
        return UUID.fromString(shipment.body().get("id").asString());
    }

    private static JsonNode table(JsonNode snapshot, String name) {
        for (JsonNode t : snapshot) {
            if (name.equals(t.get("tableName").asString())) {
                return t;
            }
        }
        return null;
    }

    @Test
    void documentLinksToShipmentAndUnsyncFreezesShipmentData() throws Exception {
        UUID typeId = createPublishedDocumentType("SHPIT");
        UUID shipmentId = createShipment("MSC ORIGINAL");

        Response created = post("/documents", Map.of(
                "documentTypeId", typeId.toString(), "format", "EXCEL", "shipmentId", shipmentId.toString()));
        created.expect(201);
        assertThat(created.body().get("shipmentId").asString()).isEqualTo(shipmentId.toString());
        assertThat(created.body().get("shipmentNumber").asString()).startsWith("SHP");
        assertThat(created.body().get("synced").asBoolean()).isTrue();
        String docId = created.body().get("id").asString();

        // An explicit selection still works, and wins over the shipment's version of the same table.
        String customerId = jdbc.queryForObject("select customer_id::text from edms.shipments where id = ?", String.class, shipmentId);
        post("/document-selections/by-document/" + docId, List.of(Map.of(
                "generatedDocumentId", docId, "tableName", "customers",
                "rowIds", List.of(customerId), "fieldNames", List.of("companyName")))).expect(200);

        // Typed-in values persist on the document, in either state
        JsonNode typed = put("/documents/" + docId + "/runtime-values", Map.of("invoiceDate", "2026-08-28")).expect(200).body();
        assertThat(typed.get("runtimeValues").get("invoiceDate").asString()).isEqualTo("2026-08-28");

        // While synced, /data is live
        assertThat(table(get("/documents/" + docId + "/data").expect(200).body(), "containers").get("rows")).hasSize(2);

        // The shipment changes while the document is still synced: the snapshot must see the new value.
        jdbc.update("update edms.shipments set vessel = 'MSC LIVE' where id = ?", shipmentId);

        Response unsynced = patch("/documents/" + docId + "/unsync?confirm=true");
        unsynced.expect(200);
        assertThat(unsynced.body().get("synced").asBoolean()).isFalse();

        JsonNode snapshot = get("/documents/" + docId + "/snapshot").body();
        assertThat(table(snapshot, "shipments").get("rows").get(0).get("vessel").asString()).isEqualTo("MSC LIVE");
        JsonNode containers = table(snapshot, "containers").get("rows");
        assertThat(containers).hasSize(2);
        assertThat(containers.get(0).get("containerNumber").asString()).startsWith("MSCU");
        JsonNode customerRow = table(snapshot, "customers").get("rows").get(0);
        assertThat(customerRow.propertyNames()).containsExactly("companyName"); // the selection's fields, not the full row
        assertThat(table(snapshot, "consignees")).isNull(); // shipment has none

        // GET /data is the single read for an editor: frozen now, with the exporter company alongside
        JsonNode data = get("/documents/" + docId + "/data").expect(200).body();
        assertThat(table(data, "shipments").get("rows").get(0).get("vessel").asString()).isEqualTo("MSC LIVE");

        // After unsync, later shipment changes no longer reach the document.
        jdbc.update("update edms.shipments set vessel = 'MSC AFTER UNSYNC' where id = ?", shipmentId);
        JsonNode again = get("/documents/" + docId + "/snapshot").body();
        assertThat(table(again, "shipments").get("rows").get(0).get("vessel").asString()).isEqualTo("MSC LIVE");

        // A frozen document can't be re-pointed at another shipment.
        UUID other = createShipment("MSC OTHER");
        Response repoint = put("/documents/" + docId, Map.of(
                "documentTypeId", typeId.toString(), "shipmentId", other.toString()));
        assertThat(repoint.status()).isGreaterThanOrEqualTo(400);
    }

    @Test
    void documentWithoutShipmentStillWorksFromSelectionsAlone() throws Exception {
        UUID typeId = createPublishedDocumentType("NOSHP");
        Response created = post("/documents", Map.of("documentTypeId", typeId.toString(), "format", "EXCEL"));
        created.expect(201);
        assertThat(created.body().get("shipmentId").isNull()).isTrue();
        patch("/documents/" + created.body().get("id").asString() + "/unsync?confirm=true").expect(200);
    }

    @Test
    void unknownShipmentIsRejected() throws Exception {
        UUID typeId = createPublishedDocumentType("BADSH");
        Response created = post("/documents", Map.of(
                "documentTypeId", typeId.toString(), "format", "EXCEL", "shipmentId", UUID.randomUUID().toString()));
        created.expect(404);
    }
}
