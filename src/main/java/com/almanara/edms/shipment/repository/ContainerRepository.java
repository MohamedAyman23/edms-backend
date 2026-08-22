package com.almanara.edms.shipment.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.shipment.entity.Container;

import java.util.List;
import java.util.UUID;

/**
 * Repository for Container entities.
 */
public interface ContainerRepository extends BaseRepository<Container, UUID> {

    /**
     * Finds all containers belonging to a given shipment.
     *
     * @param shipmentId the shipment ID
     * @return list of containers
     */
    List<Container> findByShipmentId(UUID shipmentId);

    /**
     * Deletes all containers belonging to a given shipment.
     * Used during shipment update to replace containers.
     *
     * @param shipmentId the shipment ID
     */
    void deleteByShipmentId(UUID shipmentId);
}