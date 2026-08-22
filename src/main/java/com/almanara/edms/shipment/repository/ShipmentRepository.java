package com.almanara.edms.shipment.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.shipment.entity.Shipment;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Repository for Shipment entities.
 */
public interface ShipmentRepository extends BaseRepository<Shipment, UUID> {

        /**
         * Finds a shipment by its unique shipment number.
         *
         * @param shipmentNumber the shipment number
         * @return Optional containing the found shipment, or empty if not found
         */
        Optional<Shipment> findByShipmentNumber(String shipmentNumber);

        /**
         * Checks if a shipment with the given number exists.
         *
         * @param shipmentNumber the shipment number
         * @return true if exists, false otherwise
         */
        boolean existsByShipmentNumber(String shipmentNumber);

        /**
         * Checks if the shipment has any active containers.
         * Used in deletion validation.
         *
         * @param shipmentId the shipment ID
         * @return true if there is at least one active container
         */
        @Query("SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END " +
                        "FROM Container c WHERE c.shipment.id = :shipmentId AND c.active = true")
        boolean hasActiveContainers(@Param("shipmentId") UUID shipmentId);

        /**
         * Checks if the shipment has any linked active generated documents.
         * Used in deletion validation.
         *
         * @param shipmentId the shipment ID
         * @return true if there is at least one active linked document
         */
        @Query("SELECT CASE WHEN COUNT(d) > 0 THEN true ELSE false END " +
                        "FROM Shipment s JOIN s.documents d WHERE s.id = :shipmentId AND d.active = true")
        boolean hasActiveDocuments(@Param("shipmentId") UUID shipmentId);
}