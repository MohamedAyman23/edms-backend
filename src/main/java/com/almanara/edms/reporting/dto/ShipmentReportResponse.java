package com.almanara.edms.reporting.dto;

import java.util.Map;

public record ShipmentReportResponse(
    long totalShipments,
    Map<String, Long> byStatus,
    Map<String, Long> byMonth
) {}