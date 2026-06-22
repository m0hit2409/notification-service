package com.example.notifications.ratelimit;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

@Component
public class TokenBucketRateLimiter implements RateLimiter {

    private final ConcurrentHashMap<TenantChannelKey, TokenBucket> buckets = new ConcurrentHashMap<>();
    private final RateLimitService rateLimitService;

    public TokenBucketRateLimiter(RateLimitService rateLimitService) {
        this.rateLimitService = rateLimitService;
    }

    @Override
    public boolean tryAcquire(TenantChannelKey key) {
        // Resolved once per key and cached - re-resolved only when onConfigChanged evicts it,
        // so "high volume" dispatch isn't paying a DB round-trip per notification.
        TokenBucket bucket = buckets.computeIfAbsent(key, k -> {
            RateLimitValue value = rateLimitService.getEffectiveLimit(k.tenantId(), k.channel());
            return new TokenBucket(value.capacity(), value.refillPerSecond());
        });
        return bucket.tryConsume(1);
    }

    // Listening for the event (rather than RateLimitService calling this directly) avoids a
    // circular constructor dependency between the two beans.
    @EventListener
    public void onConfigChanged(RateLimitConfigChangedEvent event) {
        buckets.keySet().removeIf(key -> key.tenantId().equals(event.tenantId())
                && (event.channel() == null || key.channel() == event.channel()));
    }
}
