package com.example.notifications.dispatch;

import java.time.Duration;

// Strategy: the retry-delay curve is swappable without touching DispatchWorker
public interface BackoffStrategy {

    Duration nextDelay(int attemptNumber);
}
