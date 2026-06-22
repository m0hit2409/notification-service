package com.example.notifications.dispatch;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

@Component
public class TokenBucketRateLimiter implements RateLimiter {

    private final ConcurrentHashMap<TenantChannelKey, TokenBucket> buckets = new ConcurrentHashMap<>();

    @Value("${ratelimit.default-capacity}")
    private double defaultCapacity;

    @Value("${ratelimit.default-refill-per-second}")
    private double defaultRefillPerSecond;

    @Override
    public boolean tryAcquire(TenantChannelKey key) {
        // Every tenant+channel shares the same default bucket shape for now; per-tenant
        // configuration (TenantRateLimit) plugs in here once it exists.
        TokenBucket bucket = buckets.computeIfAbsent(key, k -> new TokenBucket(defaultCapacity, defaultRefillPerSecond));
        return bucket.tryConsume(1);
    }
}
