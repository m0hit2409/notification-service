package com.example.notifications.notification;

import com.example.notifications.channel.Channel;

import java.time.Instant;

public record NotificationResponse(Long id, Long tenantId, Long templateId, Channel channel, String recipient,
                                     NotificationStatus status, Instant scheduledAt, int attemptCount,
                                     int maxAttempts, Instant createdAt) {

    public static NotificationResponse from(Notification n) {
        return new NotificationResponse(n.getId(), n.getTenantId(), n.getTemplateId(), n.getChannel(),
                n.getRecipient(), n.getStatus(), n.getScheduledAt(), n.getAttemptCount(), n.getMaxAttempts(),
                n.getCreatedAt());
    }
}
