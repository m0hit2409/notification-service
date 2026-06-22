package com.example.notifications.notification;

import jakarta.validation.constraints.NotBlank;

import java.util.Map;

public record BulkRecipient(@NotBlank String recipient, Map<String, String> variables) {
}
