package com.almanara.edms.email.dto;

public record SendEmailResponse(
    String message,
    String status,
    String jobId
) {}