package com.almanara.edms.freightforwarder;

import com.almanara.edms.freightforwarder.entity.FreightForwarder;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Repository for FreightForwarder entities.
 */
public interface FreightForwarderRepository extends BaseRepository<FreightForwarder, UUID> {

    /**
     * Finds a freight forwarder by its company name.
     *
     * @param companyName the company name
     * @return Optional containing the found entity, or empty if not found
     */
    Optional<FreightForwarder> findByCompanyName(String companyName);

    /**
     * Finds a freight forwarder by its email address.
     *
     * @param email the email address
     * @return Optional containing the found entity, or empty if not found
     */
    Optional<FreightForwarder> findByEmail(String email);

    // Inactive (soft-deleted) rows may share an email with an active one: prefer the active row, never fail on two.
    Optional<FreightForwarder> findFirstByEmailOrderByActiveDescCreatedAtAsc(String email);

    boolean existsByEmailAndActiveTrueAndIdNot(String email, UUID id);

    boolean existsByEmailAndActiveTrue(String email);

    /**
     * Checks whether a freight forwarder with the given company name exists.
     *
     * @param companyName the company name
     * @return true if exists, false otherwise
     */
    boolean existsByCompanyName(String companyName);

    /**
     * Checks whether a freight forwarder with the given email exists.
     *
     * @param email the email address
     * @return true if exists, false otherwise
     */
    boolean existsByEmail(String email);

    /**
     * Checks if the freight forwarder is referenced in any active shipment.
     * Used during deletion to prevent deleting a freight forwarder that is still in use.
     *
     * @param freightForwarderId the freight forwarder ID
     * @return true if there is at least one active shipment with this freight forwarder
     */
    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END " +
            "FROM Shipment s " +
            "WHERE s.freightForwarder.id = :freightForwarderId AND s.active = true")
    boolean hasActiveShipments(@Param("freightForwarderId") UUID freightForwarderId);
}