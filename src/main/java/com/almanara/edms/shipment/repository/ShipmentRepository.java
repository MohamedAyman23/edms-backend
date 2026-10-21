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
                        "FROM GeneratedDocument d WHERE d.shipment.id = :shipmentId AND d.active = true")
        boolean hasActiveDocuments(@Param("shipmentId") UUID shipmentId);

        /**
         * Locks the shipment row for the rest of the transaction. Every path that changes a document's link to this
         * shipment takes it before reading the shipment's links, so concurrent link changes on one shipment queue up.
         */
        @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
        @Query("SELECT s FROM Shipment s WHERE s.id = :id")
        Optional<Shipment> findByIdForUpdate(@Param("id") UUID id);

        /**
         * The shipment row alone, without the entity graph {@link #findById} loads (containers, their types and every
         * document). For callers that only need the shipment's own links, such as the table names it contributes;
         * its lazy collections load on demand inside the caller's transaction.
         */
        @Query("SELECT s FROM Shipment s WHERE s.id = :id")
        Optional<Shipment> findPlainById(@Param("id") UUID id);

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