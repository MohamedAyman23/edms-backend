package com.almanara.edms.reporting.controller;

import com.almanara.edms.reporting.dto.DashboardSummaryResponse;
import com.almanara.edms.reporting.dto.DocumentReportResponse;
import com.almanara.edms.reporting.dto.ShipmentReportResponse;
import com.almanara.edms.reporting.service.ReportingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reports")
@RequiredArgsConstructor
public class ReportingController {

    private final ReportingService reportingService;

    @GetMapping("/dashboard")
    @PreAuthorize("hasAuthority('REPORT_READ')")
    public ResponseEntity<DashboardSummaryResponse> getDashboard() {
        return ResponseEntity.ok(reportingService.getDashboardSummary());
    }

    @GetMapping("/documents")
    @PreAuthorize("hasAuthority('REPORT_READ')")
    public ResponseEntity<DocumentReportResponse> getDocumentReport() {
        return ResponseEntity.ok(reportingService.getDocumentReport());
    }

    @GetMapping("/shipments")
    @PreAuthorize("hasAuthority('REPORT_READ')")
    public ResponseEntity<ShipmentReportResponse> getShipmentReport() {
        return ResponseEntity.ok(reportingService.getShipmentReport());
    }
}