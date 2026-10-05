package com.almanara.edms.shipment.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ShipmentRequest(
    @Size(max = 50) String shipmentNumber,
    @NotNull UUID customerId,
    UUID consigneeId,
    UUID notifyPartyId,
    UUID portOfLoadingId,
    UUID portOfDischargeId,
    @Size(max = 200) String placeOfDelivery,
    UUID incotermId,
    UUID shippingTermId,
    UUID shippingLineId,
    UUID freightForwarderId,
    @Size(max = 100) String vessel,
    @Size(max = 50) String voyage,
    @Size(max = 100) String blNumber,
    @Size(max = 100) String bookingReference,
    Instant shippingDate,
    Instant arrivalDate,
    String status,
    String notes,
    List<ContainerRequest> containers,
    List<UUID> attachContainerIds,
    List<UUID> documentIds
) {}