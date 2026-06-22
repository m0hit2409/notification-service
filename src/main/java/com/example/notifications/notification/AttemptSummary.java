package com.example.notifications.notification;

import com.example.notifications.delivery.AttemptStatus;

import java.time.Instant;

public record AttemptSummary(int attemptNumber, AttemptStatus status, String errorMessage,
                              Instant startedAt, Instant completedAt) {
}
