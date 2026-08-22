package com.almanara.edms.document.numbering;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface NumberingConfigurationRepository extends BaseRepository<NumberingConfiguration, UUID> {

    Optional<NumberingConfiguration> findByDocumentTypeCode(String documentTypeCode);

    Optional<NumberingConfiguration> findByDocumentTypeId(UUID documentTypeId);

    boolean existsByDocumentTypeId(UUID documentTypeId);

    /**
     * Atomically increment the current sequence.
     * Uses database-level locking to guarantee consistency.
     */
    @Modifying
    @Query("UPDATE NumberingConfiguration nc SET nc.currentSequence = nc.currentSequence + 1 " +
            "WHERE nc.id = :id")
    int incrementSequence(@Param("id") UUID id);
}