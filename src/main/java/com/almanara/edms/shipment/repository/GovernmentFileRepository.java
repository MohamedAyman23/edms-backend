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
}