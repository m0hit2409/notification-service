package com.example.notifications.ratelimit;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;

public record UpdateRateLimitRequest(@Min(1) int capacity, @Positive double refillPerSecond) {
}
