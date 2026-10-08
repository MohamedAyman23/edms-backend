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
     * Forgets the counter period so the next number starts a fresh period.
     * current_period is only read and written by native SQL (see
     * NumberingService.NEXT_SEQUENCE_SQL), so it is not mapped on the entity.
     */
    @Modifying
    @Query(value = "UPDATE numbering_configurations SET current_period = NULL WHERE id = :id", nativeQuery = true)
    int clearCurrentPeriod(@Param("id") UUID id);
}