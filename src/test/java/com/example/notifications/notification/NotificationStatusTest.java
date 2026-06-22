package com.example.notifications.notification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.EnumSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationStatusTest {

    private static final Set<NotificationStatus> TERMINAL =
            EnumSet.of(NotificationStatus.SENT, NotificationStatus.FAILED,
                    NotificationStatus.DEAD_LETTER, NotificationStatus.CANCELLED);

    @ParameterizedTest
    @EnumSource(NotificationStatus.class)
    void terminalStatusesAllowNoTransitions(NotificationStatus status) {
        if (TERMINAL.contains(status)) {
            for (NotificationStatus next : NotificationStatus.values()) {
                assertThat(status.canTransitionTo(next)).isFalse();
            }
            assertThat(status.isTerminal()).isTrue();
        } else {
            assertThat(status.isTerminal()).isFalse();
        }
    }

    @ParameterizedTest
    @EnumSource(NotificationStatus.class)
    void noStatusCanTransitionToItself(NotificationStatus status) {
        assertThat(status.canTransitionTo(status)).isFalse();
    }

    @Test
    void pendingCanOnlyMoveToInProgressOrCancelled() {
        assertThat(NotificationStatus.PENDING.canTransitionTo(NotificationStatus.IN_PROGRESS)).isTrue();
        assertThat(NotificationStatus.PENDING.canTransitionTo(NotificationStatus.CANCELLED)).isTrue();
        assertThat(NotificationStatus.PENDING.canTransitionTo(NotificationStatus.SENT)).isFalse();
        assertThat(NotificationStatus.PENDING.canTransitionTo(NotificationStatus.FAILED)).isFalse();
        assertThat(NotificationStatus.PENDING.canTransitionTo(NotificationStatus.DEAD_LETTER)).isFalse();
        assertThat(NotificationStatus.PENDING.canTransitionTo(NotificationStatus.RETRY_SCHEDULED)).isFalse();
    }

    @Test
    void inProgressCanReachEveryOutcomeOfAnAttempt() {
        assertThat(NotificationStatus.IN_PROGRESS.canTransitionTo(NotificationStatus.SENT)).isTrue();
        assertThat(NotificationStatus.IN_PROGRESS.canTransitionTo(NotificationStatus.RETRY_SCHEDULED)).isTrue();
        assertThat(NotificationStatus.IN_PROGRESS.canTransitionTo(NotificationStatus.FAILED)).isTrue();
        assertThat(NotificationStatus.IN_PROGRESS.canTransitionTo(NotificationStatus.DEAD_LETTER)).isTrue();
        assertThat(NotificationStatus.IN_PROGRESS.canTransitionTo(NotificationStatus.CANCELLED)).isFalse();
        assertThat(NotificationStatus.IN_PROGRESS.canTransitionTo(NotificationStatus.PENDING)).isFalse();
    }

    @Test
    void retryScheduledCanOnlyMoveToInProgressOrCancelled() {
        assertThat(NotificationStatus.RETRY_SCHEDULED.canTransitionTo(NotificationStatus.IN_PROGRESS)).isTrue();
        assertThat(NotificationStatus.RETRY_SCHEDULED.canTransitionTo(NotificationStatus.CANCELLED)).isTrue();
        assertThat(NotificationStatus.RETRY_SCHEDULED.canTransitionTo(NotificationStatus.DEAD_LETTER)).isFalse();
        assertThat(NotificationStatus.RETRY_SCHEDULED.canTransitionTo(NotificationStatus.SENT)).isFalse();
    }
}
