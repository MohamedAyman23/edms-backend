package com.almanara.edms.document.generated;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.support.EdmsApiIntegrationTest;

import tools.jackson.databind.JsonNode;

/**
 * BR-006 / spec 009 FR-013: {@code generated_documents.shipment_id} is the single authoritative shipment-document link.
 * Every entry point (document create/update {@code shipmentId}, {@code POST/DELETE /shipments/{id}/documents/{docId}},
 * shipment create/update {@code documentIds}) reads and writes it, the legacy {@code shipment_documents} table is
 * neither read nor written, and a document linked to a different shipment is a 409, never moved.
 */
class ShipmentDocumentLinkIT extends EdmsApiIntegrationTest {

    // ------------------------------------------------------------ attach / detach endpoints

    @Test
    void attachingThroughTheShipmentEndpointSetsTheDocumentsShipmentAndNotTheLegacyTable() throws Exception {
        UUID shipment = createShipment();
        UUID doc = createDocument(null);

        post("/shipments/" + shipment + "/documents/" + doc, null).expect(200);

        assertThat(shipmentIdOf(doc)).isEqualTo(shipment);
        assertThat(get("/documents/" + doc).expect(200).body().get("shipmentId").asString())
                .isEqualTo(shipment.toString());
        assertThat(documentIdsOf(shipment)).containsExactly(doc.toString());
        assertThat(legacyLinks(doc)).isZero();
        // the document now renders shipment data (the resolver reads shipment_id)
        assertThat(tableNames(get("/documents/" + doc + "/data").expect(200).body())).contains("shipments");
    }

    @Test
    void aDocumentCreatedWithAShipmentIsInTheShipmentsDocumentList() throws Exception {
        UUID shipment = createShipment();
        assertThat(documentIdsOf(shipment)).isEmpty(); // cached

        UUID doc = createDocument(shipment);

        assertThat(documentIdsOf(shipment)).containsExactly(doc.toString()); // the document-side change evicted it
        assertThat(legacyLinks(doc)).isZero();
    }

    @Test
    void attachingTheSameShipmentAgainIsASuccessfulNoOp() throws Exception {
        UUID shipment = createShipment();
        UUID doc = createDocument(shipment);

        post("/shipments/" + shipment + "/documents/" + doc, null).expect(200);

        assertThat(shipmentIdOf(doc)).isEqualTo(shipment);
        assertThat(documentIdsOf(shipment)).containsExactly(doc.toString());
    }

    @Test
    void attachingADocumentLinkedToAnotherShipmentIs409AndChangesNothing() throws Exception {
        UUID first = createShipment();
        UUID second = createShipment();
        UUID doc = createDocument(first);

        post("/shipments/" + second + "/documents/" + doc, null).expect(409);

        assertThat(shipmentIdOf(doc)).isEqualTo(first);
        assertThat(documentIdsOf(second)).isEmpty();
        assertThat(documentIdsOf(first)).containsExactly(doc.toString());
    }

    @Test
    void aDocumentCannotBeMovedByUpdatingItsShipmentId() throws Exception {
        UUID first = createShipment();
        UUID second = createShipment();
        UUID doc = createDocument(first);

        put("/documents/" + doc, Map.of("documentTypeId", typeIdOf(doc).toString(), "shipmentId", second.toString()))
                .expect(409);

        assertThat(shipmentIdOf(doc)).isEqualTo(first);
    }

    @Test
    void updatingADocumentWithItsCurrentShipmentIsANoOp() throws Exception {
        UUID shipment = createShipment();
        UUID doc = createDocument(shipment);

        put("/documents/" + doc, Map.of("documentTypeId", typeIdOf(doc).toString(), "shipmentId", shipment.toString()))
                .expect(200);

        assertThat(shipmentIdOf(doc)).isEqualTo(shipment);
    }

    @Test
    void detachingClearsTheDocumentsShipment() throws Exception {
        UUID shipment = createShipment();
        UUID doc = createDocument(shipment);

        delete("/shipments/" + shipment + "/documents/" + doc).expect(200);

        assertThat(shipmentIdOf(doc)).isNull();
        assertThat(documentIdsOf(shipment)).isEmpty();
        assertThat(get("/documents/" + doc).expect(200).body().get("shipmentId").isNull()).isTrue();
    }

    @Test
    void detachingADocumentNotLinkedToThisShipmentIs404() throws Exception {
        UUID shipment = createShipment();
        UUID other = createShipment();
        UUID doc = createDocument(other);

        delete("/shipments/" + shipment + "/documents/" + doc).expect(404);
        delete("/shipments/" + shipment + "/documents/" + createDocument(null)).expect(404);

        assertThat(shipmentIdOf(doc)).isEqualTo(other);
    }

