package com.almanara.edms.certificatetype;

import com.almanara.edms.certificatetype.entity.CertificateType;
import com.almanara.edms.common.repository.BaseRepository;

import java.util.Optional;
import java.util.UUID;

public interface CertificateTypeRepository extends BaseRepository<CertificateType, UUID> {

    /**
     * Finds a certificate type by its unique name.
     *
     * @param name the name to search for
     * @return Optional containing the found entity, or empty if not found
     */
    Optional<CertificateType> findByName(String name);

    /**
     * Checks whether a certificate type with the given name exists.
     *
     * @param name the name to check
     * @return true if exists, false otherwise
     */
    boolean existsByName(String name);

}