package com.example.notifications.common;

import com.example.notifications.notification.NotificationStatus;

// Observer: published by the service layer after Notification.transitionTo() succeeds
public record NotificationStatusChangedEvent(Long notificationId, NotificationStatus from,
                                              NotificationStatus to, String reason) {
}
