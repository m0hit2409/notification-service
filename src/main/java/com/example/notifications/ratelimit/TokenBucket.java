package com.example.notifications.ratelimit;

import java.time.Duration;
import java.time.Instant;

public class TokenBucket {

    private final double capacity;
    private final double refillPerSecond;
    private double tokens;
    private Instant lastRefill;

    public TokenBucket(double capacity, double refillPerSecond) {
        this.capacity = capacity;
        this.refillPerSecond = refillPerSecond;
        this.tokens = capacity;
        this.lastRefill = Instant.now();
    }

    public synchronized boolean tryConsume(int n) {
        refill();
        if (tokens >= n) {
            tokens -= n;
            return true;
        }
        return false;
    }

    private void refill() {
        Instant now = Instant.now();
        double elapsedSeconds = Duration.between(lastRefill, now).toMillis() / 1000.0;
        if (elapsedSeconds > 0) {
            tokens = Math.min(capacity, tokens + elapsedSeconds * refillPerSecond);
            lastRefill = now;
        }
    }
}
