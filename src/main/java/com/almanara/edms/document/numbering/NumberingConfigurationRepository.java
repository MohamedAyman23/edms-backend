package com.almanara.edms.document.numbering;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.document.numbering.entity.NumberingConfiguration;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface NumberingConfigurationRepository extends BaseRepository<NumberingConfiguration, UUID> {

    Optional<NumberingConfiguration> findByDocumentTypeCode(String documentTypeCode);

    Optional<NumberingConfiguration> findByDocumentTypeId(UUID documentTypeId);

    boolean existsByDocumentTypeId(UUID documentTypeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT nc FROM NumberingConfiguration nc " +
            "WHERE nc.documentType.code = :code AND nc.active = true AND nc.documentType.active = true")
    Optional<NumberingConfiguration> findForUpdateByDocumentTypeCode(@Param("code") String code);

    /** Counter row for a type whether or not it is currently active (a cleared scheme deactivates it). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT nc FROM NumberingConfiguration nc WHERE nc.documentType.id = :documentTypeId")
    Optional<NumberingConfiguration> findForUpdateByDocumentTypeId(@Param("documentTypeId") UUID documentTypeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT nc FROM NumberingConfiguration nc WHERE nc.id = :id AND nc.active = true")
    Optional<NumberingConfiguration> findForUpdateById(@Param("id") UUID id);
}
