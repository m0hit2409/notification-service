package com.example.notifications.notification;

import com.example.notifications.channel.Channel;

import java.time.Instant;
import java.util.List;

public record NotificationDetail(Long id, Long tenantId, Long templateId, Channel channel, String recipient,
                                   NotificationStatus status, Instant scheduledAt, int attemptCount, int maxAttempts,
                                   Instant createdAt, List<AttemptSummary> attempts, List<StatusEventSummary> statusEvents) {
}
