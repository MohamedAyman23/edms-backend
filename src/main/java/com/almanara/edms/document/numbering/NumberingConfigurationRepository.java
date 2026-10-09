package com.almanara.edms.document.numbering;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NumberingConfigurationRepository extends BaseRepository<NumberingConfiguration, UUID> {

    Optional<NumberingConfiguration> findByDocumentTypeCode(String documentTypeCode);

    Optional<NumberingConfiguration> findByDocumentTypeId(UUID documentTypeId);

    boolean existsByDocumentTypeId(UUID documentTypeId);

    List<NumberingConfiguration> findByDocumentTypeIdIn(Collection<UUID> documentTypeIds);

    /**
     * Lookups that take the configuration row lock until the transaction ends, so a scheme change reads the counter
     * after any in-flight allocation commits (the issued-series guard must not pass on a stale counter).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT nc FROM NumberingConfiguration nc WHERE nc.id = :id")
    Optional<NumberingConfiguration> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT nc FROM NumberingConfiguration nc WHERE nc.documentType.id = :documentTypeId")
    Optional<NumberingConfiguration> findByDocumentTypeIdForUpdate(@Param("documentTypeId") UUID documentTypeId);

    /**
     * Forgets the counter period so the next number starts a fresh period.
     * current_period is only read and written by native SQL (see
     * NumberingService.NEXT_SEQUENCE_SQL), so it is not mapped on the entity.
     */
    @Modifying
    @Query(value = "UPDATE numbering_configurations SET current_period = NULL WHERE id = :id", nativeQuery = true)
    int clearCurrentPeriod(@Param("id") UUID id);
}