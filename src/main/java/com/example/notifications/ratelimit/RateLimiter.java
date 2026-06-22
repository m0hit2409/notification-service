package com.example.notifications.ratelimit;

// Strategy: the throttling algorithm is swappable without touching the poller.
// Checked BEFORE a row is claimed, not wrapped around ChannelSender - see DECISIONS.md.
public interface RateLimiter {

    boolean tryAcquire(TenantChannelKey key);
}
