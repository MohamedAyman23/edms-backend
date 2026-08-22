package com.almanara.edms.reporting;

import com.almanara.edms.document.generated.entity.GeneratedDocument;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Repository for reporting aggregation queries.
 * Uses database-level grouping for high performance.
 *
 * <p>
 * Note: The queries use PostgreSQL-specific function TO_CHAR for date
 * formatting.
 * If switching to another database, replace with the appropriate date
 * formatting function.
 * </p>
 */
@Transactional(readOnly = true)
public interface ReportingRepository extends JpaRepository<GeneratedDocument, UUID> {

        // ==================== DOCUMENT STATISTICS ====================

        @Query("SELECT d.status, COUNT(d) FROM GeneratedDocument d WHERE d.active = true GROUP BY d.status")
        List<Object[]> countDocumentsByStatus();

        @Query("SELECT d.documentType.code, COUNT(d) FROM GeneratedDocument d WHERE d.active = true GROUP BY d.documentType.code")
        List<Object[]> countDocumentsByType();

        @Query("SELECT FUNCTION('TO_CHAR', d.createdAt, 'YYYY-MM'), COUNT(d) " +
                        "FROM GeneratedDocument d WHERE d.active = true " +
                        "GROUP BY FUNCTION('TO_CHAR', d.createdAt, 'YYYY-MM') " +
                        "ORDER BY FUNCTION('TO_CHAR', d.createdAt, 'YYYY-MM') DESC")
        List<Object[]> countDocumentsByMonth();

        // ==================== SHIPMENT STATISTICS ====================

        @Query("SELECT s.status, COUNT(s) FROM Shipment s WHERE s.active = true GROUP BY s.status")
        List<Object[]> countShipmentsByStatus();

        @Query("SELECT FUNCTION('TO_CHAR', s.createdAt, 'YYYY-MM'), COUNT(s) " +
                        "FROM Shipment s WHERE s.active = true " +
                        "GROUP BY FUNCTION('TO_CHAR', s.createdAt, 'YYYY-MM') " +
                        "ORDER BY FUNCTION('TO_CHAR', s.createdAt, 'YYYY-MM') DESC")
        List<Object[]> countShipmentsByMonth();

        // ==================== CUSTOMER & PRODUCT STATISTICS ====================

        @Query("SELECT COUNT(c) FROM Customer c WHERE c.active = true")
        long countActiveCustomers();

        @Query("SELECT COUNT(p) FROM Product p WHERE p.active = true")
        long countActiveProducts();
}