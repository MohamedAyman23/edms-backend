package com.almanara.edms.reporting.dto;

import java.util.Map;

public record DocumentReportResponse(
    long totalDocuments,
    Map<String, Long> byStatus,
    Map<String, Long> byType,
    Map<String, Long> byMonth
) {}