package com.almanara.edms.incoterm;

import com.almanara.edms.incoterm.entity.Incoterm;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Repository for Incoterm entities.
 */
public interface IncotermRepository extends BaseRepository<Incoterm, UUID> {

    /**
     * Finds an incoterm by its code.
     *
     * @param code the incoterm code (e.g., "FOB")
     * @return Optional containing the found entity, or empty if not found
     */
    Optional<Incoterm> findByCode(String code);

    /**
     * Finds an incoterm by its name.
     *
     * @param name the incoterm name
     * @return Optional containing the found entity, or empty if not found
     */
    Optional<Incoterm> findByName(String name);

    /**
     * Checks whether an incoterm with the given code exists.
     *
     * @param code the incoterm code
     * @return true if exists, false otherwise
     */
    boolean existsByCode(String code);

    /**
     * Checks whether an incoterm with the given name exists.
     *
     * @param name the incoterm name
     * @return true if exists, false otherwise
     */
    boolean existsByName(String name);

    /**
     * Checks if the incoterm is referenced in any active shipment.
     * Used during deletion to prevent deleting an incoterm that is still in use.
     *
     * @param incotermId the incoterm ID
     * @return true if there is at least one active shipment with this incoterm
     */
    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END " +
            "FROM Shipment s " +
            "WHERE s.incoterm.id = :incotermId AND s.active = true")
    boolean hasActiveShipments(@Param("incotermId") UUID incotermId);
}