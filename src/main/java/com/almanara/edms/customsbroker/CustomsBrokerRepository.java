package com.almanara.edms.customsbroker;

import com.almanara.edms.customsbroker.entity.CustomsBroker;
import com.almanara.edms.common.repository.BaseRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Repository for CustomsBroker entities.
 */
public interface CustomsBrokerRepository extends BaseRepository<CustomsBroker, UUID> {

    /**
     * Finds a customs broker by its company name.
     *
     * @param companyName the company name
     * @return Optional containing the found entity, or empty if not found
     */
    Optional<CustomsBroker> findByCompanyName(String companyName);

    /**
     * Checks whether a customs broker with the given company name exists.
     *
     * @param companyName the company name
     * @return true if exists, false otherwise
     */
    boolean existsByCompanyName(String companyName);
}