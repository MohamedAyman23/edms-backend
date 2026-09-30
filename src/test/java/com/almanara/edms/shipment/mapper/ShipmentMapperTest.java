package com.almanara.edms.shipment.mapper;

import com.almanara.edms.shipment.dto.ShipmentRequest;
import com.almanara.edms.shipment.dto.ShipmentResponse;
import com.almanara.edms.shipment.entity.Shipment;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Round-trip coverage for the B/L number and booking reference shipment fields.
 */
class ShipmentMapperTest {

    private final ShipmentMapper mapper = new ShipmentMapperImpl(new ContainerMapperImpl());
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private static ShipmentRequest request(String blNumber, String bookingReference) {
        return new ShipmentRequest(
                null, UUID.randomUUID(), null, null, null, null, null, null, null, null, null,
                "MSC AURORA", "V123", blNumber, bookingReference,
                null, null, null, null, null, null, null);
    }

    @Test
    void createMapsBlNumberAndBookingReference() {
        Shipment shipment = mapper.toEntity(request("MEDU1234567", "BK-998877"));

        assertThat(shipment.getBlNumber()).isEqualTo("MEDU1234567");
        assertThat(shipment.getBookingReference()).isEqualTo("BK-998877");
    }

    @Test
    void createAllowsBothFieldsToBeOmitted() {
        ShipmentRequest request = request(null, null);

        assertThat(validator.validate(request)).isEmpty();
        Shipment shipment = mapper.toEntity(request);
        assertThat(shipment.getBlNumber()).isNull();
        assertThat(shipment.getBookingReference()).isNull();
    }

    @Test
    void updateSetsFieldsOnceKnown() {
        Shipment shipment = mapper.toEntity(request(null, "BK-998877"));

        mapper.updateEntityFromRequest(request("MEDU1234567", "BK-998877"), shipment);

        assertThat(shipment.getBlNumber()).isEqualTo("MEDU1234567");
        assertThat(shipment.getBookingReference()).isEqualTo("BK-998877");
    }

    @Test
    void updateKeepsShipmentNumberWhenRequestOmitsIt() {
        Shipment shipment = mapper.toEntity(request(null, null));
        shipment.setShipmentNumber("SHP-260930-001");

        mapper.updateEntityFromRequest(request("MEDU1234567", null), shipment);

        assertThat(shipment.getShipmentNumber()).isEqualTo("SHP-260930-001");
    }

    @Test
    void responseIncludesBothFields() {
        Shipment shipment = new Shipment();
        shipment.setShipmentNumber("SHP-260930-001");
        shipment.setBlNumber("MEDU1234567");
        shipment.setBookingReference("BK-998877");

        ShipmentResponse response = mapper.toResponse(shipment);

        assertThat(response.blNumber()).isEqualTo("MEDU1234567");
        assertThat(response.bookingReference()).isEqualTo("BK-998877");
    }

    @Test
    void rejectsValuesLongerThanColumn() {
        String tooLong = "X".repeat(101);

        Set<ConstraintViolation<ShipmentRequest>> violations = validator.validate(request(tooLong, tooLong));

        assertThat(violations)
                .extracting(v -> v.getPropertyPath().toString())
                .containsExactlyInAnyOrder("blNumber", "bookingReference");
    }
}
