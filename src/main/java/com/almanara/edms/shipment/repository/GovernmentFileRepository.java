package com.almanara.edms.shipment.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.shipment.entity.GovernmentFile;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface GovernmentFileRepository extends BaseRepository<GovernmentFile, UUID> {

        @Query("SELECT f FROM GovernmentFile f WHERE f.id = :id AND f.active = false")
        Optional<GovernmentFile> findDeletedById(@Param("id") UUID id);

        /** Locks every file row of the shipment, active or not, for the rest of the transaction (Shipment purge). */
        @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
        @Query("SELECT f FROM GovernmentFile f WHERE f.shipment.id = :shipmentId ORDER BY f.id")
        java.util.List<GovernmentFile> findAllByShipmentIdForUpdate(@Param("shipmentId") UUID shipmentId);

        /** Whether any government file row, active or not, still references this storage object. */
        boolean existsByStorageKey(String storageKey);

        /** Locks the file row, active or not, for the rest of the transaction (GF-03: rename, delete and purge). */
        @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
        @Query("SELECT f FROM GovernmentFile f WHERE f.id = :id")
        Optional<GovernmentFile> findByIdForUpdate(@Param("id") UUID id);
}