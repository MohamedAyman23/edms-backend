package com.almanara.edms.shipment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.cache.annotation.CacheEvict;

import com.almanara.edms.audit.service.AuditLogService;
import com.almanara.edms.common.exception.BadRequestException;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.repository.ShipmentRepository;

/**
 * Spec 011 CV (T014): a shipment's custom values, the {@code Map<String,String>} that seeds the runtime values of the
 * documents generated for it. {@code PUT} replaces the whole map (it never merges), within bounds, under the shipment
 * row lock, and audits keys and a digest only. Nothing but the shipment's own value column ever changes; master data
 * is never created or edited. Keys and values are stored exactly as given.
 *
 * <p>Conventions followed: a missing or inactive shipment is a {@link ResourceNotFoundException}, as in {@code
 * ShipmentService.lockOrThrow}; the audit row is {@code ("Shipment", id, "CUSTOM_VALUES_UPDATE", before, after)} with
 * the {@code DocumentDataAuditSummary.ofRuntimeValues} summaries, as {@code
 * GeneratedDocumentService.updateRuntimeValues} writes for runtime values.
 */
class ShipmentCustomValuesServiceTest {

    private static final String SECRET = "S3CRET-VALUE-123";

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final ShipmentCustomValuesService service = new ShipmentCustomValuesService(shipments, audit);

    private final UUID shipmentId = UUID.randomUUID();
    private Shipment shipment;
    private Customer customer;

    @BeforeEach
    void anActiveShipment() {
        shipment = new Shipment();
        shipment.setId(shipmentId);
        customer = mock(Customer.class);
        shipment.setCustomer(customer);
        when(shipments.findByIdForUpdate(shipmentId)).thenReturn(Optional.of(shipment));
        when(shipments.findById(shipmentId)).thenReturn(Optional.of(shipment));
        when(shipments.findPlainById(shipmentId)).thenReturn(Optional.of(shipment));
    }

    // ---- GET ----

    @Test
    void getReturnsTheStoredValuesAsACopy() {
        shipment.setCustomValues(Map.of("consigneeRef", "ABC-1", "notes", "fragile"));

        Map<String, String> values = service.get(shipmentId);

        assertThat(values).containsExactlyInAnyOrderEntriesOf(Map.of("consigneeRef", "ABC-1", "notes", "fragile"));
        assertThat(values).isNotSameAs(shipment.getCustomValues());
    }

    @Test
    void getOfAShipmentWithNoValuesIsAnEmptyMap() {
        assertThat(service.get(shipmentId)).isEmpty();
    }

    @Test
    void getNeverLocksWritesOrAudits() {
        service.get(shipmentId);

        verify(shipments, never()).findByIdForUpdate(any());
        verify(shipments, never()).save(any());
        verifyNoInteractions(audit);
    }

