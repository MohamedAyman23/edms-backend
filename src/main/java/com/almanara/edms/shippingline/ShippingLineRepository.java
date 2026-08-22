package com.almanara.edms.shippingline;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.shippingline.entity.ShippingLine;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ShippingLineRepository extends BaseRepository<ShippingLine, UUID> {

    Optional<ShippingLine> findByCompanyName(String companyName);

    boolean existsByCompanyName(String companyName);

    /**
     * Check if shipping line has any active shipments (for delete validation).
     */
    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END " +
            "FROM Shipment s WHERE s.shippingLine.id = :shippingLineId AND s.active = true")
    boolean hasActiveShipments(@Param("shippingLineId") UUID shippingLineId);
}