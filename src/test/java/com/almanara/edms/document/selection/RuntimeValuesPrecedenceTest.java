package com.almanara.edms.document.selection;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Spec 011 CV precedence (T017): the runtime values of a bulk-created document are the shipment's custom values
 * overlaid key by key by the item's runtime values. The item wins, an explicit empty string overrides, and a null item
 * value means "not provided". The result is a fresh, mutable map owned by the document, independent of both inputs.
 *
 * <p>Pinned contract for the T019 helper: {@code RuntimeValuesPrecedence.merge(shipmentValues, itemValues)}, a static
 * method in this package taking and returning {@code Map<String, String>}; a null map behaves as an empty map. Key
 * validation, size limits and persistence are out of scope here.
 */
class RuntimeValuesPrecedenceTest {

    private static Map<String, String> mapOf(String... keyValues) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    // --- overlay ---------------------------------------------------------------------------------------------------

    @Test
    void shipmentValuesArePreservedWhenTheItemDoesNotProvideTheKey() {
        Map<String, String> result = RuntimeValuesPrecedence.merge(
                mapOf("vessel", "MV Nile", "voyage", "12"), mapOf("remark", "fragile"));

        assertThat(result).containsExactlyInAnyOrderEntriesOf(
                Map.of("vessel", "MV Nile", "voyage", "12", "remark", "fragile"));
    }

