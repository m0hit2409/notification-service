package com.example.notifications.notification;

import java.time.Instant;

public record StatusEventSummary(NotificationStatus fromStatus, NotificationStatus toStatus,
                                  Instant occurredAt, String reason) {
}
