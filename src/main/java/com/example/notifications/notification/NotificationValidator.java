package com.example.notifications.notification;

// Chain of Responsibility: per-recipient send-time checks - new rules are addable without
// touching NotificationService. See DECISIONS.md for why tenant/channel-level checks are NOT
// part of this chain.
public interface NotificationValidator {

    void validate(NotificationValidationContext context);
}