    @Test
    void getOfAMissingOrInactiveShipmentIsNotFound() {
        when(shipments.findById(shipmentId)).thenReturn(Optional.empty());
        when(shipments.findPlainById(shipmentId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(shipmentId)).isInstanceOf(ResourceNotFoundException.class);

        shipment.setActive(false);
        when(shipments.findById(shipmentId)).thenReturn(Optional.of(shipment));
        when(shipments.findPlainById(shipmentId)).thenReturn(Optional.of(shipment));
        assertThatThrownBy(() -> service.get(shipmentId)).isInstanceOf(ResourceNotFoundException.class);
    }

    // ---- PUT: replace, not merge ----

    @Test
    void putReplacesTheWholeMapAndNeverMerges() {
        shipment.setCustomValues(Map.of("a", "1", "b", "2"));

        Map<String, String> stored = service.replace(shipmentId, Map.of("b", "3", "c", "4"));

        assertThat(shipment.getCustomValues()).containsExactlyInAnyOrderEntriesOf(Map.of("b", "3", "c", "4"));
        assertThat(shipment.getCustomValues()).doesNotContainKey("a");
        assertThat(stored).containsExactlyInAnyOrderEntriesOf(Map.of("b", "3", "c", "4"));
    }

    @Test
    void putStoresACopyThatLaterChangesToTheRequestMapDoNotTouch() {
        Map<String, String> request = new HashMap<>(Map.of("a", "1"));

        service.replace(shipmentId, request);
        request.put("a", "changed");
        request.put("extra", "x");

        assertThat(shipment.getCustomValues()).containsExactlyEntriesOf(Map.of("a", "1"));
    }

    @Test
    void anEmptyMapIsAnIntentionalClear() {
        shipment.setCustomValues(Map.of("a", "1", "b", "2"));

        Map<String, String> stored = service.replace(shipmentId, Map.of());

        assertThat(shipment.getCustomValues()).isEmpty();
        assertThat(stored).isEmpty();
        verify(audit).logAction(eq("Shipment"), eq(shipmentId.toString()), eq("CUSTOM_VALUES_UPDATE"), any(), any());
    }

    @Test
    void keysAndValuesAreStoredExactlyAsGivenWithoutTrimmingOrChangingCase() {
        Map<String, String> request = new LinkedHashMap<>();
        request.put(" padded key ", "  padded value  ");
        request.put("MixedCase", "Line1\nLine2\t");
        request.put("empty", "");

        service.replace(shipmentId, request);

        assertThat(shipment.getCustomValues()).containsExactlyInAnyOrderEntriesOf(request);
    }

    @Test
    void anExplicitEmptyStringValueIsAccepted() {
        service.replace(shipmentId, Map.of("note", ""));

        assertThat(shipment.getCustomValues()).containsEntry("note", "");
    }

    @Test
    void replaceEvictsTheShipmentCaches() throws Exception {
        Method replace = ShipmentCustomValuesService.class.getMethod("replace", UUID.class, Map.class);

        CacheEvict evict = replace.getAnnotation(CacheEvict.class);

        assertThat(evict).isNotNull();
        assertThat(evict.value()).contains("shipmentList", "shipment");
        assertThat(evict.allEntries()).isTrue();
    }

    // ---- PUT: bounds (400 before any database lookup) ----

    @Test
    void exactlyOneHundredEntriesAreAccepted() {
        service.replace(shipmentId, entries(100));

        assertThat(shipment.getCustomValues()).hasSize(100);
    }

    @Test
    void oneHundredAndOneEntriesAreRejected() {
        assertRejected(entries(101));
    }

    @Test
    void aKeyOfOneHundredCharactersIsAcceptedAndOneOfOneHundredAndOneIsRejected() {
        service.replace(shipmentId, Map.of("k".repeat(100), "v"));
        assertThat(shipment.getCustomValues()).containsKey("k".repeat(100));
        clearInvocations(shipments, audit);

        assertRejected(Map.of("k".repeat(101), "v"));
    }

    @Test
    void aValueOfOneThousandCharactersIsAcceptedAndOneOfOneThousandAndOneIsRejected() {
        service.replace(shipmentId, Map.of("key", "v".repeat(1000)));
        assertThat(shipment.getCustomValues().get("key")).hasSize(1000);
        clearInvocations(shipments, audit);

        assertRejected(Map.of("key", "v".repeat(1001)));
    }

    @Test
    void blankAndWhitespaceOnlyKeysAreRejected() {
        assertRejected(Map.of("", "v"));
        assertRejected(Map.of(" ", "v"));
        assertRejected(Map.of("\t\n ", "v"));
    }

    @Test
    void aNullKeyIsRejected() {
        Map<String, String> request = new HashMap<>();
        request.put(null, "v");

        assertRejected(request);
    }

    @Test
    void aNullValueIsRejected() {
        Map<String, String> request = new HashMap<>();
        request.put("key", null);

        assertRejected(request);
    }

    @Test
    void aNullMapIsRejected() {
        assertRejected(null);
    }

    @Test
    void oneBadEntryRejectsTheWholeRequestAndLeavesTheStoredValuesAlone() {
        shipment.setCustomValues(Map.of("keep", "me"));
        Map<String, String> request = new HashMap<>();
        request.put("good", "value");
        request.put("bad", null);

        assertRejected(request);

        assertThat(shipment.getCustomValues()).containsExactlyEntriesOf(Map.of("keep", "me"));
    }

    private void assertRejected(Map<String, String> values) {
        assertThatThrownBy(() -> service.replace(shipmentId, values)).isInstanceOf(BadRequestException.class);
        // validation comes first: no lookup, no lock, no write, no audit
        verifyNoInteractions(audit);
        verify(shipments, never()).findByIdForUpdate(any());
        verify(shipments, never()).findById(any());
        verify(shipments, never()).save(any());
    }

    // ---- PUT: locking and 404 ----

    @Test
    void putLocksTheShipmentRowBeforeChangingValuesOrAuditing() {
        service.replace(shipmentId, Map.of("a", "1"));

        InOrder order = inOrder(shipments, audit);
        order.verify(shipments).findByIdForUpdate(shipmentId);
        order.verify(audit).logAction(anyString(), anyString(), anyString(), any(), any());
        verify(shipments, never()).findById(any());
        verify(shipments, never()).findPlainById(any());
    }

    @Test
    void putOfAMissingOrInactiveShipmentIsNotFoundAndChangesNothing() {
        when(shipments.findByIdForUpdate(shipmentId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.replace(shipmentId, Map.of("a", "1")))
                .isInstanceOf(ResourceNotFoundException.class);

        shipment.setActive(false);
        shipment.setCustomValues(Map.of("keep", "me"));
        when(shipments.findByIdForUpdate(shipmentId)).thenReturn(Optional.of(shipment));
        assertThatThrownBy(() -> service.replace(shipmentId, Map.of("a", "1")))
                .isInstanceOf(ResourceNotFoundException.class);

        assertThat(shipment.getCustomValues()).containsExactlyEntriesOf(Map.of("keep", "me"));
        verifyNoInteractions(audit);
    }

    // ---- PUT: audit (keys and a digest, never values) ----

    @Test
    void theAuditRowUsesTheRuntimeValuesSummaryOfTheOldAndNewMaps() throws Exception {
        Map<String, String> before = Map.of("old", "old-" + SECRET);
        Map<String, String> after = Map.of("zeta", "z-" + SECRET, "alpha", "a-" + SECRET);
        shipment.setCustomValues(before);

        service.replace(shipmentId, after);

        ArgumentCaptor<Object> oldSummary = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> newSummary = ArgumentCaptor.forClass(Object.class);
        verify(audit).logAction(org.mockito.ArgumentMatchers.eq("Shipment"),
                org.mockito.ArgumentMatchers.eq(shipmentId.toString()),
                org.mockito.ArgumentMatchers.eq("CUSTOM_VALUES_UPDATE"), oldSummary.capture(), newSummary.capture());
        assertThat(oldSummary.getValue()).isEqualTo(summaryOf(before));
        assertThat(newSummary.getValue()).isEqualTo(summaryOf(after));
    }

    @Test
    void theAuditSummaryHoldsSortedKeysAndASha256DigestOnly() {
        shipment.setCustomValues(Map.of("old", "v"));

        service.replace(shipmentId, Map.of("zeta", "z", "alpha", "a"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> newSummary = ArgumentCaptor.captor();
        verify(audit).logAction(anyString(), anyString(), anyString(), any(), newSummary.capture());
        Map<String, Object> summary = newSummary.getValue();
        assertThat(summary).containsOnlyKeys("keys", "sha256");
        assertThat(summary.get("keys")).isEqualTo(new java.util.TreeSet<>(java.util.List.of("alpha", "zeta")));
        assertThat((String) summary.get("sha256")).matches("[0-9a-f]{64}");
    }

    @Test
    void noRawValueEverReachesTheAuditLog() {
        shipment.setCustomValues(Map.of("old", "old-" + SECRET));

        service.replace(shipmentId, Map.of("new", "new-" + SECRET));

        ArgumentCaptor<Object> oldSummary = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> newSummary = ArgumentCaptor.forClass(Object.class);
        verify(audit).logAction(anyString(), anyString(), anyString(), oldSummary.capture(), newSummary.capture());
        assertThat(String.valueOf(oldSummary.getValue())).doesNotContain(SECRET);
        assertThat(String.valueOf(newSummary.getValue())).doesNotContain(SECRET);
    }

    @Test
    void theDigestChangesWhenAValueChangesEvenThoughTheKeysDoNot() {
        shipment.setCustomValues(Map.of("same", "value-one"));

        service.replace(shipmentId, Map.of("same", "value-two"));

        ArgumentCaptor<Map<String, Object>> oldSummary = ArgumentCaptor.captor();
        ArgumentCaptor<Map<String, Object>> newSummary = ArgumentCaptor.captor();
        verify(audit).logAction(anyString(), anyString(), anyString(), oldSummary.capture(), newSummary.capture());
        assertThat(oldSummary.getValue().get("keys")).isEqualTo(newSummary.getValue().get("keys"));
        assertThat(oldSummary.getValue().get("sha256")).isNotEqualTo(newSummary.getValue().get("sha256"));
    }

    // ---- PUT: nothing but the shipment's value column changes ----

    @Test
    void putTouchesNoMasterDataAndNothingElseOnTheShipment() {
        shipment.setShipmentNumber("SHP-1");

        service.replace(shipmentId, Map.of("a", "1"));

        verifyNoInteractions(customer);
        assertThat(shipment.getCustomer()).isSameAs(customer);
        assertThat(shipment.getShipmentNumber()).isEqualTo("SHP-1");
        verify(shipments).findByIdForUpdate(shipmentId);
        verify(shipments, atMost(1)).save(shipment);
        verifyNoMoreInteractions(shipments);
    }

    // ---- helpers ----

    private static Map<String, String> entries(int count) {
        Map<String, String> map = new LinkedHashMap<>();
        IntStream.range(0, count).forEach(i -> map.put("key-" + i, "value-" + i));
        return map;
    }

    /** What {@code DocumentDataAuditSummary.ofRuntimeValues} returns: called by reflection, it is package-private. */
    private static Object summaryOf(Map<String, String> values) throws Exception {
        Method method = Class.forName("com.almanara.edms.document.generated.DocumentDataAuditSummary")
                .getDeclaredMethod("ofRuntimeValues", Map.class);
        method.setAccessible(true);
        return method.invoke(null, values);
    }
}
