package com.example.notifications.notification;

public class IllegalStateTransitionException extends RuntimeException {

    public IllegalStateTransitionException(NotificationStatus from, NotificationStatus to) {
        super("Cannot transition notification from " + from + " to " + to);
    }
}
