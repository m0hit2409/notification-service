package com.example.notifications.dispatch;

import com.example.notifications.channel.Channel;
import com.example.notifications.channel.SendOutcome;
import com.example.notifications.notification.Notification;
import com.example.notifications.notification.NotificationStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RetryDecisionTest {

    private final RetryDecision retryDecision = new RetryDecision();

    private Notification notificationWithAttempts(int attemptCount, int maxAttempts) {
        Notification notification = new Notification(1L, 1L, Channel.EMAIL, "user@example.com", Map.of(),
                "key", null, null, Instant.now(), maxAttempts);
        for (int i = 0; i < attemptCount; i++) {
            notification.recordAttempt();
        }
        return notification;
    }

    @Test
    void successAlwaysMeansSent() {
        Notification notification = notificationWithAttempts(0, 5);
        assertThat(retryDecision.nextStatus(notification, SendOutcome.ok())).isEqualTo(NotificationStatus.SENT);
    }

    @Test
    void permanentFailureNeverRetriesEvenWithAttemptsRemaining() {
        Notification notification = notificationWithAttempts(1, 5);
        NotificationStatus next = retryDecision.nextStatus(notification, SendOutcome.permanentFailure("nope"));
        assertThat(next).isEqualTo(NotificationStatus.FAILED);
    }

    @Test
    void transientFailureRetriesWhileAttemptsRemain() {
        Notification notification = notificationWithAttempts(2, 5);
        NotificationStatus next = retryDecision.nextStatus(notification, SendOutcome.transientFailure("timeout"));
        assertThat(next).isEqualTo(NotificationStatus.RETRY_SCHEDULED);
    }

    @Test
    void transientFailureDeadLettersOnceAttemptsAreExhausted() {
        Notification notification = notificationWithAttempts(5, 5);
        NotificationStatus next = retryDecision.nextStatus(notification, SendOutcome.transientFailure("timeout"));
        assertThat(next).isEqualTo(NotificationStatus.DEAD_LETTER);
    }
}
