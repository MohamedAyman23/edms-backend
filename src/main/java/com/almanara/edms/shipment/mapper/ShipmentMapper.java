package com.almanara.edms.shipment.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.shipment.dto.ShipmentRequest;
import com.almanara.edms.shipment.dto.ShipmentResponse;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.enums.ShipmentStatus;

import org.mapstruct.InjectionStrategy;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.Named;

import com.almanara.edms.document.generated.GeneratedDocumentMapper;

/**
 * Mapper for Shipment entities.
 */
@Mapper(componentModel = "spring", uses = { ContainerMapper.class, GeneratedDocumentMapper.class }, injectionStrategy = InjectionStrategy.CONSTRUCTOR)
public interface ShipmentMapper extends EntityMapper<Shipment, ShipmentResponse, ShipmentRequest> {

    @Override
    @Mapping(target = "customerId", source = "customer.id")
    @Mapping(target = "customerName", source = "customer.companyName")
    @Mapping(target = "consigneeId", source = "consignee.id")
    @Mapping(target = "consigneeName", source = "consignee.consigneeName")
    @Mapping(target = "notifyPartyId", source = "notifyParty.id")
    @Mapping(target = "notifyPartyName", source = "notifyParty.notifyPartyName")
    @Mapping(target = "portOfLoadingId", source = "portOfLoading.id")
    @Mapping(target = "portOfLoadingName", source = "portOfLoading.name")
    @Mapping(target = "portOfDischargeId", source = "portOfDischarge.id")
    @Mapping(target = "portOfDischargeName", source = "portOfDischarge.name")
    @Mapping(target = "incotermId", source = "incoterm.id")
    @Mapping(target = "incotermCode", source = "incoterm.code")
    @Mapping(target = "shippingTermId", source = "shippingTerm.id")
    @Mapping(target = "shippingTermName", source = "shippingTerm.name")
    @Mapping(target = "shippingLineId", source = "shippingLine.id")
    @Mapping(target = "shippingLineName", source = "shippingLine.companyName")
    @Mapping(target = "freightForwarderId", source = "freightForwarder.id")
    @Mapping(target = "freightForwarderName", source = "freightForwarder.companyName")
    ShipmentResponse toResponse(Shipment entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "customer", ignore = true)
    @Mapping(target = "consignee", ignore = true)
    @Mapping(target = "notifyParty", ignore = true)
    @Mapping(target = "portOfLoading", ignore = true)
    @Mapping(target = "portOfDischarge", ignore = true)
    @Mapping(target = "incoterm", ignore = true)
    @Mapping(target = "shippingTerm", ignore = true)
    @Mapping(target = "shippingLine", ignore = true)
    @Mapping(target = "freightForwarder", ignore = true)
    @Mapping(target = "containers", ignore = true)
    @Mapping(target = "documents", ignore = true)
    @Mapping(target = "status", source = "status", qualifiedByName = "toStatus")
    Shipment toEntity(ShipmentRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "customer", ignore = true)
    @Mapping(target = "consignee", ignore = true)
    @Mapping(target = "notifyParty", ignore = true)
    @Mapping(target = "portOfLoading", ignore = true)
    @Mapping(target = "portOfDischarge", ignore = true)
    @Mapping(target = "incoterm", ignore = true)
    @Mapping(target = "shippingTerm", ignore = true)
    @Mapping(target = "shippingLine", ignore = true)
    @Mapping(target = "freightForwarder", ignore = true)
    @Mapping(target = "containers", ignore = true)
    @Mapping(target = "documents", ignore = true)
    @Mapping(target = "status", source = "status", qualifiedByName = "toStatus")
    void updateEntityFromRequest(ShipmentRequest request, @MappingTarget Shipment entity);

    @Named("toStatus")
    default ShipmentStatus toStatus(String status) {
        if (status == null)
            return ShipmentStatus.PLANNED;
        try {
            return ShipmentStatus.valueOf(status.toUpperCase());
        } catch (IllegalArgumentException e) {
            return ShipmentStatus.PLANNED;
        }
    }
}