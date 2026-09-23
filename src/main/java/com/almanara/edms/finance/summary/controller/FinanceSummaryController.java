package com.almanara.edms.finance.summary.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.almanara.edms.finance.summary.dto.FinanceSummaryResponse;
import com.almanara.edms.finance.summary.service.FinanceSummaryService;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/finance/summary")
@RequiredArgsConstructor
public class FinanceSummaryController {

    private final FinanceSummaryService service;

    @GetMapping
    @PreAuthorize("hasAuthority('FINANCE_SUMMARY_READ')")
    public ResponseEntity<FinanceSummaryResponse> get() {
        return ResponseEntity.ok(service.get());
    }

    @PostMapping("/recalculate")
    @PreAuthorize("hasAuthority('FINANCE_REPORT_READ')")
    public ResponseEntity<FinanceSummaryResponse> recalculate() {
        return ResponseEntity.ok(service.recalculate());
    }
}