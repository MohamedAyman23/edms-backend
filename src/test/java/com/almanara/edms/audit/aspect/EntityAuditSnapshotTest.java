package com.almanara.edms.audit.aspect;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.almanara.edms.customer.entity.Customer;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.security.entity.User;
import com.almanara.edms.shipment.entity.Container;
import com.almanara.edms.shipment.entity.Shipment;

import tools.jackson.databind.json.JsonMapper;

/** BR-041: the audit "before" state is a flat scalar snapshot, never an entity graph. */
class EntityAuditSnapshotTest {

    @Test
    void aShipmentWithBidirectionalRelationsBecomesAFlatMapOfScalarsAndForeignKeys() {
        UUID customerId = UUID.randomUUID();
        Customer customer = new Customer();
        customer.setId(customerId);
        Shipment shipment = new Shipment();
        shipment.setId(UUID.randomUUID());
        shipment.setShipmentNumber("SHP-1");
        shipment.setVessel("MSC AURORA");
        shipment.setCustomer(customer);
        shipment.setVersion(3L);
        shipment.setCreatedAt(Instant.parse("2026-10-10T10:00:00Z"));
        // the cycles that made raw serialization recurse until the stack overflowed
        Container container = new Container();
        container.setShipment(shipment);
        shipment.getContainers().add(container);
        GeneratedDocument document = new GeneratedDocument();
        document.setShipment(shipment);
        shipment.getDocuments().add(document);

        Map<String, Object> snapshot = EntityAuditSnapshot.of(shipment);

        assertThat(snapshot).containsEntry("shipmentNumber", "SHP-1").containsEntry("vessel", "MSC AURORA")
                .containsEntry("customerId", customerId).containsEntry("version", 3L)
                .containsEntry("active", true).containsKey("status").containsKey("id");
        assertThat(snapshot).doesNotContainKeys("containers", "documents", "governmentFiles", "customer");
        assertThat(snapshot.values()).allSatisfy(value -> {
            if (value != null) {
                assertThat(value).isNotInstanceOf(Collection.class).isNotInstanceOf(Map.class)
                        .isNotInstanceOf(com.almanara.edms.common.entity.BaseEntity.class);
            }
        });
        // it serializes (the failure being fixed) and holds no nested objects
        String json = JsonMapper.builder().build().writeValueAsString(snapshot);
        assertThat(json).contains("\"vessel\":\"MSC AURORA\"").contains("\"customerId\"").doesNotContain("[{");
    }

    @Test
    void numbersEnumsAndTimesAreKeptAsTheyAre() {
        Container container = new Container();
        container.setContainerNumber("MSCU1234567");
        container.setGrossWeight(new BigDecimal("20100.50"));

        Map<String, Object> snapshot = EntityAuditSnapshot.of(container);

        assertThat(snapshot).containsEntry("containerNumber", "MSCU1234567")
                .containsEntry("grossWeight", new BigDecimal("20100.50")).containsEntry("userStatus",
                        container.getUserStatus());
    }

    @Test
    void secretsAreNotRecordedNotEvenRedacted() {
        User user = new User();
        user.setUsername("jane");
        user.setPasswordHash("$2a$10$abcdefghijklmnopqrstuv");

        Map<String, Object> snapshot = EntityAuditSnapshot.of(user);

        assertThat(snapshot).containsEntry("username", "jane").doesNotContainKey("passwordHash");
        assertThat(snapshot.toString()).doesNotContain("$2a$10$abcdefghijklmnopqrstuv");
    }

    @Test
    void nothingBeforeTheChangeIsNull() {
        assertThat(EntityAuditSnapshot.of(null)).isNull();
    }
}
