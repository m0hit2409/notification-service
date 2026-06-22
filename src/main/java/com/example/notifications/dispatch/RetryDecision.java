package com.example.notifications.dispatch;

import com.example.notifications.channel.FailureType;
import com.example.notifications.channel.SendOutcome;
import com.example.notifications.notification.Notification;
import com.example.notifications.notification.NotificationStatus;
import org.springframework.stereotype.Component;

@Component
public class RetryDecision {

    // Call after Notification.recordAttempt() so attemptCount reflects the attempt just made
    public NotificationStatus nextStatus(Notification notification, SendOutcome outcome) {
        if (outcome.success()) {
            return NotificationStatus.SENT;
        }
        if (outcome.failureType() == FailureType.PERMANENT) {
            return NotificationStatus.FAILED;
        }
        return notification.getAttemptCount() < notification.getMaxAttempts()
                ? NotificationStatus.RETRY_SCHEDULED
                : NotificationStatus.DEAD_LETTER;
    }
}
