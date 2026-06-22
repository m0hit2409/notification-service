package com.example.notifications.ratelimit;

import com.example.notifications.channel.Channel;

// Lets TokenBucketRateLimiter evict its cache without a circular constructor dependency on
// RateLimitService. channel == null means "the ALL-channels row changed" (invalidate every
// channel for this tenant, since any of them may have been falling back to it).
public record RateLimitConfigChangedEvent(Long tenantId, Channel channel) {
}
