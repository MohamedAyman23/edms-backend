package com.almanara.edms.shipment.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.almanara.edms.shipment.dto.ShipmentRequest;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.enums.ShipmentStatus;

/** B4: PUT must never touch the shipment status; status changes go through PATCH /{id}/status only. */
class ShipmentMapperUpdateTest {

    private final ShipmentMapper mapper = new ShipmentMapperImpl(mock(ContainerMapper.class));

    @ParameterizedTest
    @EnumSource(value = ShipmentStatus.class,
            names = { "PLANNED", "CONFIRMED", "IN_TRANSIT", "ARRIVED", "DELIVERED", "CANCELLED" })
    void omittedStatusKeepsTheCurrentStatusIncludingTerminalOnes(ShipmentStatus current) {
        Shipment shipment = existing(current);

        mapper.updateEntityFromRequest(request(null), shipment);

        assertThat(shipment.getStatus()).isEqualTo(current);
    }

    @ParameterizedTest
    @ValueSource(strings = { "DELIVERED", "cancelled", "CONFIRMED", "not-a-status", "" })
    void aSuppliedStatusIsNeverApplied(String requested) {
        Shipment shipment = existing(ShipmentStatus.PLANNED);

        mapper.updateEntityFromRequest(request(requested), shipment);

        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.PLANNED);
    }

    @Test
    void aTerminalShipmentCannotBeReopenedByPut() {
        Shipment shipment = existing(ShipmentStatus.DELIVERED);

        mapper.updateEntityFromRequest(request("PLANNED"), shipment);

        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
    }

    @Test
    void ordinaryFieldsStillUpdate() {
        Shipment shipment = existing(ShipmentStatus.IN_TRANSIT);

        mapper.updateEntityFromRequest(request(null), shipment);

        assertThat(shipment.getVessel()).isEqualTo("MV New");
        assertThat(shipment.getVoyage()).isEqualTo("V-2");
        assertThat(shipment.getPlaceOfDelivery()).isEqualTo("Alexandria");
        assertThat(shipment.getNotes()).isEqualTo("updated notes");
        assertThat(shipment.getShippingDate()).isEqualTo(Instant.parse("2026-11-01T00:00:00Z"));
        assertThat(shipment.getArrivalDate()).isEqualTo(Instant.parse("2026-11-20T00:00:00Z"));
    }

    static Shipment existing(ShipmentStatus status) {
        Shipment shipment = new Shipment();
        shipment.setShipmentNumber("SHP-26-10-001");
        shipment.setStatus(status);
        shipment.setVessel("MV Old");
        shipment.setVoyage("V-1");
        shipment.setNotes("old notes");
        return shipment;
    }

    static ShipmentRequest request(String status) {
        return new ShipmentRequest(null, java.util.UUID.randomUUID(), null, null, null, null, "Alexandria", null,
                null, null, null, "MV New", "V-2", null, null, Instant.parse("2026-11-01T00:00:00Z"),
                Instant.parse("2026-11-20T00:00:00Z"), status, "updated notes", null, null, null);
    }
}
