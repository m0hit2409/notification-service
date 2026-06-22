package com.example.notifications.notification;

import com.example.notifications.channel.Channel;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;

public final class NotificationSpecifications {

    private NotificationSpecifications() {
    }

    public static Specification<Notification> tenantId(Long tenantId) {
        return (root, query, cb) -> cb.equal(root.get("tenantId"), tenantId);
    }

    public static Specification<Notification> status(NotificationStatus status) {
        return status == null ? null : (root, query, cb) -> cb.equal(root.get("status"), status);
    }

    public static Specification<Notification> channel(Channel channel) {
        return channel == null ? null : (root, query, cb) -> cb.equal(root.get("channel"), channel);
    }

    public static Specification<Notification> createdAfter(Instant from) {
        return from == null ? null : (root, query, cb) -> cb.greaterThanOrEqualTo(root.get("createdAt"), from);
    }

    public static Specification<Notification> createdBefore(Instant to) {
        return to == null ? null : (root, query, cb) -> cb.lessThanOrEqualTo(root.get("createdAt"), to);
    }
}
