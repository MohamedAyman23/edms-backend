package com.almanara.edms.shipment.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.document.generated.GeneratedDocumentFileNames;
import com.almanara.edms.document.generated.dto.GeneratedDocumentResponse;
import com.almanara.edms.document.generated.entity.GeneratedDocument;
import com.almanara.edms.shipment.dto.GovernmentFileResponse;
import com.almanara.edms.shipment.dto.ShipmentRequest;
import com.almanara.edms.shipment.dto.ShipmentResponse;
import com.almanara.edms.shipment.entity.GovernmentFile;
import com.almanara.edms.shipment.entity.Shipment;
import com.almanara.edms.shipment.enums.ShipmentStatus;
import org.mapstruct.InjectionStrategy;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.Named;

import java.util.List;
import java.util.Set;

@Mapper(componentModel = "spring", uses = { ContainerMapper.class,
        GovernmentFileMapper.class }, injectionStrategy = InjectionStrategy.CONSTRUCTOR)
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
    @Mapping(target = "documents", source = "documents", qualifiedByName = "toDocumentResponseList")
    @Mapping(target = "governmentFiles", source = "governmentFiles", qualifiedByName = "toGovFileResponseList")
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
    @Mapping(target = "governmentFiles", ignore = true)
    @Mapping(target = "status", source = "status", qualifiedByName = "toStatus")
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "customValues", ignore = true)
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
    @Mapping(target = "governmentFiles", ignore = true)
    // Status changes go only through PATCH /{id}/status (the transition graph lives in ShipmentService).
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    // Number changes are validated and applied by ShipmentService.update; a request that omits it must not
    // null out the stored (NOT NULL) number.
    @Mapping(target = "shipmentNumber", ignore = true)
    @Mapping(target = "customValues", ignore = true)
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

    @Named("toDocumentResponseList")
    default List<GeneratedDocumentResponse> toDocumentResponseList(Set<GeneratedDocument> documents) {
        if (documents == null)
            return List.of();
        return documents.stream()
                .filter(doc -> doc.isActive())
                .map(doc -> new GeneratedDocumentResponse(
                        doc.getId(),
                        doc.getDocumentNumber(),
                        doc.getDocumentType().getId(),
                        doc.getDocumentType().getCode(),
                        doc.getDocumentType().getName(),
                        doc.getTemplateVersion() != null ? doc.getTemplateVersion().getId() : null,
                        doc.getShipment() != null ? doc.getShipment().getId() : null,
                        doc.getShipment() != null ? doc.getShipment().getShipmentNumber() : null,
                        doc.getStatus().name(),
                        doc.getFileName(),
                        doc.getStorageKey(),
                        doc.getFileSize(),
                        doc.getMimeType(),
                        doc.getDocumentVersion(),
                        doc.isSynced(),
                        doc.getRuntimeValues(),
                        doc.isActive(),
                        doc.getCreatedAt(),
                        doc.getUpdatedAt(),
                        doc.getCreatedBy(),
                        doc.getUpdatedBy(),
                        GeneratedDocumentFileNames.of(doc)))
                .toList();
    }

    @Named("toGovFileResponseList")
    default List<GovernmentFileResponse> toGovFileResponseList(List<GovernmentFile> files) {
        if (files == null)
            return List.of();
        return files.stream()
                .filter(f -> f.isActive())
                .map(f -> new GovernmentFileResponse(
                        f.getId(),
                        f.getShipment().getId(),
                        f.getFileName(),
                        f.getFileType().name(),
                        f.getMimeType(),
                        f.getFileSize(),
                        f.getDescription(),
                        null,
                        f.isActive(),
                        f.getCreatedAt(),
                        f.getUpdatedAt(),
                        f.getCreatedBy(),
                        f.getUpdatedBy()))
                .toList();
    }
}