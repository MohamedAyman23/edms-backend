package com.almanara.edms.shipment.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.shipment.entity.ShipmentDocumentSelection;

public interface ShipmentDocumentSelectionRepository extends BaseRepository<ShipmentDocumentSelection, UUID> {

    /** The shipment's saved rows with their document types loaded (one query; callers may be outside a session). */
    @Query("SELECT s FROM ShipmentDocumentSelection s JOIN FETCH s.documentType WHERE s.shipment.id = :shipmentId")
    List<ShipmentDocumentSelection> findByShipmentId(@Param("shipmentId") UUID shipmentId);
}
