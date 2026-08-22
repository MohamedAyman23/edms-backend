package com.almanara.edms.shippingterm;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.shippingterm.entity.ShippingTerm;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ShippingTermRepository extends BaseRepository<ShippingTerm, UUID> {

    Optional<ShippingTerm> findByName(String name);

    boolean existsByName(String name);

    /**
     * Check if shipping term has any active shipments (for delete validation).
     */
    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END " +
            "FROM Shipment s WHERE s.shippingTerm.id = :shippingTermId AND s.active = true")
    boolean hasActiveShipments(@Param("shippingTermId") UUID shippingTermId);
}