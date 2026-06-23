package com.example.notifications.notification;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

// Table-driven state machine: one central EnumMap (TRANSITIONS) is the single source of truth for
// which status->status moves are legal, queried via canTransitionTo(). Not GoF per-state State
// (no per-constant transition bodies) - a static transition table is simpler for this fixed,
// small set of statuses. See DECISIONS.md.
public enum NotificationStatus {
    PENDING,
    IN_PROGRESS,
    RETRY_SCHEDULED,
    SENT,
    FAILED,
    DEAD_LETTER,
    CANCELLED;

    private static final Map<NotificationStatus, Set<NotificationStatus>> TRANSITIONS = new EnumMap<>(NotificationStatus.class);

    static {
        TRANSITIONS.put(PENDING, Set.of(IN_PROGRESS, CANCELLED));
        TRANSITIONS.put(IN_PROGRESS, Set.of(SENT, RETRY_SCHEDULED, FAILED, DEAD_LETTER));
        TRANSITIONS.put(RETRY_SCHEDULED, Set.of(IN_PROGRESS, CANCELLED));
        TRANSITIONS.put(SENT, Set.of());
        TRANSITIONS.put(FAILED, Set.of());
        TRANSITIONS.put(DEAD_LETTER, Set.of());
        TRANSITIONS.put(CANCELLED, Set.of());
    }

    public boolean canTransitionTo(NotificationStatus next) {
        return TRANSITIONS.get(this).contains(next);
    }

    public boolean isTerminal() {
        return TRANSITIONS.get(this).isEmpty();
    }
}
