package com.almanara.edms.shipment.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.shipment.entity.GovernmentFile;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface GovernmentFileRepository extends BaseRepository<GovernmentFile, UUID> {

        @Query("SELECT f FROM GovernmentFile f " +
                        "WHERE f.shipment.id = :shipmentId " +
                        "AND (:fileType IS NULL OR f.fileType = :fileType) " +
                        "AND (:search IS NULL OR LOWER(f.fileName) LIKE LOWER(CONCAT('%', :search, '%')))")
        Page<GovernmentFile> findByShipmentIdWithFilters(
                        @Param("shipmentId") UUID shipmentId,
                        @Param("fileType") GovernmentFile.FileType fileType,
                        @Param("search") String search,
                        Pageable pageable);

        @Query("SELECT f FROM GovernmentFile f WHERE f.id = :id AND f.active = false")
        Optional<GovernmentFile> findDeletedById(@Param("id") UUID id);
}