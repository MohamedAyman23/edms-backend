package com.almanara.edms.document.engine.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.almanara.edms.order.entity.Order;
import com.almanara.edms.shipment.entity.Shipment;

import jakarta.persistence.EntityManager;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.ManagedType;
import jakarta.persistence.metamodel.Metamodel;

/**
 * Spec 011 FX-02 (AUD-02, decision D-B): shipment custom values are not document data. They are absent from the
 * shipment's basic fields (so from resolve() output, bulk snapshots and the template field list) and cannot be
 * requested as a field; the same column name on another entity is unaffected.
 */
class DataFetcherExcludedFieldsTest {

    private final DataFetcherService service = new DataFetcherService();
    private final Metamodel metamodel = mock(Metamodel.class);

    @BeforeEach
    void entityManager() {
        EntityManager entityManager = mock(EntityManager.class);
        when(entityManager.getMetamodel()).thenReturn(metamodel);
        ReflectionTestUtils.setField(service, "entityManager", entityManager);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void attributes(Class<?> entityClass, String... names) {
        ManagedType type = mock(ManagedType.class);
        Set<Attribute> attributes = new LinkedHashSet<>();
        for (String name : names) {
            Attribute attribute = mock(Attribute.class);
            when(attribute.getName()).thenReturn(name);
            when(type.getAttribute(name)).thenReturn(attribute);
            attributes.add(attribute);
        }
        when(type.getAttributes()).thenReturn(attributes);
        when(metamodel.managedType(entityClass)).thenReturn(type);
    }

    @Test
    void shipmentBasicFieldsLeaveOutCustomValues() {
        attributes(Shipment.class, "shipmentNumber", "customValues", "active");

        assertThat(service.getBasicFields(Shipment.class)).containsExactly("active", "shipmentNumber");
    }

    @Test
    void anotherEntityKeepsAColumnOfTheSameName() {
        attributes(Order.class, "orderNumber", "customValues");

        assertThat(service.getBasicFields(Order.class)).containsExactly("customValues", "orderNumber");
    }

    @Test
    void customValuesCannotBeRequestedAsAShipmentField() {
        attributes(Shipment.class, "shipmentNumber", "customValues");

        assertThatThrownBy(() -> service.validateFieldNames("shipments", List.of("shipmentNumber", "customValues")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown field 'customValues' on Shipment");
        assertThatThrownBy(() -> service.fetchData(Shipment.class, List.of(UUID.randomUUID()),
                List.of("customValues")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown field 'customValues' on Shipment");
    }
}