    @Test
    void unknownOrInactiveDocumentsAre404() throws Exception {
        UUID shipment = createShipment();
        UUID gone = createDocument(null);
        jdbc.update("update edms.generated_documents set is_active = false, version = version + 1 where id = ?", gone);

        post("/shipments/" + shipment + "/documents/" + UUID.randomUUID(), null).expect(404);
        post("/shipments/" + shipment + "/documents/" + gone, null).expect(404);
    }

    @Test
    void linkChangesNeedASyncedDraftDocument() throws Exception {
        UUID shipment = createShipment();
        UUID other = createShipment();

        // attach: unsynced, or past DRAFT -> 409, nothing linked
        UUID unsynced = createDocument(null);
        patch("/documents/" + unsynced + "/unsync?confirm=true").expect(200);
        post("/shipments/" + shipment + "/documents/" + unsynced, null).expect(409);
        assertThat(shipmentIdOf(unsynced)).isNull();

        UUID completed = createDocument(null);
        setStatus(completed, "COMPLETED");
        post("/shipments/" + shipment + "/documents/" + completed, null).expect(409);
        assertThat(shipmentIdOf(completed)).isNull();

        // detach: the same rule, link unchanged
        UUID linkedThenFrozen = createDocument(shipment);
        patch("/documents/" + linkedThenFrozen + "/unsync?confirm=true").expect(200);
        delete("/shipments/" + shipment + "/documents/" + linkedThenFrozen).expect(409);
        assertThat(shipmentIdOf(linkedThenFrozen)).isEqualTo(shipment);

        UUID linkedThenCompleted = createDocument(other);
        setStatus(linkedThenCompleted, "COMPLETED");
        delete("/shipments/" + other + "/documents/" + linkedThenCompleted).expect(409);
        assertThat(shipmentIdOf(linkedThenCompleted)).isEqualTo(other);

        // re-linking the same shipment stays a no-op whatever the state
        post("/shipments/" + other + "/documents/" + linkedThenCompleted, null).expect(200);
    }

    // ------------------------------------------------------------ shipment create / update with documentIds

    @Test
    void creatingAShipmentWithDocumentIdsLinksThemThroughShipmentId() throws Exception {
        UUID a = createDocument(null);
        UUID b = createDocument(null);

        UUID shipment = createShipment(List.of(a, b));

        assertThat(shipmentIdOf(a)).isEqualTo(shipment);
        assertThat(shipmentIdOf(b)).isEqualTo(shipment);
        assertThat(documentIdsOf(shipment)).containsExactlyInAnyOrder(a.toString(), b.toString());
        assertThat(legacyLinks(a) + legacyLinks(b)).isZero();
    }

    @Test
    void creatingAShipmentWithADocumentLinkedElsewhereIs409AndCreatesNothing() throws Exception {
        UUID taken = createDocument(createShipment());
        String bl = "BL-" + UUID.randomUUID().toString().substring(0, 8);

        post("/shipments", shipmentBody(bl, List.of(taken))).expect(409);

        assertThat(jdbc.queryForObject("select count(*) from edms.shipments where bl_number = ?", Integer.class, bl))
                .isZero();
    }

    @Test
    void updatingAShipmentReplacesItsActiveDocumentLinksAtomically() throws Exception {
        UUID a = createDocument(null);
        UUID b = createDocument(null);
        UUID c = createDocument(null);
        UUID shipment = createShipment(List.of(a, b));

        updateShipment(shipment, List.of(b, c)).expect(200);

        assertThat(shipmentIdOf(a)).isNull(); // omitted -> detached
        assertThat(shipmentIdOf(b)).isEqualTo(shipment); // kept
        assertThat(shipmentIdOf(c)).isEqualTo(shipment); // attached
        assertThat(documentIdsOf(shipment)).containsExactlyInAnyOrder(b.toString(), c.toString());
        assertThat(legacyLinks(a) + legacyLinks(b) + legacyLinks(c)).isZero();
    }

    @Test
    void updatingAShipmentWithoutDocumentIdsLeavesItsLinksAndAnEmptyListDetachesAll() throws Exception {
        UUID a = createDocument(null);
        UUID shipment = createShipment(List.of(a));

        updateShipment(shipment, null).expect(200);
        assertThat(shipmentIdOf(a)).isEqualTo(shipment);

        updateShipment(shipment, List.of()).expect(200);
        assertThat(shipmentIdOf(a)).isNull();
        assertThat(documentIdsOf(shipment)).isEmpty();
    }

    @Test
    void aFailingReplaceAllChangesNothing() throws Exception {
        UUID a = createDocument(null);
        UUID shipment = createShipment(List.of(a));
        UUID taken = createDocument(createShipment());

        updateShipment(shipment, List.of(taken)).expect(409); // would detach a and attach the foreign document

        assertThat(shipmentIdOf(a)).isEqualTo(shipment);
        assertThat(shipmentIdOf(taken)).isNotEqualTo(shipment);
    }

