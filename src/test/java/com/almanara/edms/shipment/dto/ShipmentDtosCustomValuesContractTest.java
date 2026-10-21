package com.almanara.edms.shipment.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Spec 011 CV (T016): the shipment's custom values are a separate sub-resource. {@code ShipmentRequest} and {@code
 * ShipmentResponse}, the latter being what the {@code shipment} and {@code shipmentList} caches hold, carry no custom
 * values, so adding the column neither changes the cached response nor lets an ordinary shipment {@code PUT}
 * overwrite them.
 */
class ShipmentDtosCustomValuesContractTest {

    @Test
    void shipmentRequestHasNoCustomValuesComponent() {
        assertThat(names(ShipmentRequest.class)).noneMatch(ShipmentDtosCustomValuesContractTest::mentionsCustom);
        assertThat(types(ShipmentRequest.class)).doesNotContain(Map.class);
    }

    @Test
    void shipmentResponseTheCachedTypeHasNoCustomValuesComponent() {
        assertThat(names(ShipmentResponse.class)).noneMatch(ShipmentDtosCustomValuesContractTest::mentionsCustom);
        assertThat(types(ShipmentResponse.class)).doesNotContain(Map.class);
    }

    @Test
    void shipmentRequestKeepsItsTwentyTwoComponents() {
        assertThat(ShipmentRequest.class.getRecordComponents()).hasSize(22);
    }

    private static boolean mentionsCustom(String name) {
        return name.toLowerCase().contains("custom") && !name.equalsIgnoreCase("customerId")
                && !name.equalsIgnoreCase("customerName");
    }

    private static List<String> names(Class<? extends Record> type) {
        return Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).toList();
    }

    private static List<Class<?>> types(Class<? extends Record> type) {
        return Arrays.stream(type.getRecordComponents()).<Class<?>>map(RecordComponent::getType).toList();
    }
}
