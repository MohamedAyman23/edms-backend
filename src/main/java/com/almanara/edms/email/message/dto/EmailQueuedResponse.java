package com.almanara.edms.email.message.dto;

import java.util.UUID;

/** Response of {@code POST /api/v1/emails}: the email is stored and queued for delivery. */
public record EmailQueuedResponse(UUID id, String status) {
}
