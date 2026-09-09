package com.almanara.edms.reporting.service;

import com.almanara.edms.customer.repository.CustomerRepository;
import com.almanara.edms.document.generated.GeneratedDocumentRepository;
import com.almanara.edms.product.ProductRepository;
import com.almanara.edms.reporting.ReportingRepository;
import com.almanara.edms.reporting.dto.DashboardSummaryResponse;
import com.almanara.edms.reporting.dto.DocumentReportResponse;
import com.almanara.edms.reporting.dto.ShipmentReportResponse;
import com.almanara.edms.security.repository.UserRepository;
import com.almanara.edms.shipment.repository.ShipmentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReportingService {

        private final CustomerRepository customerRepository;
        private final ProductRepository productRepository;
        private final GeneratedDocumentRepository documentRepository;
        private final ShipmentRepository shipmentRepository;
        private final UserRepository userRepository;
        private final ReportingRepository reportingRepository;

        // ==================== DASHBOARD ====================

        @Cacheable(value = "dashboardSummary", unless = "#result == null")
        @Transactional(readOnly = true)
        public DashboardSummaryResponse getDashboardSummary() {
                log.debug("Fetching dashboard summary");

                long totalCustomers = customerRepository.count();
                long activeCustomers = reportingRepository.countActiveCustomers();

                long totalProducts = productRepository.count();
                long activeProducts = reportingRepository.countActiveProducts();

                long totalDocuments = documentRepository.count();
                Map<String, Long> documentsByStatus = convertToMap(reportingRepository.countDocumentsByStatus());
                Map<String, Long> documentsByType = convertToMap(reportingRepository.countDocumentsByType());

                long totalShipments = shipmentRepository.count();
                Map<String, Long> shipmentsByStatus = convertToMap(reportingRepository.countShipmentsByStatus());

                long totalUsers = userRepository.count();

                return new DashboardSummaryResponse(
                                totalCustomers,
                                activeCustomers,
                                totalProducts,
                                activeProducts,
                                totalDocuments,
                                documentsByStatus,
                                documentsByType,
                                totalShipments,
                                shipmentsByStatus,
                                totalUsers);
        }

        // ==================== DOCUMENT REPORT ====================

        @Cacheable(value = "documentReport", unless = "#result == null")
        @Transactional(readOnly = true)
        public DocumentReportResponse getDocumentReport() {
                log.debug("Fetching document report");

                long totalDocuments = documentRepository.count();
                Map<String, Long> byStatus = convertToMap(reportingRepository.countDocumentsByStatus());
                Map<String, Long> byType = convertToMap(reportingRepository.countDocumentsByType());
                Map<String, Long> byMonth = convertToMap(reportingRepository.countDocumentsByMonth());

                return new DocumentReportResponse(totalDocuments, byStatus, byType, byMonth);
        }

        // ==================== SHIPMENT REPORT ====================

        @Cacheable(value = "shipmentReport", unless = "#result == null")
        @Transactional(readOnly = true)
        public ShipmentReportResponse getShipmentReport() {
                log.debug("Fetching shipment report");

                long totalShipments = shipmentRepository.count();
                Map<String, Long> byStatus = convertToMap(reportingRepository.countShipmentsByStatus());
                Map<String, Long> byMonth = convertToMap(reportingRepository.countShipmentsByMonth());

                return new ShipmentReportResponse(totalShipments, byStatus, byMonth);
        }

        // ==================== UTILITY ====================

        /**
         * Converts a list of Object[] (from aggregation query) to a Map<String, Long>.
         * The list is expected to have two elements: key (String) and value (Number).
         * Uses LinkedHashMap to preserve order.
         */
        private Map<String, Long> convertToMap(List<Object[]> results) {
                if (results == null || results.isEmpty()) {
                        return new LinkedHashMap<>();
                }
                return results.stream()
                                .filter(row -> row != null && row.length == 2 && row[0] != null && row[1] != null)
                                .collect(Collectors.toMap(
                                                row -> row[0].toString(),
                                                row -> ((Number) row[1]).longValue(),
                                                (existing, replacement) -> existing, // in case of duplicate keys
                                                                                     // (shouldn't happen)
                                                LinkedHashMap::new));
        }
}