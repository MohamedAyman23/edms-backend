package com.almanara.edms.shipment.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.shipment.entity.Shipment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ShipmentRepository extends BaseRepository<Shipment, UUID> {

        Optional<Shipment> findByShipmentNumber(String shipmentNumber);

        boolean existsByShipmentNumber(String shipmentNumber);

        @Query("SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END " +
                        "FROM Container c WHERE c.shipment.id = :shipmentId AND c.active = true")
        boolean hasActiveContainers(@Param("shipmentId") UUID shipmentId);

        @Query("SELECT CASE WHEN COUNT(d) > 0 THEN true ELSE false END " +
                        "FROM Shipment s JOIN s.documents d WHERE s.id = :shipmentId AND d.active = true")
        boolean hasActiveDocuments(@Param("shipmentId") UUID shipmentId);

        /**
         * Override the standard findById to load all associations in a single query.
         */
        @Override
        @EntityGraph(attributePaths = {
                        "containers",
                        "containers.containerType",
                        "documents"
        })
        Optional<Shipment> findById(UUID id);

        /**
         * Paginated list with all associations loaded via EntityGraph.
         * This overrides the method from JpaSpecificationExecutor.
         */
        @Override
        @EntityGraph(attributePaths = {
                        "containers",
                        "containers.containerType",
                        "documents"
        })
        Page<Shipment> findAll(@Param("spec") Specification<Shipment> spec, Pageable pageable);
}