package com.almanara.edms.shipment.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.almanara.edms.document.engine.dto.SelectionRequest;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 011 bulk generation (T020): the request constraints (Bean Validation only) and the JSON contract of the
 * request and response records. This does not test HTTP: the 400 mapping is owned by the controller test (T031), and
 * the service re-validates the items it takes from the saved selection or the defaults (T028/T030).
 */
class ShipmentBulkGenerationDtoValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    // ---- items bounds ----

    @Test
    void absentItemsMeansTheSavedSelectionOrDefaultsAndIsValid() {
        assertThat(validator.validate(new ShipmentBulkGenerationRequest(null))).isEmpty();
    }

    @Test
    void emptyItemsAreRejected() {
        assertThat(paths(request(List.of()))).containsExactly("items");
    }

    @Test
    void fiftyDistinctItemsAreValid() {
        assertThat(validator.validate(request(distinctItems(50)))).isEmpty();
    }

    @Test
    void fiftyOneItemsAreRejected() {
        assertThat(paths(request(distinctItems(51)))).containsExactly("items");
    }

    // ---- distinct document types ----

    @Test
    void duplicateDocumentTypeIdsAreRejected() {
        UUID id = UUID.randomUUID();
        assertThat(paths(request(List.of(item(id), item(UUID.randomUUID()), item(id)))))
                .containsExactly("items");
    }

    @Test
    void duplicatesDifferingOnlyInOtherOptionsAreStillDuplicates() {
        UUID id = UUID.randomUUID();
        ShipmentBulkItemRequest first = new ShipmentBulkItemRequest(id, "EXCEL", true, null, Map.of("a", "1"), null);
        ShipmentBulkItemRequest second = new ShipmentBulkItemRequest(id, "WORD", false, null, null, null);
        assertThat(paths(request(List.of(first, second)))).containsExactly("items");
    }

    @Test
    void itemsWithMissingTypeIdsAreNotReportedAsDuplicatesOfEachOther() {
        // Two missing ids are two "documentTypeId must not be null" violations, not a duplicate.
        assertThat(paths(request(List.of(item(null), item(null)))))
                .containsExactlyInAnyOrder("items[0].documentTypeId", "items[1].documentTypeId");
    }

    // ---- element constraints ----

    @Test
    void aNullItemIsRejected() {
        List<ShipmentBulkItemRequest> items = new ArrayList<>();
        items.add(item(UUID.randomUUID()));
        items.add(null);
        assertThat(paths(request(items))).containsExactly("items[1].<list element>");
    }

    @Test
    void aMissingDocumentTypeIdIsRejected() {
        assertThat(paths(request(List.of(item(null))))).containsExactly("items[0].documentTypeId");
    }

    @Test
    void aFormatLongerThanTenCharactersIsRejected() {
        ShipmentBulkItemRequest item = new ShipmentBulkItemRequest(UUID.randomUUID(), "x".repeat(11), false, null,
                null, null);
        assertThat(paths(request(List.of(item)))).containsExactly("items[0].format");
    }

    @Test
    void anAbsentSelectionsListIsValid() {
        assertThat(validator.validate(request(List.of(item(UUID.randomUUID()))))).isEmpty();
    }

    @Test
    void aMalformedNestedSelectionIsRejected() {
        SelectionRequest bad = new SelectionRequest("", List.of(), List.of());
        ShipmentBulkItemRequest item = new ShipmentBulkItemRequest(UUID.randomUUID(), null, false, null, null,
                List.of(bad));
        assertThat(paths(request(List.of(item)))).containsExactly("items[0].selections[0].tableName");
    }

    // ---- JSON contract ----

    @Test
    void aDocumentedRequestBodyDeserializes() throws Exception {
        UUID typeId = UUID.randomUUID();
        UUID signatureId = UUID.randomUUID();
        String body = """
                {"items":[{"documentTypeId":"%s","format":"EXCEL","wantsPdf":true,"signatureId":"%s",
                  "runtimeValues":{"k":"v"},
                  "selections":[{"tableName":"customers","rowIds":[],"fieldNames":["name"]}]}]}
                """.formatted(typeId, signatureId);

        ShipmentBulkGenerationRequest request = JSON.readValue(body, ShipmentBulkGenerationRequest.class);

        assertThat(request.items()).hasSize(1);
        ShipmentBulkItemRequest item = request.items().get(0);
        assertThat(item.documentTypeId()).isEqualTo(typeId);
        assertThat(item.format()).isEqualTo("EXCEL");
        assertThat(item.wantsPdf()).isTrue();
        assertThat(item.signatureId()).isEqualTo(signatureId);
        assertThat(item.runtimeValues()).containsEntry("k", "v");
        assertThat(item.selections()).hasSize(1);
        assertThat(validator.validate(request)).isEmpty();
    }

    @Test
    void anOmittedWantsPdfBecomesFalse() throws Exception {
        ShipmentBulkItemRequest item = readItem("{\"documentTypeId\":\"" + UUID.randomUUID() + "\"}");
        assertThat(item.wantsPdf()).isFalse();
    }

    @Test
    void anExplicitNullWantsPdfBecomesFalse() throws Exception {
        ShipmentBulkItemRequest item = readItem(
                "{\"documentTypeId\":\"" + UUID.randomUUID() + "\",\"wantsPdf\":null}");
        assertThat(item.wantsPdf()).isFalse();
    }

    @Test
    void wantsPdfTrueStaysTrue() throws Exception {
        ShipmentBulkItemRequest item = readItem(
                "{\"documentTypeId\":\"" + UUID.randomUUID() + "\",\"wantsPdf\":true}");
        assertThat(item.wantsPdf()).isTrue();
    }

    @Test
    void anEmptyBodyObjectMeansNoItems() throws Exception {
        ShipmentBulkGenerationRequest request = JSON.readValue("{}", ShipmentBulkGenerationRequest.class);
        assertThat(request.items()).isNull();
        assertThat(validator.validate(request)).isEmpty();
    }

    @Test
    void theItemResultHasExactlyTheFourteenDocumentedFields() throws Exception {
        ShipmentBulkItemResult result = new ShipmentBulkItemResult(UUID.randomUUID(), "INV", BulkItemOutcome.QUEUED,
                false, UUID.randomUUID(), "INV-1", "PROCESSING", 1, Instant.parse("2026-10-12T10:00:00Z"), "admin",
                BulkOrigin.BULK, false, List.of(), null);

        JsonNode json = JSON.valueToTree(new ShipmentBulkGenerationResponse(UUID.randomUUID(), List.of(result)));

        assertThat(json.propertyNames()).containsExactlyInAnyOrder("shipmentId", "items");
        JsonNode item = json.get("items").get(0);
        assertThat(item.propertyNames()).containsExactlyInAnyOrder("documentTypeId", "documentTypeCode", "outcome",
                "retryable", "documentId", "documentNumber", "documentStatus", "attempt", "createdAt", "createdBy",
                "origin", "refreshed", "ignoredOptions", "reason");
        assertThat(item.get("outcome").asString()).isEqualTo("QUEUED");
        assertThat(item.get("origin").asString()).isEqualTo("BULK");
        assertThat(item.get("ignoredOptions").isArray()).isTrue();
    }

    @Test
    void ignoredOptionsIsNeverNull() {
        ShipmentBulkItemResult result = new ShipmentBulkItemResult(UUID.randomUUID(), "INV",
                BulkItemOutcome.REJECTED, false, null, null, null, null, null, null, null, false, null,
                "NO_TEMPLATE");

        assertThat(result.ignoredOptions()).isNotNull().isEmpty();
        assertThat(result.documentId()).isNull();
        assertThat(result.attempt()).isNull();
        assertThat(result.origin()).isNull();
        assertThat(result.refreshed()).isFalse();
    }

    @Test
    void theOutcomeAndOriginEnumsHaveExactlyTheDocumentedConstants() {
        assertThat(names(BulkItemOutcome.values())).containsExactly("QUEUED", "REQUEUED", "IN_PROGRESS",
                "ALREADY_EXISTS", "REJECTED", "FAILED_TO_QUEUE");
        assertThat(names(BulkOrigin.values())).containsExactly("BULK", "OTHER");
    }

    // ---- helpers ----

    private static ShipmentBulkItemRequest readItem(String itemJson) throws Exception {
        return JSON.readValue("{\"items\":[" + itemJson + "]}", ShipmentBulkGenerationRequest.class).items().get(0);
    }

    private static ShipmentBulkGenerationRequest request(List<ShipmentBulkItemRequest> items) {
        return new ShipmentBulkGenerationRequest(items);
    }

    private static ShipmentBulkItemRequest item(UUID documentTypeId) {
        return new ShipmentBulkItemRequest(documentTypeId, null, false, null, null, null);
    }

    private static List<ShipmentBulkItemRequest> distinctItems(int count) {
        return IntStream.range(0, count).mapToObj(i -> item(UUID.randomUUID())).toList();
    }

    private static Set<String> paths(ShipmentBulkGenerationRequest request) {
        Set<ConstraintViolation<ShipmentBulkGenerationRequest>> violations = validator.validate(request);
        return violations.stream().map(v -> v.getPropertyPath().toString())
                .collect(java.util.stream.Collectors.toSet());
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }
}
