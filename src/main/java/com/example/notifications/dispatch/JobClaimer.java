package com.example.notifications.dispatch;

import com.example.notifications.common.NotificationStatusChangedEvent;
import com.example.notifications.notification.Notification;
import com.example.notifications.notification.NotificationRepository;
import com.example.notifications.notification.NotificationStatus;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

// Wraps the CAS claim UPDATE and its audit event in one transaction, so the IN_PROGRESS
// transition commits atomically with its audit row instead of as a best-effort afterthought
// (the bulk UPDATE in NotificationRepository.claim() bypasses Notification.transitionTo(), so
// without this the entry into IN_PROGRESS would be the one transition never audited) - see
// DECISIONS.md.
@Component
public class JobClaimer {

    private final NotificationRepository notificationRepository;
    private final ApplicationEventPublisher eventPublisher;

    public JobClaimer(NotificationRepository notificationRepository, ApplicationEventPublisher eventPublisher) {
        this.notificationRepository = notificationRepository;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public boolean claim(Notification candidate, Instant now) {
        int claimed = notificationRepository.claim(candidate.getId(), candidate.getVersion(), NotificationStatus.IN_PROGRESS, now);
        if (claimed == 0) {
            return false;
        }
        // candidate is detached and never saved here - the row is already updated above.
        // transitionTo() is invoked only to validate legality and produce the audit event.
        candidate.transitionTo(NotificationStatus.IN_PROGRESS, "claimed for dispatch");
        NotificationStatusChangedEvent event = candidate.consumePendingEvent();
        if (event != null) {
            eventPublisher.publishEvent(event);
        }
        return true;
    }
}
