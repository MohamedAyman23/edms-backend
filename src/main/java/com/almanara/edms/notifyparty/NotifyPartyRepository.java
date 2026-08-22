package com.almanara.edms.notifyparty;

import com.almanara.edms.notifyparty.entity.NotifyParty;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Repository for NotifyParty entities.
 */
public interface NotifyPartyRepository extends BaseRepository<NotifyParty, UUID> {

    /**
     * Finds a notify party by its name.
     *
     * @param notifyPartyName the name
     * @return Optional containing the found entity, or empty if not found
     */
    Optional<NotifyParty> findByNotifyPartyName(String notifyPartyName);

    /**
     * Checks whether a notify party with the given name exists.
     *
     * @param notifyPartyName the name
     * @return true if exists, false otherwise
     */
    boolean existsByNotifyPartyName(String notifyPartyName);

    /**
     * Checks if the notify party is referenced in any active shipment.
     * Used during deletion to prevent deleting a notify party that is still in use.
     *
     * @param notifyPartyId the notify party ID
     * @return true if there is at least one active shipment with this notify party
     */
    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END " +
            "FROM Shipment s " +
            "WHERE s.notifyParty.id = :notifyPartyId AND s.active = true")
    boolean hasActiveShipments(@Param("notifyPartyId") UUID notifyPartyId);
}