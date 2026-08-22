package com.almanara.edms.port;

import com.almanara.edms.port.entity.Port;
import com.almanara.edms.common.repository.BaseRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PortRepository extends BaseRepository<Port, UUID> {

    // ==================== FINDERS ====================

    Optional<Port> findByUnlocode(String unlocode);

    Optional<Port> findByNameAndCountry(String name, String country);

    // ==================== EXISTENCE CHECKS ====================

    boolean existsByUnlocode(String unlocode);

    boolean existsByNameAndCountry(String name, String country);

    // ==================== BUSINESS RULE VALIDATIONS ====================

    /**
     * Check if port has any active shipments (for delete validation).
     * Uses EXISTS for performance – stops at first match.
     */
    @Query("SELECT CASE WHEN COUNT(s) > 0 THEN true ELSE false END " +
            "FROM Shipment s " +
            "WHERE (s.portOfLoading.id = :portId OR s.portOfDischarge.id = :portId) AND s.active = true")
    boolean hasActiveShipments(@Param("portId") UUID portId);
}