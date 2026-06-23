package com.example.notifications.integration;

import com.example.notifications.channel.Channel;
import com.example.notifications.delivery.NotificationStatusEvent;
import com.example.notifications.delivery.NotificationStatusEventRepository;
import com.example.notifications.notification.Notification;
import com.example.notifications.notification.NotificationRepository;
import com.example.notifications.notification.NotificationStatus;
import com.example.notifications.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

// P1.4: status-event publishing is structural, not a hand-rolled drain. transitionTo() registers
// the event with AbstractAggregateRoot, so a plain repository.save() - with NO explicit
// publishEvent call anywhere in this test - still produces the audit row. This is the guarantee
// that a future transition-and-save site can't silently lose its audit trail by forgetting to drain.
class StatusEventAutoPublishIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationStatusEventRepository notificationStatusEventRepository;

    @Test
    void transitionPersistedViaSaveAloneStillWritesItsAuditRow() {
        Notification notification = new Notification(1L, 1L, Channel.EMAIL, "user@example.com",
                Map.of(), "auto-publish-" + UUID.randomUUID(), null, null, Instant.now(), 3);
        Notification persisted = notificationRepository.save(notification);

        // legal PENDING -> CANCELLED transition, then save() with no manual event drain
        persisted.transitionTo(NotificationStatus.CANCELLED, "audit-via-save-only");
        notificationRepository.save(persisted);

        List<NotificationStatusEvent> events =
                notificationStatusEventRepository.findByNotificationIdOrderByOccurredAtAsc(persisted.getId());
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getFromStatus()).isEqualTo(NotificationStatus.PENDING);
        assertThat(events.get(0).getToStatus()).isEqualTo(NotificationStatus.CANCELLED);
        assertThat(events.get(0).getReason()).isEqualTo("audit-via-save-only");
    }
}
