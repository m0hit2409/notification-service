package com.example.notifications.notification;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record BulkSendRequest(@NotNull Long templateId, @NotEmpty List<BulkRecipient> recipients) {
}
