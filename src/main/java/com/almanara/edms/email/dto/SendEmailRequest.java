package com.almanara.edms.email.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.Map;
import java.util.UUID;

public record SendEmailRequest(
        @NotBlank @Email String to,
        @NotBlank String templateName,
        @NotNull Map<String, Object> variables, // placeholder → value
        UUID documentId, // optional attachment
        String format, // PDF or EXCEL
        String sender // ignored: mail is always sent from the configured default mailbox
) {}