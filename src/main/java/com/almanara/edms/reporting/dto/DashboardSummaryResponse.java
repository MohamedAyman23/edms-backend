package com.almanara.edms.reporting.dto;

import java.util.Map;

public record DashboardSummaryResponse(
    long totalCustomers,
    long activeCustomers,
    long totalProducts,
    long activeProducts,
    long totalDocuments,
    Map<String, Long> documentsByStatus,
    Map<String, Long> documentsByType,
    long totalShipments,
    Map<String, Long> shipmentsByStatus,
    long totalUsers
) {}