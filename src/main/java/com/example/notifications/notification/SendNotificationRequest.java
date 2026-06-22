package com.example.notifications.notification;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.Map;

public record SendNotificationRequest(
        @NotNull Long templateId,
        @NotBlank String recipient,
        Map<String, String> variables,
        Instant scheduledAt,
        String idempotencyKey) {
}
