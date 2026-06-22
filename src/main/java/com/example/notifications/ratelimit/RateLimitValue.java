package com.example.notifications.ratelimit;

public record RateLimitValue(int capacity, double refillPerSecond) {
}
