package com.example.notifications.notification;

import com.example.notifications.template.Template;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class NotificationFactory {

    @Value("${notification.default-max-attempts}")
    private int defaultMaxAttempts;

    public Notification fromSingleRequest(SendNotificationRequest request, Template template) {
        String idempotencyKey = request.idempotencyKey() != null && !request.idempotencyKey().isBlank()
                ? request.idempotencyKey()
                : UUID.randomUUID().toString();
        Instant nextAttemptAt = request.scheduledAt() != null ? request.scheduledAt() : Instant.now();
        Map<String, String> variables = request.variables() == null ? Map.of() : request.variables();
        return new Notification(template.getTenantId(), template.getId(), template.getChannel(),
                request.recipient(), variables, idempotencyKey, null, request.scheduledAt(),
                nextAttemptAt, defaultMaxAttempts);
    }

    public List<Notification> fromBulkRequest(Template template, String batchId, List<BulkRecipient> recipients) {
        Instant now = Instant.now();
        return recipients.stream()
                .map(r -> new Notification(template.getTenantId(), template.getId(), template.getChannel(),
                        r.recipient(), r.variables() == null ? Map.of() : r.variables(),
                        batchId + ":" + UUID.randomUUID(), batchId, null, now, defaultMaxAttempts))
                .toList();
    }
}