    @Test
    void replaceAllLeavesInactiveLinkedDocumentsLinkedAndUnlisted() throws Exception {
        UUID a = createDocument(null);
        UUID shipment = createShipment(List.of(a));
        delete("/documents/" + a).expect(204); // soft-deleted, still linked

        updateShipment(shipment, List.of()).expect(200);

        assertThat(shipmentIdOf(a)).isEqualTo(shipment);
        assertThat(documentIdsOf(shipment)).isEmpty();
    }

    // ------------------------------------------------------------ derived reads

    @Test
    void theShipmentDeleteGuardSeesDocumentsLinkedFromTheDocumentSide() throws Exception {
        UUID shipment = createShipment();
        createDocument(shipment);

        delete("/shipments/" + shipment).expect(409);
    }

    @Test
    void shipmentsAndDocumentsStayOptional() throws Exception {
        UUID shipment = createShipment();
        UUID doc = createDocument(null);

        assertThat(documentIdsOf(shipment)).isEmpty();
        assertThat(shipmentIdOf(doc)).isNull();
        delete("/shipments/" + shipment).expect(204);
    }

    // ------------------------------------------------------------ helpers

    private UUID createShipment() throws Exception {
        return createShipment(null);
    }

    private UUID createShipment(List<UUID> documentIds) throws Exception {
        Response created = post("/shipments", shipmentBody("BL-" + UUID.randomUUID().toString().substring(0, 8),
                documentIds));
        created.expect(201);
        return UUID.fromString(created.body().get("id").asString());
    }

    private Map<String, Object> shipmentBody(String bl, List<UUID> documentIds) throws Exception {
        java.util.HashMap<String, Object> body = new java.util.HashMap<>();
        body.put("customerId", customerId());
        body.put("vessel", "MSC LINK");
        body.put("blNumber", bl);
        body.put("status", "PLANNED");
        if (documentIds != null) {
            body.put("documentIds", documentIds.stream().map(UUID::toString).toList());
        }
        return body;
    }

    private Response updateShipment(UUID shipment, List<UUID> documentIds) throws Exception {
        String customer = jdbc.queryForObject("select customer_id::text from edms.shipments where id = ?",
                String.class, shipment);
        java.util.HashMap<String, Object> body = new java.util.HashMap<>();
        body.put("customerId", customer);
        body.put("vessel", "MSC LINK");
        if (documentIds != null) {
            body.put("documentIds", documentIds.stream().map(UUID::toString).toList());
        }
        return put("/shipments/" + shipment, body);
    }

    private String customerId() throws Exception {
        Response customer = post("/customers", Map.of("companyName", "IT Customer " + UUID.randomUUID()));
        customer.expect(201);
        return customer.body().get("id").asString();
    }

    private UUID createDocument(UUID shipmentId) throws Exception {
        java.util.HashMap<String, Object> body = new java.util.HashMap<>();
        body.put("documentTypeId", documentTypeId().toString());
        body.put("format", "EXCEL");
        if (shipmentId != null) {
            body.put("shipmentId", shipmentId.toString());
        }
        Response created = post("/documents", body);
        created.expect(201);
        return UUID.fromString(created.body().get("id").asString());
    }

    private UUID cachedType;

    private UUID documentTypeId() throws Exception {
        if (cachedType != null) {
            return cachedType;
        }
        String code = "LNK" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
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
        cachedType = typeId;
        return typeId;
    }

    private UUID typeIdOf(UUID doc) {
        return jdbc.queryForObject("select document_type_id from edms.generated_documents where id = ?", UUID.class,
                doc);
    }

    private UUID shipmentIdOf(UUID doc) {
        return jdbc.queryForObject("select shipment_id from edms.generated_documents where id = ?", UUID.class, doc);
    }

    private long legacyLinks(UUID doc) {
        return jdbc.queryForObject("select count(*) from edms.shipment_documents where document_id = ?", Long.class,
                doc);
    }

    private void setStatus(UUID doc, String status) {
        jdbc.update("update edms.generated_documents set status = ?, version = version + 1 where id = ?", status, doc);
    }

    private List<String> documentIdsOf(UUID shipment) throws Exception {
        JsonNode documents = get("/shipments/" + shipment).expect(200).body().get("documents");
        java.util.ArrayList<String> ids = new java.util.ArrayList<>();
        if (documents != null) {
            documents.forEach(d -> ids.add(d.get("id").asString()));
        }
        return ids;
    }

    private static List<String> tableNames(JsonNode data) {
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        data.forEach(t -> names.add(t.get("tableName").asString()));
        return names;
    }
}
