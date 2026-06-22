package com.example.notifications.dispatch;

import com.example.notifications.common.NotificationStatusChangedEvent;
import com.example.notifications.notification.Notification;
import com.example.notifications.notification.NotificationRepository;
import com.example.notifications.notification.NotificationStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

// Recovers rows left IN_PROGRESS by a worker that died mid-send. At-least-once, not
// exactly-once, across a crash - an accepted, documented tradeoff (see DECISIONS.md).
@Component
public class StuckJobSweeper {

    private static final Logger log = LoggerFactory.getLogger(StuckJobSweeper.class);

    private final NotificationRepository notificationRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Value("${dispatch.stuck-job-timeout-ms}")
    private long stuckJobTimeoutMs;

    public StuckJobSweeper(NotificationRepository notificationRepository, ApplicationEventPublisher eventPublisher) {
        this.notificationRepository = notificationRepository;
        this.eventPublisher = eventPublisher;
    }

    @Scheduled(fixedDelayString = "${dispatch.sweep-interval-ms}")
    @Transactional
    public void sweep() {
        Instant cutoff = Instant.now().minusMillis(stuckJobTimeoutMs);
        List<Notification> stuck = notificationRepository.findByStatusAndUpdatedAtBefore(NotificationStatus.IN_PROGRESS, cutoff);
        for (Notification notification : stuck) {
            NotificationStatus next = notification.getAttemptCount() < notification.getMaxAttempts()
                    ? NotificationStatus.RETRY_SCHEDULED
                    : NotificationStatus.DEAD_LETTER;
            notification.transitionTo(next, "reset by stuck-job sweeper after timeout");
            if (next == NotificationStatus.RETRY_SCHEDULED) {
                notification.scheduleRetryAt(Instant.now());
            }
            notificationRepository.save(notification);

            NotificationStatusChangedEvent event = notification.consumePendingEvent();
            if (event != null) {
                eventPublisher.publishEvent(event);
            }
            log.warn("Recovered stuck notification {} (IN_PROGRESS since before {}) -> {}",
                    notification.getId(), cutoff, next);
        }
    }
}