    @Test
    void itemValuesOverrideMatchingShipmentValues() {
        Map<String, String> result = RuntimeValuesPrecedence.merge(
                mapOf("vessel", "MV Nile", "voyage", "12"), mapOf("vessel", "MV Delta"));

        assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("vessel", "MV Delta", "voyage", "12"));
    }

    @Test
    void explicitEmptyStringOverridesANonEmptyShipmentValue() {
        Map<String, String> result = RuntimeValuesPrecedence.merge(
                mapOf("remark", "fragile", "voyage", "12"), mapOf("remark", ""));

        assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("remark", "", "voyage", "12"));
    }

    @Test
    void nullItemValueMeansNotProvidedAndPreservesTheShipmentValue() {
        Map<String, String> result = RuntimeValuesPrecedence.merge(
                mapOf("remark", "fragile"), mapOf("remark", null));

        assertThat(result).containsExactlyEntriesOf(Map.of("remark", "fragile"));
    }

    @Test
    void nullItemValueForAKeyTheShipmentLacksAddsNothing() {
        Map<String, String> result = RuntimeValuesPrecedence.merge(mapOf("voyage", "12"), mapOf("remark", null));

        assertThat(result).containsExactlyEntriesOf(Map.of("voyage", "12"));
    }

    // --- null and empty inputs -------------------------------------------------------------------------------------

    @Test
    void nullShipmentMapBehavesAsEmpty() {
        assertThat(RuntimeValuesPrecedence.merge(null, mapOf("remark", "fragile")))
                .containsExactlyEntriesOf(Map.of("remark", "fragile"));
    }

    @Test
    void emptyShipmentMapBehavesAsEmpty() {
        assertThat(RuntimeValuesPrecedence.merge(new HashMap<>(), mapOf("remark", "fragile")))
                .containsExactlyEntriesOf(Map.of("remark", "fragile"));
    }

    @Test
    void nullItemMapBehavesAsEmpty() {
        assertThat(RuntimeValuesPrecedence.merge(mapOf("voyage", "12"), null))
                .containsExactlyEntriesOf(Map.of("voyage", "12"));
    }

    @Test
    void emptyItemMapBehavesAsEmpty() {
        assertThat(RuntimeValuesPrecedence.merge(mapOf("voyage", "12"), new HashMap<>()))
                .containsExactlyEntriesOf(Map.of("voyage", "12"));
    }

    @Test
    void bothMapsNullOrEmptyGiveAnEmptyMap() {
        assertThat(RuntimeValuesPrecedence.merge(null, null)).isEmpty();
        assertThat(RuntimeValuesPrecedence.merge(null, new HashMap<>())).isEmpty();
        assertThat(RuntimeValuesPrecedence.merge(new HashMap<>(), null)).isEmpty();
        assertThat(RuntimeValuesPrecedence.merge(new HashMap<>(), new HashMap<>())).isEmpty();
    }

    @Test
    void immutableInputsAreAccepted() {
        Map<String, String> result = RuntimeValuesPrecedence.merge(Map.of("voyage", "12"), Map.of("remark", "x"));

        assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("voyage", "12", "remark", "x"));
    }

    // --- fresh, mutable, independent result ------------------------------------------------------------------------

    @Test
    void resultIsMutableEvenWhenBothInputsAreEmptyOrImmutable() {
        Map<String, String> fromEmpty = RuntimeValuesPrecedence.merge(null, null);
        fromEmpty.put("added", "v");
        assertThat(fromEmpty).containsEntry("added", "v");

        Map<String, String> fromImmutable = RuntimeValuesPrecedence.merge(Map.of("a", "1"), Map.of("b", "2"));
        fromImmutable.put("c", "3");
        fromImmutable.remove("a");
        assertThat(fromImmutable).containsExactlyInAnyOrderEntriesOf(Map.of("b", "2", "c", "3"));
    }

    @Test
    void resultIsAFreshInstanceNotAnInput() {
        Map<String, String> shipment = mapOf("voyage", "12");
        Map<String, String> item = mapOf("remark", "x");
        Map<String, String> onlyShipment = RuntimeValuesPrecedence.merge(shipment, null);
        Map<String, String> onlyItem = RuntimeValuesPrecedence.merge(null, item);

        assertThat(onlyShipment).isNotSameAs(shipment);
        assertThat(onlyItem).isNotSameAs(item);
    }

    @Test
    void mutatingEitherInputAfterMergingDoesNotChangeTheResult() {
        Map<String, String> shipment = mapOf("vessel", "MV Nile", "voyage", "12");
        Map<String, String> item = mapOf("vessel", "MV Delta", "remark", "x");

        Map<String, String> result = RuntimeValuesPrecedence.merge(shipment, item);
        Map<String, String> snapshot = new HashMap<>(result);

        shipment.put("voyage", "99");
        shipment.put("extra", "e");
        shipment.remove("vessel");
        item.put("remark", "changed");
        item.put("another", "a");
        item.clear();

        assertThat(result).isEqualTo(snapshot);
    }

    @Test
    void mutatingTheResultDoesNotChangeEitherInput() {
        Map<String, String> shipment = mapOf("vessel", "MV Nile", "voyage", "12");
        Map<String, String> item = mapOf("vessel", "MV Delta", "remark", "x");
        Map<String, String> shipmentBefore = new HashMap<>(shipment);
        Map<String, String> itemBefore = new HashMap<>(item);

        Map<String, String> result = RuntimeValuesPrecedence.merge(shipment, item);
        result.put("vessel", "other");
        result.put("new", "n");
        result.remove("voyage");
        result.clear();

        assertThat(shipment).isEqualTo(shipmentBefore);
        assertThat(item).isEqualTo(itemBefore);
    }

    @Test
    void mergingDoesNotMutateEitherInput() {
        Map<String, String> shipment = mapOf("vessel", "MV Nile", "voyage", "12");
        Map<String, String> item = mapOf("vessel", "MV Delta", "remark", null);
        Map<String, String> shipmentBefore = new HashMap<>(shipment);
        Map<String, String> itemBefore = new HashMap<>(item);

        RuntimeValuesPrecedence.merge(shipment, item);

        assertThat(shipment).isEqualTo(shipmentBefore);
        assertThat(item).isEqualTo(itemBefore);
    }

    @Test
    void laterShipmentChangeDoesNotAffectAnEarlierResult() {
        Map<String, String> shipment = mapOf("voyage", "12");
        Map<String, String> first = RuntimeValuesPrecedence.merge(shipment, mapOf("remark", "x"));

        shipment.put("voyage", "13");
        Map<String, String> second = RuntimeValuesPrecedence.merge(shipment, mapOf("remark", "x"));

        assertThat(first).containsEntry("voyage", "12");
        assertThat(second).containsEntry("voyage", "13");
    }
}
