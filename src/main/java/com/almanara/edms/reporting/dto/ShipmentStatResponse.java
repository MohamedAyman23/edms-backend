package com.almanara.edms.reporting.dto;

public record ShipmentStatResponse(
    String status,
    long count
) {}