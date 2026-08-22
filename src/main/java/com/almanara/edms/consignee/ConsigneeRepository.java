package com.almanara.edms.consignee;

import com.almanara.edms.consignee.entity.Consignee;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ConsigneeRepository extends BaseRepository<Consignee, UUID> {

    /**
     * Finds a consignee by its unique name.
     *
     * @param consigneeName the name to search for
     * @return Optional containing the found consignee, or empty if not found
     */
    Optional<Consignee> findByConsigneeName(String consigneeName);

    /**
     * Checks whether a consignee with the given name exists.
     *
     * @param consigneeName the name to check
     * @return true if exists, false otherwise
     */
    boolean existsByConsigneeName(String consigneeName);

    /**
     * Checks if the consignee has any active shipments.
     * Used during deletion to prevent deleting a consignee that is still referenced.
     *
     * @param consigneeId the ID of the consignee to check
     * @return true if there are active shipments referencing this consignee
     */
    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END " +
            "FROM Shipment s " +
            "WHERE s.consignee.id = :consigneeId AND s.active = true")
    boolean hasActiveShipments(@Param("consigneeId") UUID consigneeId);
}