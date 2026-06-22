package com.example.notifications.delivery;

import com.example.notifications.common.NotificationStatusChangedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class StatusEventAuditListener {

    private final NotificationStatusEventRepository notificationStatusEventRepository;

    public StatusEventAuditListener(NotificationStatusEventRepository notificationStatusEventRepository) {
        this.notificationStatusEventRepository = notificationStatusEventRepository;
    }

    // Synchronous, not @TransactionalEventListener(AFTER_COMMIT) - the audit row must commit
    // atomically with the status change itself. See DECISIONS.md.
    @EventListener
    public void onStatusChanged(NotificationStatusChangedEvent event) {
        notificationStatusEventRepository.save(new NotificationStatusEvent(
                event.notificationId(), event.from(), event.to(), event.reason()));
    }
}
