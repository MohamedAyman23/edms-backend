package com.almanara.edms.shipment.dto;

import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ShipmentResponse(
    UUID id,
    String shipmentNumber,
    UUID customerId,
    String customerName,
    UUID consigneeId,
    String consigneeName,
    UUID notifyPartyId,
    String notifyPartyName,
    UUID portOfLoadingId,
    String portOfLoadingName,
    UUID portOfDischargeId,
    String portOfDischargeName,
    String placeOfDelivery,
    UUID incotermId,
    String incotermCode,
    UUID shippingTermId,
    String shippingTermName,
    UUID shippingLineId,
    String shippingLineName,
    UUID freightForwarderId,
    String freightForwarderName,
    String vessel,
    String voyage,
    String blNumber,
    String bookingReference,
    Instant shippingDate,
    Instant arrivalDate,
    String status,
    String notes,
    List<ContainerResponse> containers,
    List<GeneratedDocumentResponse> documents,
    List<GovernmentFileResponse> governmentFiles,
    boolean active,
    Instant createdAt,
    Instant updatedAt,
    String createdBy,
    String updatedBy
) {}